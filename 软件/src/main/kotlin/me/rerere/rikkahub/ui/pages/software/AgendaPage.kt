package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.context.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import org.koin.compose.koinInject
import java.time.*

import androidx.activity.compose.BackHandler
import me.rerere.rikkahub.data.db.entity.CalendarEvent
import java.time.format.DateTimeFormatter

@Composable
internal fun AgendaPage(db: AppDatabase=koinInject(), scheduler: RecoverySchedulerRepository=koinInject(),
    tasks: TaskRepository=koinInject(), initialTasks:Boolean=false) = SoftwareVisualHost {
    val p=Infoset.palette
    val me=INFOSET_USER_ACTOR_ID
    val actor=LocalSettings.current.assistantId.toString()
    var who by rememberSaveable { mutableStateOf(initialTasks) }
    val owner=if(who) actor else me
    var showTasks by rememberSaveable { mutableStateOf(initialTasks) }
    var dayKey by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val day=LocalDate.parse(dayKey)
    if (showTasks) {
        BackHandler { showTasks=false }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom=LocalSoftwareDockInset.current)) {
            Row(Modifier.fillMaxWidth().padding(8.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
                OrbitChip("‹ 日历") {showTasks=false}
                OrbitChip(if(who) "Aire" else "我",true) {who=!who}
            }
            key(owner) { TaskPage(tasks,owner,dayKey,scheduler) }
        }
        return@SoftwareVisualHost
    }
    val month=YearMonth.from(day)
    val scope=rememberCoroutineScope()
    val dao=db.lifeDao()
    val events by remember(actor) { dao.events(listOf(me,actor)) }.collectAsState(initial=emptyList())
    val mine by remember {tasks.observeOwned(me)}.collectAsState(initial=emptyList())
    val theirs by remember(actor) {tasks.observeOwned(actor)}.collectAsState(initial=emptyList())
    val rows=if(who) theirs else mine
    val calendar=remember(month,events,owner,rows) {
        (1..month.lengthOfMonth()).associateWith { d ->
            val date=month.atDay(d)
            events.filter { it.owner==owner && appears(it.localStart().toLocalDate(),date,it.repeatDays) }
                .sortedBy { it.localStart().toLocalTime() } to rows.filter { it.onDay(date) }.sortedBy { it.dueAt ?: Long.MAX_VALUE }
        }
    }
    val (appointments,plans)=calendar.getValue(day.dayOfMonth)
    var editor by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<CalendarEvent?>(null) }
    var failed by remember { mutableStateOf(false) }
    var compact by rememberSaveable { mutableStateOf(false) }
    DayCanvas("日历",dayKey,{
        OrbitChip(if(who) "Aire" else "我的日历",true) { who=!who }
    }) {
        LazyColumn(contentPadding=PaddingValues(bottom=64.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    OrbitChip("‹") {dayKey=day.minusMonths(1).toString()}
                    LunarDate(day)
                    Text("${day.year} 年  ${day.monthValue} 月",Modifier.clickable { compact=!compact }.padding(8.dp),style=Infoset.type.section)
                    OrbitChip("›") {dayKey=day.plusMonths(1).toString()}
                    TextButton(onClick={dayKey=LocalDate.now().toString()}) {Text("今天")}
                }
            }
            if(!compact) item {
                val shape=androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
                Column(Modifier.hairlineGlass(shape,p,elevation=4.dp).padding(8.dp)) {
                    Row { "一二三四五六日".forEach { Text(it.toString(),Modifier.weight(1f).padding(vertical=8.dp),
                        style=Infoset.type.label,textAlign=androidx.compose.ui.text.style.TextAlign.Center) } }
                    val lead=month.atDay(1).dayOfWeek.value-1
                    repeat((lead+month.lengthOfMonth()+6)/7) { week ->
                        Row(Modifier.fillMaxWidth()) {
                            repeat(7) { weekday ->
                                val n=week*7+weekday-lead+1
                                val valid=n in 1..month.lengthOfMonth()
                                val selected=n==day.dayOfMonth
                                val glow by androidx.compose.animation.core.animateFloatAsState(
                                    if(selected) 1f else 0f,
                                    androidx.compose.animation.core.tween(if(Infoset.env.reducedMotion) 0 else 185),label="日环")
                                Box(Modifier.weight(1f).heightIn(min=45.dp).clip(CircleShape)
                                    .clickable(enabled=valid) { dayKey=month.atDay(n).toString() },
                                    contentAlignment=Alignment.Center) {
                                    if(valid) {
                                        val hasData=calendar.getValue(n).let { it.first.isNotEmpty() || it.second.isNotEmpty() }
                                        Canvas(Modifier.matchParentSize()) {
                                            val r=size.minDimension*.435f
                                            if(glow>0f) {
                                                drawCircle(Brush.radialGradient(listOf(p.accent.copy(.32f*glow),p.accent.copy(.08f*glow)),center,r),r)
                                                drawCircle(p.accent.copy(.8f*glow),r,style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                                            }
                                            if(hasData) drawCircle(p.accent,1.8.dp.toPx(),center+Offset(0f,r*.72f))
                                        }
                                        Text(n.toString(),style=Infoset.type.title,color=if(selected) p.accent else p.ink)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=8.dp),
                    horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally)) {
                    OrbitChip(if(compact) "月视图" else "日视图") {compact=!compact}
                    OrbitChip("＋ 日程",true) { edit=null; editor=true }
                    OrbitChip("待办 · ${plans.size}") {showTasks=true}
                }
                if(failed) Text("未能保存，请检查时间或权限")
                if(plans.isEmpty() && appointments.isEmpty()) Text("这一天还没有安排",Modifier.padding(16.dp),style=Infoset.type.bodySmall)
            }
            items(appointments,key={"event/"+it.id}) { e ->
                Row(Modifier.fillMaxWidth().clickable {edit=e;editor=true}.padding(vertical=10.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text(if(e.allDay) "全天" else e.localStart().format(DateTimeFormatter.ofPattern("HH:mm")),
                        Modifier.widthIn(min=66.dp),style=Infoset.type.title,color=p.accent)
                    Column(Modifier.weight(1f)) {
                        Text(e.title,style=Infoset.type.bodyLong)
                        if(e.details.isNotBlank()) Text(e.details, style=Infoset.type.bodySmall)
                        Text(listOfNotNull(e.originalTimeZoneId,if(e.repeatDays>0) "每 ${e.repeatDays} 天" else null,
                            e.remindMinutes?.let { "提前 $it 分钟" }).joinToString(" · "),style=Infoset.type.label)
                    }
                }
                HorizontalDivider(color=p.ink.copy(.08f))
            }
            items(plans,key={"task/"+it.id}) { t ->
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(checked=t.completedAt!=null,onCheckedChange={done ->
                        scope.launch {
                            runCatching {
                                if(done) tasks.complete(t.ownerId,t.id) else tasks.reopen(t.ownerId,t.id)
                                scheduler.reconcile(RecoveryReconcileReason.APP_START)
                            }.onFailure {failed=true}
                        }
                    })
                    Column(Modifier.weight(1f).clickable {showTasks=true}) {
                        Text(t.title,style=Infoset.type.body)
                        t.dueAt?.let { Text(Instant.ofEpochMilli(it).atZone(ZoneId.of(t.creationZone ?: "UTC")).toString(),style=Infoset.type.label) }
                    }
                }
            }
        }
    }
    if(editor) EventSheet(edit,day,owner,db,scheduler) { editor=false }
}

@Composable
private fun EventSheet(old: CalendarEvent?, day: LocalDate, owner:String, db:AppDatabase,
    scheduler: RecoverySchedulerRepository, close:()->Unit) {
    val initial=old?.localStart()
    var title by remember { mutableStateOf(old?.title.orEmpty()) }
    var detail by remember { mutableStateOf(old?.details.orEmpty()) }
    var date by remember { mutableStateOf((initial?.toLocalDate() ?: day).toString()) }
    var time by remember { mutableStateOf(initial?.toLocalTime()?.toString()?.take(5) ?: "09:00") }
    var all by remember { mutableStateOf(old?.allDay ?: false) }
    var days by remember { mutableIntStateOf(old?.repeatDays ?: 0) }
    var minutes by remember { mutableStateOf(old?.remindMinutes?.toString().orEmpty()) }
    val zone=initial?.zone ?: ZoneId.systemDefault()
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val request=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    SoftwareAlertDialog(onDismissRequest={if(!busy)close()},title={Text(if(confirm) "删除整项日程？" else "日程 · "+zone.id)},
        text={
            if(confirm) Text(title) else Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title,{title=it},label={Text("标题")},singleLine=true)
                OutlinedTextField(detail,{detail=it},label={Text("详情")},maxLines=4)
                OutlinedTextField(date,{date=it},label={Text("日期 YYYY-MM-DD")},singleLine=true)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(all,{all=it});Text("全天")
                    if(!all) OutlinedTextField(time,{time=it},label={Text("HH:mm")},singleLine=true,modifier=Modifier.padding(start=8.dp))
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    listOf(0,1,7).forEach { d -> FilterChip(selected=days==d,onClick={days=d},
                        label={Text(when(d){1->"每天";7->"每周";else->"不重复"})}) }
                }
                OutlinedTextField(minutes,{minutes=it},singleLine=true,label={Text("提前分钟 · 0 准时，空为关闭")})
                if(old!=null) TextButton(onClick={confirm=true}) {Text("删除日程")}
                if(error) Text("检查日期、时间和提前量")
            }
        },dismissButton={TextButton(enabled=!busy,onClick={if(confirm) confirm=false else close()}) {Text("取消")}},
        confirmButton={TextButton(enabled=!busy && title.isNotBlank(),onClick={
            if (!confirm && minutes.isNotBlank() && android.os.Build.VERSION.SDK_INT>=33)
                request.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            busy=true
            scope.launch {
                try {
                    if(confirm) check(db.lifeDao().remove(requireNotNull(old).id,owner)==1)
                    else db.saveEvent(owner,old?.id,title,detail,LocalDate.parse(date).atTime(
                        if(all) LocalTime.MIDNIGHT else LocalTime.parse(time)),zone,all,days,minutes.takeIf { it.isNotBlank() }?.toInt())
                    scheduler.reconcile(RecoveryReconcileReason.APP_START)
                    close()
                } catch (_:Exception) {error=true;confirm=false} finally {busy=false}
            }
        }) {Text(if(confirm) "确认删除" else "保存")}})
}

