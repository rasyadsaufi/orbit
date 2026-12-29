package com.squid.orbit.feature.gym.ui.home

import androidx.compose.foundation.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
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
internal fun Nightfall(state:GymState,date:LocalDate,meal:()->Unit,start:()->Unit,choose:()->Unit,progress:()->Unit){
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
    val hp = gateHealth(n, d in meals)
    val active = state.activeSession
    val train = if (active != null) start else choose
    val name = state.settings.displayName.ifBlank { "Hunter" }
    val xp = now.xp % 100
    val context = LocalContext.current
    var previousXp by rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(now.xp, state.ready) {
        if (!state.ready) return@LaunchedEffect
        delay(550)
        if (previousXp >= 0 && now.xp > previousXp) {
            val message = when {
                previousXp / 500 < now.xp / 500 -> "Rank up · $rank"
                previousXp / 100 < now.xp / 100 -> "Level up · $level"
                else -> "Quest complete · +${now.xp - previousXp} XP"
            }
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
        previousXp = now.xp
    }
    Vista(false, "HUNTER  /  LV. ${level.toString().padStart(2,'0')}", name,
        "$rank   Rank · " + if(level == 1) "Rookie" else "Pathfinder",
        "Hunter stats", xp, "Level ${level + 1}", { screen="stats" }, { help=!help })
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        listOf("Day streak" to streak,"Sessions" to now.sessions,"Sets today" to n).forEachIndexed { i, stat ->
            if(i>0) Box(Modifier.size(1.dp,30.dp).background(Color(0xff243450)))
            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally){
                Label(stat.second.toString(),Color.White,22)
                Label(stat.first,Mist,12)
            }
        }
    }
    Row(verticalAlignment=Alignment.CenterVertically){
        Label("Daily quests",Color.White,21)
        Spacer(Modifier.weight(1f))
        TextButton({help=!help}){Label("How to play",Ice)}
    }
    if(help) Block {
        Label("Save a working set or GPS run for 60 XP. Reach three sets for another 20. Log a meal for 20. Each reward counts once per day. Level up every 100 XP and rank up every five levels. Rest costs no XP.")
        Label("E 1   ·   D 6   ·   C 11   ·   B 16   ·   A 21   ·   S 26",Violet,13)
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp))
        .background(Brush.linearGradient(listOf(Color(0xff102544),Color(0xff202f59))))
        .drawBehind {
            repeat(11) { i ->
                val x=size.width*.56f+i*19.dp.toPx()
                drawLine(Color(0x1267cbff),Offset(x,0f),Offset(x-size.height*.55f,size.height),1.dp.toPx())
            }
        }
        .border(1.dp,Color(0xff335893),RoundedCornerShape(19.dp)).padding(16.dp),
        verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically){
            Icon(Icons.Rounded.FitnessCenter,null,Modifier.size(17.dp),tint=Ice)
            Spacer(Modifier.width(7.dp));Label("TRAINING",Ice,12)
            Spacer(Modifier.weight(1f));Label(if(n>0)"Complete" else "+60 XP",Ice)
        }
        Label(active?.session?.name ?: when { rest -> "Rest day"; n>0 -> "Quest cleared"; else -> "First ascent" },Color.White,25)
        Label(when {
            active!=null -> "${active.completedSetCount} sets done"
            rest -> "Recover without losing XP"
            n>0 -> "Your training reward is in"
            else -> "3 exercises · Bodyweight"
        })
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                Action(when{active!=null -> "Resume workout";rest -> "Train today";n>0 -> "Train again";else -> "Start quest"},true){
                    when {
                        active!=null -> start()
                        rest -> {rest=false;prefs.edit().remove("rest").apply()}
                        n>0 -> choose()
                        else -> start()
                    }
                }
            }
            IconButton(onClick=train,modifier=Modifier.background(Panel,RoundedCornerShape(13.dp))){
                Icon(Icons.Rounded.Tune,"Choose workout",tint=Ice)
            }
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
        Portal(Modifier.weight(1f),false,if(live!=null)"Return to run" else "Jogging","GPS run ↗"){screen="run"}
        Portal(Modifier.weight(1f),true,"Dungeon",if(hp==0)"Gate cleared ↗" else "$hp HP left ↗"){screen="gate"}
    }
    Block {
        TaskLine("Log a meal", "Nutrition", d in meals, true, meal)
        HorizontalDivider(color=Color(0xff263b55))
        TaskLine("Build momentum","${min(n,3)} / 3 working sets",n>=3,false,train)
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
        TextButton({rest=!rest;prefs.edit().putLong("rest",if(rest)d else -1).apply()}){Label(if(rest)"Train today" else "Rest day",Ice)}
        TextButton(progress){Label("View progress",Ice)}
    }
    if(screen!="") androidx.compose.ui.window.Dialog(onDismissRequest={screen=""},
        properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Navy).systemBarsPadding().verticalScroll(rememberScrollState())
            .padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton({screen=""}){Label("‹  Today",Ice,16)}
                Label(when(screen){"run"->"Jogging";"gate"->"Dungeon";else->"Hunter stats"},Color.White,22)
            }
            when(screen){
                "run" -> Jogging()
                "gate" -> Gate(hp,n,d in meals,active!=null,{screen="";train()},{screen="";meal()}){screen=it}
                else -> Abilities(now,prev,d,level,n)
            }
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
        val reveal=remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(Unit){ reveal.animateTo(1f,androidx.compose.animation.core.tween(550)) }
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
                poly(scores.map{it.toFloat()/top*reveal.value},Ice,true)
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

