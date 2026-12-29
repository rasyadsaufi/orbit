package com.squid.orbit.feature.gym.ui.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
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
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.util.Locale
import java.time.LocalDate

private fun Double.fmt()=String.format(Locale.US,"%.2f",this)
private val trial by lazy {
    var r=Track(0,5,false,true)
    while(r.meters<3200)r=r.demoStep()
    r
}
@Composable internal fun Jogging(historyFirst:Boolean=false){
    val context=LocalContext.current
    val app=context.applicationContext
    val service=remember {Intent(app,JogService::class.java)}
    val prefs=remember{app.getSharedPreferences("nightfall",0)}
    var goal by remember{mutableIntStateOf(prefs.getInt("goal",5))}
    var auto by remember{mutableStateOf(prefs.getBoolean("auto",true))}
    LaunchedEffect(Unit){ JogStore.load(app) }
    val current by JogStore.live.collectAsState()
    val history by JogStore.history.collectAsState()
    val error by JogStore.error.collectAsState()
    var detail by rememberSaveable{mutableLongStateOf(0L)}
    val saved=history.find{it.id==detail}
    val active=current!=null && saved==null
    val r=saved ?: current ?: trial
    var confirm by remember{mutableStateOf("")}
    var streets by remember(r.id){mutableStateOf(false)}
    var saving by remember{mutableStateOf(false)}
    LaunchedEffect(current?.id,error){saving=false}
    fun begin(){
        JogStore.error.value=""
        val old=JogStore.live.value
        if(old==null)JogStore.live.value=Track(System.currentTimeMillis(),goal,auto,paused=true)
        runCatching{app.startForegroundService(service)}.onFailure { JogStore.error.value="Cannot start GPS. Check location permissions." }
    }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        if(it[Manifest.permission.ACCESS_FINE_LOCATION]==true)begin() else JogStore.error.value="Precise location required. Enable it in Android settings or try the demo."
    }
    fun gps(){
        if(app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED)begin()
        else request.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION))
    }
    fun pause(){
        val run=JogStore.live.value ?: return
        if(run.paused)return
        val paused=run.copy(paused=true)
        JogStore.live.value=paused
        if(!run.demo){app.stopService(service);JogStore.persist(app,paused)}
    }
    LaunchedEffect(active,r.id,r.paused){
        if(active && r.demo && !r.paused)while(isActive){
            delay(1000)
            val old=JogStore.live.value ?: break
            if(!old.demo || old.paused)break
            var next=old
            repeat(4){next=next.demoStep()}
            JogStore.live.compareAndSet(old,next)
        }
    }
    if(historyFirst && saved==null && current==null){
        Label("Run history",Color.White,20)
        if(history.isEmpty())Label("No runs saved yet. Start a run from Today.")
        history.forEach { item ->
            Action((if(item.demo)"Demo" else "GPS")+"  ·  "+LocalDate.ofEpochDay(item.id.runDay())+
                "   "+(item.meters/1000).fmt()+" km  ·  "+pace(item.moving,item.meters)+"/km"){detail=item.id}
        }
        return
    }
    if(error.isNotEmpty())TextButton({JogStore.error.value=""}){Label("$error  ×",Color(0xffffa0ac))}
    Label(when{r.demo->"DEMO  /  SIMULATED ROUTE";saved!=null->"GPS   ·   "+LocalDate.ofEpochDay(r.id.runDay());r.paused->"PAUSED";r.still->"AUTO-PAUSED";else->r.signal},Ice)
    var expanded by rememberSaveable(r.id) { mutableStateOf(false) }
    val stats: @Composable () -> Unit = {
        Block{
            TripleLine("Distance · km" to (r.meters/1000).fmt(),"Moving time" to timeLabel(r.moving),"Avg · min/km" to pace(r.moving,r.meters))
            val target=if(saved==null && !active)goal else r.goal
            Meter((r.meters/1000/target).toFloat())
            Label("${(r.meters/10/target).toInt()}% of $target km   ·   Elapsed ${timeLabel(r.elapsed)}")
            val last=r.points.lastOrNull()
            val from=r.points.lastOrNull{it.cut || it.seconds<=r.moving-30} ?: r.points.firstOrNull()
            val livePace=if(last==null || from==null || r.still || r.paused)"–:––" else pace(r.moving-from.seconds,last.meters-from.meters)
            val gain=if(r.points.any{it.altitude!=null})"${r.gain.roundToInt()} m" else "—"
            Label("Speed "+(if(r.moving>0)(r.meters*3.6/r.moving).fmt() else "—")+" km/h   ·   Gain $gain")
            if(active)Label("Live pace   $livePace /km",Ice,19)
        }
    }
    Box(Modifier.fillMaxWidth().height(254.dp)) {
        if(!expanded) RunMap(r,streets,active)
        IconButton(onClick={expanded=true},modifier=Modifier.align(Alignment.TopStart)
            .padding(6.dp).background(Navy.copy(alpha=.88f),RoundedCornerShape(12.dp))){
            Icon(Icons.Rounded.Fullscreen,"Expand map",tint=Ice)
        }
    }
    if(expanded) androidx.compose.ui.window.Dialog(onDismissRequest={expanded=false},
        properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        BoxWithConstraints(Modifier.fillMaxSize().background(Navy).safeDrawingPadding()){
            RunMap(r,streets,active,Modifier.fillMaxSize().padding(bottom=maxHeight*.24f))
            IconButton(onClick={expanded=false},modifier=Modifier.align(Alignment.TopStart)
                .padding(6.dp).background(Navy,RoundedCornerShape(12.dp))){
                Icon(Icons.Rounded.FullscreenExit,"Close expanded map",tint=Ice)
            }
            Column(Modifier.align(Alignment.BottomCenter)
                .padding(start=12.dp,end=12.dp,bottom=maxOf(16.dp,maxHeight*.12f))
                .heightIn(max=maxHeight*.45f).verticalScroll(rememberScrollState())) {
                stats()
            }
        }
    }
    if(!r.demo){
        Row(verticalAlignment=Alignment.CenterVertically){
            Label("Street map  ·  OpenStreetMap",Mist,13)
            Spacer(Modifier.weight(1f))
            Switch(streets,{if(it)confirm="streets" else streets=false})
        }
    }
    stats()
    if(saved!=null){
        Action(if(historyFirst)"Back to runs" else "Back to jogging"){detail=0}
        TextButton({confirm="delete"}){Label("Delete this run",Color(0xffff9eaa))}
    }else if(active){
        if(saving)Label("Saving…") else {
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Box(Modifier.weight(1f)){Action(if(r.paused)"Resume" else "Pause"){
                    if(!r.paused)pause() else if(r.demo)JogStore.live.value=r.copy(paused=false) else gps()
                }}
                Box(Modifier.weight(1f)){Action("Finish",true){
                    if(r.meters<=0)JogStore.error.value="Record distance first." else {pause();confirm="save"}
                }}
            }
            TextButton({pause();confirm="discard"}){Label("Discard run")}
        }
    }else{
        Action("Start GPS run",true){gps()}
        Action("Try demo  ·  approx. 30× speed"){
            JogStore.error.value=""
            JogStore.live.value=Track(System.currentTimeMillis(),goal,false,true).demoStep()
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            TextButton({confirm="goal"}){Label("Goal  ·  $goal km",Ice)}
            Spacer(Modifier.weight(1f))
            Label("Auto-pause ")
            Switch(auto,{auto=it;prefs.edit().putBoolean("auto",it).apply()})
        }
        Label("GPS records while your screen is locked. Gym backups include GPS routes. Auto-pause uses 10 seconds without GPS movement. Demo runs award no XP.",Mist,13)
    }
    Label("Kilometre splits",Color.White,20)
    val splits=remember(r.id,r.points.size,r.moving.toInt()){r.splits()}
    val best=splits.minOfOrNull{it.second/it.first} ?: 0.0
    Block{
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
            Box(Modifier.weight(1f)){Label("KM",Ice,12)}
            Label("PACE",Ice,12);Label("TIME",Ice,12)
        }
        if(splits.isEmpty())Label("Waiting for distance")
        splits.forEachIndexed{i,(m,t)->
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                Box(Modifier.width(40.dp)){Label(if(m==1000.0)"${i+1}" else (m/1000).fmt())}
                Box(Modifier.weight(1f)){Meter(if(t>0)(best*m/t).toFloat() else 0f)}
                Label(pace(t,m),Color.White);Label(timeLabel(t))
            }
        }
    }
    if(!active && !historyFirst){
        Label("Run history",Color.White,20)
        if(history.isEmpty())Label("No saved runs yet")
        history.forEach { item ->
            Action((if(item.demo)"Demo" else "GPS")+"  ·  "+LocalDate.ofEpochDay(item.id.runDay())+
                "   "+(item.meters/1000).fmt()+" km  ·  "+pace(item.moving,item.meters)+"/km"){detail=item.id}
        }
    }
    if(confirm!="")AlertDialog(onDismissRequest={confirm=""},containerColor=Panel,
        title={Label(when(confirm){"goal"->"Distance goal";"save"->"Save this run?";"streets"->"Load street map?";else->"Delete this route?"},Color.White,20)},
        text={if(confirm=="goal") Column{listOf(1,3,5,10,21).forEach{km->
            TextButton({goal=km;prefs.edit().putInt("goal",km).apply();confirm=""}){Label("$km km",Ice)}
        }} else Label(when(confirm){
            "streets"->"OpenStreetMap receives your IP and the approximate area you view. GPS recording works without street tiles."
            "save"->(r.meters/1000).fmt()+" km  ·  "+pace(r.moving,r.meters)+" /km"
            else->"The local route and its stats will be removed."
        })},
        confirmButton={if(confirm!="goal")TextButton({
            when(confirm){
                "streets"->streets=true
                "save"->{saving=true;JogStore.error.value="";JogStore.live.value?.let{JogStore.persist(app,it,true)}}
                "discard"->JogStore.remove(app,r,true)
                "delete"->{JogStore.remove(app,r,false);detail=0}
            }
            confirm=""
        }){Label("Confirm",Ice)}},dismissButton={TextButton({confirm=""}){Label("Cancel")}})
}
