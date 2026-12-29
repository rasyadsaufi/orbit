package com.squid.orbit.feature.gym.ui.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlin.math.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import android.graphics.BitmapFactory
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

private object StreetTiles {
    @Synchronized private fun lockFor(key:String)=locks[(key.hashCode() and Int.MAX_VALUE)%locks.size]
    private val locks=Array(16){Any()}
    fun read(cache:File,z:Int,x:Int,y:Int):ImageBitmap? {
        val name="$z-$x-$y"
        return synchronized(lockFor(name)){
            val dir=File(cache,"gym-map").apply { mkdirs() }
            val f=File(dir,name)
            if(f.exists() && System.currentTimeMillis()-f.lastModified()<7L*86400000)
                BitmapFactory.decodeFile(f.path)?.let { return@synchronized it.asImageBitmap() }
            val conn=URL("https://tile.openstreetmap.org/$z/$x/$y.png").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout=6500
                conn.readTimeout=9000
                conn.setRequestProperty("User-Agent","OrbitGym/1.0 (Android com.squid.orbit)")
                if(f.exists())conn.ifModifiedSince=f.lastModified()
                if(conn.responseCode==304)f.setLastModified(System.currentTimeMillis())
                else if(conn.responseCode==200){
                    val bytes=conn.inputStream.use { it.readBytes() }
                    if(BitmapFactory.decodeByteArray(bytes,0,bytes.size)!=null) f.writeBytes(bytes)
                }
            } catch(_:java.io.IOException) { /* A cached map is still usable without a network. */ }
            finally { conn.disconnect() }
            BitmapFactory.decodeFile(f.path)?.asImageBitmap()
        }
    }
}
private fun mercator(lat:Double)=.5-asinh(tan(Math.toRadians(lat.coerceIn(-85.05,85.05))))/(2*PI)
private val nightFilter=ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    -.65f,0f,0f,0f,170f, 0f,-.66f,0f,0f,185f, 0f,0f,-.55f,0f,175f, 0f,0f,0f,1f,0f
)))
@Composable
internal fun RunMap(r:Track, streets:Boolean, recording:Boolean, modifier:Modifier=Modifier.height(254.dp)){
    val cache=LocalContext.current.cacheDir
    val link=LocalUriHandler.current
    var zoom by remember(r.id){mutableIntStateOf(0)}
    var pan by remember(r.id){mutableStateOf(Offset.Zero)}
    var follow by remember(r.id,recording){mutableStateOf(recording)}
    // Map-only preview. Never add an approximate position to the saved track.
    val context = LocalContext.current
    var preview by remember(r.id, streets) { mutableStateOf<android.location.Location?>(null) }
    val waiting = recording && streets && !r.demo && r.points.isEmpty()
    DisposableEffect(waiting, r.id, r.paused, context) {
        val manager = context.getSystemService(android.location.LocationManager::class.java)
        val listener = object : android.location.LocationListener {
            override fun onLocationChanged(loc: android.location.Location) {
                val age = (android.os.SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos) / 1_000_000
                if (age in 0L..60000L && loc.hasAccuracy() && loc.accuracy in 0f..1500f &&
                    (preview == null || loc.accuracy <= preview!!.accuracy)) preview = loc
            }
            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}
            @Deprecated("Legacy GPS callback")
            override fun onStatusChanged(provider: String, status: Int, extras: android.os.Bundle?) {}
        }
        if (waiting && !r.paused && context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
            == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            for (provider in listOf(android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.GPS_PROVIDER)) {
                runCatching {
                    if (manager.isProviderEnabled(provider)) {
                        manager.getLastKnownLocation(provider)?.let(listener::onLocationChanged)
                        manager.requestLocationUpdates(provider, 3000L, 0f, listener, android.os.Looper.getMainLooper())
                    }
                }
            }
        }
        onDispose { runCatching { manager.removeUpdates(listener) } }
    }
    val estimate = preview?.takeIf { waiting }
    val points = if (estimate == null) r.points else listOf(Fix(estimate.latitude, estimate.longitude, null, 0.0, 0.0, true))
    BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(Color(0xFF0D1D34))){
        if(points.isEmpty()){
            val hint = when {
                r.demo -> "Starting demo…"
                r.paused -> "GPS paused. Tap Resume to find your location."
                r.elapsed >= 15 -> "Still finding GPS. Move outdoors and check that Precise location is on for Orbit."
                else -> "Finding your location…"
            }
            Text(hint, Modifier.align(Alignment.Center).padding(24.dp), color=Ice,
                textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            return@BoxWithConstraints
        }
        val width=constraints.maxWidth.toFloat()
        val height=constraints.maxHeight.toFloat()
        val tile=with(LocalDensity.current){210.dp.toPx()}
        val coords=remember(points){points.map { (.5+it.lon/360) to mercator(it.lat) }}
        val west=coords.minOf{it.first}
        val north=coords.minOf{it.second}
        val dx=coords.maxOf{it.first}-west
        val dy=coords.maxOf{it.second}-north
        val fit=floor(log2(min(width*.74/max(dx,1e-9),height*.70/max(dy,1e-9))/tile)).toInt().coerceIn(1,17)
        val z=((if(estimate != null) 14 else if(follow)17 else fit)+zoom).coerceIn(1,19)
        val n=1 shl z
        val scale=tile.toDouble()*n
        val left=(if(follow)coords.last().first else west+dx/2)*scale-width/2-pan.x
        val top=(if(follow)coords.last().second else north+dy/2)*scale-height/2-pan.y
        val show=streets && !r.demo
        if(show) for(i in floor(left/tile).toInt()..floor((left+width)/tile).toInt())
            for(j in floor(top/tile).toInt()..floor((top+height)/tile).toInt()){
                if(j !in 0 until n)continue
                key(z,i,j){
                    var failed by remember{mutableStateOf(false)}
                    val bitmap by produceState<ImageBitmap?>(null){
                        value=withContext(Dispatchers.IO){runCatching{StreetTiles.read(cache,z,Math.floorMod(i,n),j)}.getOrNull()}
                        failed=value==null
                    }
                    val pos=Modifier.offset { IntOffset((i*tile-left).roundToInt(),(j*tile-top).roundToInt()) }
                    bitmap?.let { Image(it,null,pos.requiredSize(211.dp),colorFilter=nightFilter) }
                    if(failed)Text("Map offline",pos.padding(16.dp),color=Color.LightGray,fontSize=11.sp)
                }
            }
        Canvas(Modifier.fillMaxSize().pointerInput(r.id) {
            var factor=1f
            detectTransformGestures { _,move,s,_ ->
                pan+=move
                factor*=s
                if(factor>1.4 || factor<.72){zoom=(zoom+if(factor>1)1 else -1).coerceIn(-12,12);factor=1f;pan=Offset.Zero}
            }
        }){
            if(!show)for(i in -8..12){
                val x=i*48.dp.toPx()
                drawLine(Color(0xFF1A344E),Offset(x,0f),Offset(x+size.height*.38f,size.height),3f)
                drawLine(Color(0xFF1A344E),Offset(0f,x),Offset(size.width,x-size.width*.38f),3f)
            }
            fun xy(i:Int)=Offset((coords[i].first*scale-left).toFloat(),(coords[i].second*scale-top).toFloat())
            val path=Path()
            points.forEachIndexed { i,p ->
                val v=xy(i)
                if(i==0||p.cut)path.moveTo(v.x,v.y) else path.lineTo(v.x,v.y)
            }
            drawPath(path,Color(0xFF092139),style=Stroke(7.dp.toPx()))
            drawPath(path,Ice,style=Stroke(3.5.dp.toPx()))
            points.indices.drop(1).forEach { i ->
                if((points[i].meters/1000).toInt()>(points[i-1].meters/1000).toInt())
                    drawCircle(Color.White,4.dp.toPx(),xy(i))
            }
            for(i in listOf(0,points.lastIndex)){
                drawCircle(Color.White,8.dp.toPx(),xy(i))
                drawCircle(if(i==0) Violet else Color(0xff008eb5),6.dp.toPx(),xy(i))
            }
        }
        if (estimate != null) {
            Text(if (r.paused) "Paused · Last estimate" else "Approximate · Waiting for GPS",
                Modifier.align(Alignment.TopStart).padding(start=60.dp,top=32.dp,end=66.dp)
                    .background(Navy, RoundedCornerShape(6.dp)).padding(7.dp),
                color=Ice,fontSize=12.sp)
        }
        Column(Modifier.align(Alignment.TopEnd).padding(8.dp)){
            listOf(1,-1,0).forEach { d ->
                Text(if(d==0)"◎" else if(d>0)"+" else "−",Modifier.background(Navy).clickable {
                    if(d==0){follow=!follow;zoom=0}else zoom=(zoom+d).coerceIn(-12,12)
                    pan=Offset.Zero
                }.padding(horizontal=14.dp,vertical=9.dp),color=Ice,fontSize=20.sp)
            }
        }
        if(show)Text("© OpenStreetMap contributors",Modifier.align(Alignment.TopCenter)
            .background(Navy).clickable{link.openUri("https://www.openstreetmap.org/copyright")}.padding(4.dp),
            color=Color.White,fontSize=11.sp)
    }
}