@Composable
private fun Vista(boss:Boolean, tag:String, name:String, subtitle:String, action:String,
                  value:Int, hint:String, open:()->Unit, info:()->Unit) {
    val tint=if(boss) Color(0xffedaaff) else Ice
    val progress by androidx.compose.animation.core.animateFloatAsState(value/100f,label="Hunter meter")
    Box(Modifier.fillMaxWidth().heightIn(min=222.dp).clip(RoundedCornerShape(20.dp)).background(Navy)){
        Image(painterResource(if(boss) com.squid.orbit.R.drawable.nightfall_veyr else com.squid.orbit.R.drawable.nightfall_hunter),
            null,Modifier.matchParentSize(),contentScale=androidx.compose.ui.layout.ContentScale.FillBounds)
        Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=13.dp)){
            Spacer(Modifier.height(15.dp))
            Column(Modifier.fillMaxWidth(.52f)){
                Text(tag,color=tint,fontSize=11.sp,letterSpacing=1.sp,fontWeight=FontWeight.Bold)
                Text(name,color=Color.White,fontWeight=FontWeight.Black,fontSize=35.sp,lineHeight=40.sp,
                    maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(subtitle,Modifier.clickable(onClick=info).padding(vertical=6.dp),
                    color=Color(0xffdfdcff),fontWeight=FontWeight.Bold,fontSize=13.sp)
                TextButton(open,contentPadding=PaddingValues(0.dp)){Label("$action   ›",tint,14)}
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Label("$value / 100 "+if(boss)"HP" else "XP",Color.White,13)
                Label(hint,Color.White,13)
            }
            Spacer(Modifier.height(6.dp))
            Meter(progress,tint)
        }
    }
}

@Composable
private fun Portal(modifier:Modifier, boss:Boolean, title:String, note:String, open:()->Unit){
    val tint=if(boss) Color(0xffd9c2ff) else Color(0xff80f5eb)
    val shape=RoundedCornerShape(18.dp)
    Column(modifier.clip(shape).background(Brush.linearGradient(if(boss)
        listOf(Color(0xff211a40),Color(0xff3e2762)) else listOf(Color(0xff0d2735),Color(0xff104041))))
        .border(1.dp,tint.copy(alpha=.2f),shape).clickable(onClick=open).padding(13.dp),
        verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Icon(if(boss) Icons.Rounded.Shield else Icons.Rounded.Route,null,Modifier.size(19.dp),tint=tint)
            Spacer(Modifier.width(6.dp))
            Label(title,tint,17)
        }
        Label(note,Color(0xffc4d4ec),13)
    }
}

