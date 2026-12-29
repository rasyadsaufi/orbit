package com.squid.orbit.feature.gym.ui.home

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.location.*
import android.os.*
import android.util.AtomicFile
import com.squid.orbit.MainActivity
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray

internal object JogStore {
    val live = MutableStateFlow<Track?>(null)
    val history = MutableStateFlow<List<Track>>(emptyList())
    val error = MutableStateFlow("")
    private val io = Executors.newSingleThreadExecutor()
    private fun dir(c: Context) = File(c.noBackupFilesDir,"nightfall").apply { mkdirs() }
    fun <T> serialized(block: () -> T): T = io.submit(java.util.concurrent.Callable { block() }).get()
    internal fun decode(file: File): Track {
        val data=JSONArray(String(AtomicFile(file).readFully(),Charsets.UTF_8))
        val pts=data.getJSONArray(7)
        return Track(data.getLong(0),data.getInt(1),data.getBoolean(2),data.getBoolean(3),
            List(pts.length()) { i ->
                val p=pts.getJSONArray(i)
                Fix(p.getDouble(0),p.getDouble(1),if(p.isNull(2)) null else p.getDouble(2),
                    p.getDouble(3),p.getDouble(4),p.getBoolean(5))
            },data.getDouble(4),data.getDouble(5),paused=true,gain=data.getDouble(6),signal="Paused")
    }
    fun load(c: Context) {
        io.execute {
            val files=dir(c).listFiles().orEmpty()
            history.value=files.filter { it.extension=="run" }.mapNotNull {
                runCatching { decode(it) }.getOrNull()
            }.sortedByDescending { it.id }
            val draft=File(dir(c),"draft")
            if(draft.exists() && live.value==null) runCatching { decode(draft) }.getOrNull()?.let { r ->
                if(history.value.none { it.id==r.id }) live.compareAndSet(null,r)
            }
        }
    }
    fun persist(c: Context,r: Track,finish: Boolean=false) {
        io.execute {
            val file=AtomicFile(File(dir(c),if(finish) "${r.id}.run" else "draft"))
            runCatching {
                val pts=JSONArray()
                r.points.forEach { pts.put(JSONArray(listOf(it.lat,it.lon,it.altitude,it.meters,it.seconds,it.cut))) }
                val data=JSONArray(listOf(r.id,r.goal,r.auto,r.demo,r.moving,r.elapsed,r.gain,pts))
                val out=file.startWrite()
                try { out.write(data.toString().toByteArray());file.finishWrite(out) }
                catch(e:Exception){ file.failWrite(out);throw e }
                if(finish){
                    AtomicFile(File(dir(c),"draft")).delete()
                    history.value=listOf(r)+history.value.filterNot { it.id==r.id }
                    live.compareAndSet(r,null)
                }
            }.onFailure { error.value="Could not save route. Check available storage and retry." }
        }
    }
    fun remove(c:Context,r:Track,active:Boolean){
        if(active) live.value=null
        io.execute {
            val f=File(dir(c),if(active) "draft" else "${r.id}.run")
            AtomicFile(f).delete()
            if(!active) history.value=history.value.filterNot { it.id==r.id }
        }
    }
}

class JogService : Service(), LocationListener {
    private val main=Handler(Looper.getMainLooper())
    private val gps by lazy { getSystemService(LocationManager::class.java) }
    private var last: Location?=null
    private var mark=0L
    private var moved=0L
    private var checkpoint=0L
    private var tracking=false
    override fun onBind(intent:Intent?)=null
    private fun notifyRun():Notification {
        val nm=getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("jog","Jogging",NotificationManager.IMPORTANCE_LOW))
        val pause=PendingIntent.getService(this,1,Intent(this,JogService::class.java).setAction("pause"),PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(this,2,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,"jog").setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Orbit Gym · Recording GPS run")
            .setContentText("Open Gym → Jogging to finish").setOngoing(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null,"Pause",pause).build()).build()
    }
    override fun onStartCommand(intent: Intent?, flags:Int,startId:Int):Int {
        if(intent?.action=="pause" || JogStore.live.value==null) { pause();return START_NOT_STICKY }
        try {
            check(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED)
            startForeground(7421,notifyRun())
            check(gps.isProviderEnabled(LocationManager.GPS_PROVIDER))
            if(!tracking) {
                tracking=true
                last=null
                mark=SystemClock.elapsedRealtime()
                moved=mark
                JogStore.live.value=JogStore.live.value?.copy(paused=false,still=false,signal="Waiting for GPS")
                gps.requestLocationUpdates(LocationManager.GPS_PROVIDER,1000L,0f,this)
                main.post(pulse)
            }
        } catch(e:Exception){JogStore.error.value="Turn on GPS and allow precise location, then resume.";pause()}
        return START_NOT_STICKY
    }
    private fun tick() {
        val r=JogStore.live.value ?: return
        if(!tracking || r.paused)return
        val now=SystemClock.elapsedRealtime()
        val dt=(now-mark)/1000.0
        mark=now
        val still=r.auto && last!=null && now-moved>=10000
        val next=r.copy(moving=r.moving+if(last==null || still) 0.0 else dt,elapsed=r.elapsed+dt,still=still)
        JogStore.live.value=next
        if(now-checkpoint>=15000){checkpoint=now;JogStore.persist(applicationContext,next)}
    }
    private val pulse=object:Runnable{
        override fun run(){
            if(!tracking)return
            if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){pause();return}
            tick()
            main.postDelayed(this,1000)
        }
    }
    override fun onLocationChanged(loc: Location){
        if(!tracking)return
        tick()
        val r=JogStore.live.value ?: return
        if(r.paused || !loc.hasAccuracy() || mark-loc.elapsedRealtimeNanos/1000000>10000)return
        if(loc.accuracy>35){JogStore.live.value=r.copy(signal="Weak GPS");return}
        val a=last
        val d=a?.distanceTo(loc)?.toDouble() ?: 0.0
        val dt=if(a==null) 0.0 else (loc.elapsedRealtimeNanos-a.elapsedRealtimeNanos)/1e9
        if(a!=null && (dt<=0 || d<maxOf(3.0,loc.accuracy*.55) || (dt<=60 && d>dt*12+loc.accuracy))) return
        val alt=loc.altitude.takeIf { loc.hasAltitude() && loc.hasVerticalAccuracy() && loc.verticalAccuracyMeters<8 }
        last=loc
        moved=mark
        JogStore.live.value=r.add(loc.latitude,loc.longitude,alt,d,a==null || dt>60).copy(signal="GPS ±${loc.accuracy.toInt()} m")
    }
    override fun onProviderDisabled(provider:String){JogStore.error.value="GPS disabled. Resume after enabling location.";pause()}
    override fun onProviderEnabled(provider:String){}
    @Deprecated("Legacy GPS callback")
    override fun onStatusChanged(provider:String,status:Int,extras:Bundle?){}
    private fun pause(){
        tracking=false
        main.removeCallbacks(pulse)
        runCatching { gps.removeUpdates(this) }
        JogStore.live.value?.takeIf { !it.demo && !it.paused }?.let {
            val paused=it.copy(paused=true)
            JogStore.live.value=paused
            JogStore.persist(applicationContext,paused)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy(){if(tracking)pause();super.onDestroy()}
}
