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
import com.squid.orbit.feature.gym.data.*
import com.squid.orbit.feature.gym.ui.GymState
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.window.Dialog
import java.time.*

internal val Ice=Color(0xff72edff)
internal val Violet=Color(0xffb091ff)
internal val Navy=Color(0xff081020)
internal val Mist=Color(0xffacbdd8)
internal val Panel=Color(0xff111f37)
internal fun Long.runDay()=Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
@Composable internal fun Label(t:String,c:Color=Mist,s:Int=14){
    Text(t,color=c,fontSize=s.sp,lineHeight=(s+5).sp,fontWeight=if(s>16)FontWeight.Bold else FontWeight.Medium)
}
@Composable internal fun Block(body:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp))
        .background(Brush.linearGradient(listOf(Color(0xff172c50),Panel,Navy)))
        .border(1.dp,Color(0xff314e77),RoundedCornerShape(17.dp)).padding(15.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp),content=body)
}
@Composable internal fun Action(t:String,primary:Boolean=false,click:()->Unit){
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if(primary)
        Brush.horizontalGradient(listOf(Ice,Color(0xff5baaff))) else Brush.horizontalGradient(listOf(Panel,Color(0xff173457))))
        .clickable(onClick=click).heightIn(min=48.dp).padding(10.dp),contentAlignment=Alignment.Center){
        Text(t,color=if(primary)Navy else Ice,fontWeight=FontWeight.Bold)
    }
}
@Composable internal fun Meter(value:Float,c:Color=Ice){
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xff2e4161))){
        Box(Modifier.fillMaxWidth(value.coerceIn(0f,1f)).fillMaxHeight().background(c))
    }
}
@Composable internal fun TripleLine(vararg items:Pair<String,String>){
    Row(Modifier.fillMaxWidth()){items.forEach { (k,v)->Column(Modifier.weight(1f)){Label(v,Color.White,19);Label(k,Mist,12)} }}
}
private val tags=listOf("STR","AGI","END","VIT","INT","PER")
private val explain=listOf("Strength · rep sets","Agility · distance sets and GPS runs","Endurance · timed sets","Vitality · days with meals","Intelligence · training days","Perception · distinct exercises")
private data class Growth(val xp:Int,val counts:Map<Long,Int>,val scores:List<Int>,val sessions:Int)
private fun growth(state:GymState,meals:List<Long>,runs:List<Track>,day:Long):Growth{
    val count=mutableMapOf<Long,Int>()
    val skills=mutableSetOf<String>()
    val v=MutableList(6){10}
    val sessions=state.history.filter{it.startedAt.runDay()<=day}
    sessions.forEach { session ->
        val d=session.startedAt.runDay()
        session.exercises.forEach { e ->
            val n=e.completedSets.count{!it.warmup&&!it.unloadedPractice}
            if(n>0){
                count[d]=(count[d]?:0)+n
                skills+=e.name
                val idx=when(e.trackingType){TrackingType.DISTANCE_DURATION->1;TrackingType.DURATION->2;else->0}
                v[idx]+=n
            }
        }
    }
    val valid=runs.filter{!it.demo && it.id.runDay()<=day}
    valid.forEach { val d=it.id.runDay();count[d]=(count[d]?:0)+1;v[1]++;skills+="GPS run" }
    val fed=meals.filter{it<=day}.toSet()
    v[3]+=fed.size;v[4]+=count.size;v[5]+=skills.size
    return Growth((count.keys+fed).sumOf{dailyXp(count[it]?:0,it in fed)},count,v,sessions.size+valid.size)
}
@Composable
internal fun Nightfall(state:GymState,date:LocalDate,meal:()->Unit,start:()->Unit,progress:()->Unit){
    val ctx=LocalContext.current.applicationContext
    val prefs=remember{ctx.getSharedPreferences("nightfall",0)}
    val meals by remember{GymDatabase.get(ctx).nutritionDao().hunterMealDays()}.collectAsState(emptyList())
    val runs by JogStore.history.collectAsState()
    val live by JogStore.live.collectAsState()
    LaunchedEffect(Unit){JogStore.load(ctx)}
    val d=date.toEpochDay()
    val now=remember(state,meals,runs,d){growth(state,meals,runs,d)}
    val prev=remember(state,meals,runs,d){growth(state,meals,runs,d-7)}
    val level=1+now.xp/100
    val rank="EDCBAS"[min(5,(level-1)/5)]
    val n=now.counts[d]?:0
    val streak=generateSequence(if(n>0)d else d-1){it-1}.takeWhile{it in now.counts}.count()
    var screen by rememberSaveable{mutableStateOf("")}
    var rest by remember(d){mutableStateOf(prefs.getLong("rest",-1)==d)}
    var help by remember{mutableStateOf(false)}
    Block{
        Row(verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Label("HUNTER PROFILE",Ice,11)
                Label(state.settings.displayName.ifBlank{"Hunter"},Color.White,27)
                Label("Level $level   ·   Rank $rank",Violet,16)
                Label(if(level==1)"Rookie" else "Pathfinder",Mist,12)
                Label("${now.xp%100} / 100 XP",Ice)
            }
            Image(painterResource(com.squid.orbit.R.drawable.gym_wolf),null,Modifier.fillMaxWidth(.40f).aspectRatio(1f))
        }
        Meter(now.xp%100/100f)
        Action("Hunter stats    ›"){screen="stats"}
    }
    Action(if(live!=null)"Return to run    ›" else "Jogging  ·  GPS run    ›"){screen="run"}
    TripleLine("Day streak" to "$streak","Sessions" to "${now.sessions}","Sets today" to "$n")
    Row(verticalAlignment=Alignment.CenterVertically){
        Label("Daily quests",Color.White,21);Spacer(Modifier.weight(1f))
        TextButton({help=!help}){Label("How to play",Ice)}
    }
    if(help)Label("Save a working set or GPS run for 60 XP. Reach three sets for another 20. Log a meal for 20. Each reward counts once per day. Level up every 100 XP and rank up every five levels. Rest costs no XP.")
    Block{
        Label(if(n>0)"✓  Training complete" else if(rest)"Recovery day" else "First ascent   ·   +60 XP",Ice,18)
        Label(if(rest)"Rest without losing XP." else "Build momentum    ${min(3,n)} / 3    ·    "+if(n>=3)"✓" else "+20 XP")
        Action(if(state.activeSession!=null)"Resume workout" else if(n>0)"View progress" else if(rest)"Train today" else "Start quest",true){
            if(state.activeSession!=null)start() else if(n>0)progress() else if(rest){rest=false;prefs.edit().remove("rest").apply()} else start()
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            TextButton(meal){Label(if(d in meals)"✓  Meal logged" else "Log meal  +20 XP",Ice)}
            Spacer(Modifier.weight(1f))
            TextButton({rest=!rest;prefs.edit().putLong("rest",if(rest)d else -1).apply()}){Label(if(rest)"Train today" else "Rest day")}
        }
    }
    if(screen!="") androidx.compose.ui.window.Dialog(onDismissRequest={screen=""},
        properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Navy).systemBarsPadding().verticalScroll(rememberScrollState())
            .padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton({screen=""}){Label("‹  Today",Ice,16)}
                Label(if(screen=="run")"Jogging" else "Hunter stats",Color.White,22)
            }
            if(screen=="run")Jogging() else Abilities(now,prev,d,level,n)
        }
    }
}
@Composable private fun Abilities(now:Growth,prev:Growth,d:Long,level:Int,n:Int){
    val prefs=LocalContext.current.getSharedPreferences("nightfall",0)
    var raw by remember{mutableStateOf(prefs.getString("assigned","").orEmpty())}
    val spent=raw.split(",").filter{it.contains(":")}.take(3*level)
    fun update(list:List<String>){raw=list.joinToString(",");prefs.edit().putString("assigned",raw).apply()}
    val scores=now.scores.mapIndexed{i,v->v+spent.count{it.startsWith("$i:")}}
    val old=prev.scores.mapIndexed{i,v->v+spent.count{it.startsWith("$i:")&&it.substringAfter(":").toLong()<=d-7}}
    var compare by rememberSaveable{mutableStateOf(true)}
    Block{
        TripleLine("HP" to "${scores[3]*10}","MP" to "${scores[4]}","Fatigue" to "${min(100,n*5)}%")
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){listOf(1f,1f,n/20f).forEachIndexed{i,f->Box(Modifier.weight(1f)){Meter(f,listOf(Ice,Violet,Color(0xffffbc79))[i])}}}
        Label("Game values only · Fatigue resets daily",Mist,12)
    }
    Block{
        Label("Stat radar",Color.White,20)
        val top=max(15,max(scores.max(),old.max()))
        Box(Modifier.fillMaxWidth().aspectRatio(1f)){
            Canvas(Modifier.fillMaxSize()){
                fun pt(i:Int,f:Float)=center+Offset(sin(i*PI/3).toFloat(),-cos(i*PI/3).toFloat())*(size.minDimension*.345f*f)
                fun poly(values:List<Float>,color:Color,fill:Boolean){
                    val path=Path()
                    values.forEachIndexed{i,v->val p=pt(i,v);if(i==0)path.moveTo(p.x,p.y) else path.lineTo(p.x,p.y)}
                    path.close()
                    if(fill)drawPath(path,color.copy(alpha=.19f))
                    drawPath(path,color,style=Stroke(if(fill)2.dp.toPx() else 1.dp.toPx()))
                }
                repeat(5){k->poly(List(6){(k+1)/5f},Color(0xff345573),false)}
                repeat(6){drawLine(Color(0xff345573),center,pt(it,1f))}
                if(compare)poly(old.map{it.toFloat()/top},Violet,true)
                poly(scores.map{it.toFloat()/top},Ice,true)
            }
            tags.forEachIndexed{i,t->Box(Modifier.align(BiasAlignment(.98f*sin(i*PI/3).toFloat(),-cos(i*PI/3).toFloat()))){Label("$t ${scores[i]}",Ice,12)}}
        }
        Label("Cyan · Today    /    Scale 0–$top",Ice)
        TextButton({compare=!compare}){Label(if(compare)"Violet · 7 days ago   ×" else "Compare last week",Violet)}
    }
    Label("${3*level-spent.size} points available",Color.White,20)
    Label("3 per level · Tap + to assign a point")
    tags.forEachIndexed{i,t->Block{
        Row(verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){Label("$t   ${scores[i]}",Ice,19);Label(explain[i],Mist,13)}
            TextButton({val l=spent.toMutableList();l.removeAt(l.indexOfLast{it.startsWith("$i:")});update(l)},enabled=scores[i]>now.scores[i]){Text("−")}
            TextButton({update(spent+"$i:$d")},enabled=spent.size<3*level){Text("+")}
        }
    }}
    Action("Reset assigned points"){update(emptyList())}
}