@Composable
private fun TaskLine(title:String,note:String,done:Boolean,food:Boolean,open:()->Unit){
    val tint=if(food) Color(0xff78f7d5) else Violet
    Row(Modifier.fillMaxWidth().clickable(onClick=open).heightIn(min=54.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
        Icon(if(food) Icons.Rounded.Restaurant else Icons.Rounded.Bolt,null,
            Modifier.background(tint.copy(alpha=.12f),RoundedCornerShape(10.dp)).padding(8.dp),tint=tint)
        Column(Modifier.weight(1f)){Label(title,Color.White,16);Label(note,Mist,13)}
        if(done) Icon(Icons.Rounded.Check,"Completed",tint=Ice) else Label("+20 XP",Ice)
    }
}

@Composable
private fun Gate(hp:Int,sets:Int,fed:Boolean,active:Boolean,train:()->Unit,meal:()->Unit,navigate:(String)->Unit){
    var rules by rememberSaveable { mutableStateOf(false) }
    val explain={rules=!rules}
    Vista(true,"GATE 01 / SENTINEL","Veyr","The Frost Warden","Battle rules",hp,"Frost gate",explain,explain)
    if(rules) Block {
        Label("Save three working sets and log a meal, or save four working sets. A saved GPS run counts as one set. Warm-ups, practice and demo runs are excluded.")
        Label("The Frost Sigil is cosmetic. The gate resets daily and editing today’s records updates the result.",Violet)
    }
    Label(if(hp==0)"Gate cleared" else "Daily encounter",Color.White,22)
    Block {
        if(hp==0){
            Icon(Icons.Rounded.AutoAwesome,"Frost Sigil",Modifier.size(48.dp).align(Alignment.CenterHorizontally),tint=Ice)
            Label("Frost Sigil unlocked",Ice,22)
            Label("Veyr is defeated. Your next encounter opens tomorrow.")
        }else{
            Label("REWARD  /  FROST SIGIL",Violet,12)
            Label("Break the shield",Color.White,22)
            Label("Each saved working set deals 25 damage. Your first meal adds 25.")
        }
        TripleLine("Sets" to "$sets","Meal hit" to if(fed)"25" else "0","Damage" to "${100-hp}")
        if(hp==0) Action("View hunter stats",true){navigate("stats")}
        else Action(if(active)"Resume workout" else "Choose workout",true,train)
    }
    Action(if(fed)"Meal logged · Open food" else "Log a meal · 25 damage",click=meal)
    Action("Jogging · GPS run"){navigate("run")}
}


@Composable
internal fun ProgressHunter(state: GymState) {
    val date = LocalDate.now()
    val ctx=LocalContext.current.applicationContext
    val meals by remember{GymDatabase.get(ctx).nutritionDao().hunterMealDays()}.collectAsState(emptyList())
    val runs by JogStore.history.collectAsState()
    LaunchedEffect(Unit){JogStore.load(ctx)}
    val d=date.toEpochDay()
    val now=remember(state,meals,runs,d){growth(state,meals,runs,d)}
    val prev=remember(state,meals,runs,d){growth(state,meals,runs,d-7)}
    val level=1+now.xp/100
    val rank="EDCBAS"[min(5,(level-1)/5)]
    val n=now.counts[d]?:0
    val streak=generateSequence(if(n>0)d else d-1){it-1}.takeWhile{it in now.counts}.count()
    var screen by rememberSaveable{mutableStateOf("")}
    Vista(false,"HUNTER  /  LV. $level",state.settings.displayName.ifBlank{"Hunter"},
        "$rank   Rank · "+if(level==1)"Rookie" else "Pathfinder","Hunter stats",
        now.xp%100,"Level ${level+1}",{screen="stats"},{screen="stats"})
    if(screen=="stats") Dialog(onDismissRequest={screen=""},
        properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Navy).systemBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            TextButton({screen=""}){Label("‹  Progress",Ice,16)}
            Abilities(now,prev,d,level,n)
        }
    }
}