// Synodic phase from a reference new moon. It is decorative, not an ephemeris.
@Composable
private fun LunarDate(day: LocalDate) {
    val p = Infoset.palette
    val age = ((day.toEpochDay()-LocalDate.of(2000,1,6).toEpochDay())/29.530588853)
    val phase=(age-kotlin.math.floor(age))*2.0*Math.PI
    Canvas(Modifier.size(32.dp)) {
        val r=size.minDimension*.32f
        drawCircle(Brush.radialGradient(listOf(p.accent.copy(.38f),p.accent.copy(0f)),center,r*1.55f),r*1.55f)
        drawCircle(p.ink.copy(.13f),r)
        val path=androidx.compose.ui.graphics.Path()
        val side=if(phase<Math.PI) 1f else -1f
        for (i in 0..64) {
            val angle=i*Math.PI/64
            val x=center.x+side*r*kotlin.math.sin(angle).toFloat()
            val y=center.y-r*kotlin.math.cos(angle).toFloat()
            if(i==0) path.moveTo(x,y) else path.lineTo(x,y)
        }
        for(i in 64 downTo 0) {
            val angle=i*Math.PI/64
            path.lineTo(center.x+side*r*(kotlin.math.sin(angle)*kotlin.math.cos(phase)).toFloat(),
                center.y-r*kotlin.math.cos(angle).toFloat())
        }
        path.close()
        drawPath(path, Brush.linearGradient(listOf(p.accent,p.ink)))
    }
}
