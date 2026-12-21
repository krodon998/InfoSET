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

@Composable
internal fun OrbitChip(text: String, active: Boolean = false, click: () -> Unit) {
    val p = Infoset.palette
    val fill by androidx.compose.animation.animateColorAsState(
        if (active) p.accent.copy(.23f) else p.sheet.copy(.55f),
        animationSpec=androidx.compose.animation.core.tween(if (Infoset.env.reducedMotion) 0 else 190),label="月轨")
    Box(Modifier.heightIn(min=42.dp).hairlineGlass(CircleShape,p,elevation=2.dp)
        .clip(CircleShape).background(fill).clickable(onClick=click).padding(horizontal=14.dp,vertical=9.dp),
        contentAlignment=Alignment.Center) {
        Text(text, style=Infoset.type.title, color=if(active) p.accent else p.ink)
    }
}

@Composable
internal fun DayCanvas(title: String, subtitle: String, action: @Composable () -> Unit, body: @Composable () -> Unit) {
    val p = Infoset.palette
    val nav = LocalNavController.current
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.accent.copy(.12f),p.base,p.base)))
        .safeDrawingPadding().imePadding().padding(horizontal=18.dp).padding(bottom=LocalSoftwareDockInset.current)) {
        Row(Modifier.fillMaxWidth().padding(vertical=14.dp),verticalAlignment=Alignment.CenterVertically) {
            OrbitChip("‹") { nav.popBackStack() }
            Column(Modifier.weight(1f).padding(horizontal=14.dp)) {
                Text(title,style=Infoset.type.section)
                Text(subtitle,style=Infoset.type.label)
            }
            action()
        }
        body()
    }
}

@Composable
internal fun DiaryPage(db: AppDatabase = koinInject()) = SoftwareVisualHost {
    val p = Infoset.palette
    val actor = LocalSettings.current.assistantId.toString()
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("ordinary-diary",android.content.Context.MODE_PRIVATE) }
    var dense by remember { mutableStateOf(prefs.getBoolean("dense",false)) }
    var menu by remember { mutableStateOf(false) }
    val nav = LocalNavController.current
    val user = INFOSET_USER_ACTOR_ID
    val dao = db.lifeDao()
    val segments by remember(actor) { dao.journal(listOf(user,actor)) }.collectAsState(initial=emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableIntStateOf(0) }
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val today by produceState(LocalDate.now().toString()) {
        while (true) { value=LocalDate.now().toString(); kotlinx.coroutines.delay(30000) }
    }
    val shown = remember(segments,query,author) {
        segments.filter { (author==0 || (it.author==user)==(author==1)) &&
            (it.day.contains(query.trim()) || it.body.contains(query.trim(),true)) }
    }
    val list = rememberLazyListState()
    LaunchedEffect(query,author) { list.scrollToItem(0) }
    val hits=remember(shown,query) {
        val word=query.trim()
        buildList<Pair<Int,Int>> {
            if(word.isNotEmpty()) shown.forEachIndexed { i,row ->
                var at=row.body.indexOf(word,ignoreCase=true)
                if(at<0 && row.day.contains(word)) add(i to -1)
                while(at>=0) {
                    add(i to at)
                    at=row.body.indexOf(word,at+word.length,true)
                }
            }
        }
    }
    var cursor by remember(hits) { mutableIntStateOf(0) }
    val hit=hits.getOrNull(cursor)
    LaunchedEffect(hit) { if(hit!=null) list.scrollToItem(hit.first) }
    if(menu) SoftwareAlertDialog(onDismissRequest={menu=false},title={Text("日记设置")},
        text={Column {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("紧凑排版",Modifier.weight(1f))
                Switch(dense,{dense=it;prefs.edit().putBoolean("dense",it).apply()})
            }
            TextButton(onClick={menu=false;nav.navigate(me.rerere.rikkahub.Screen.Backup)}) {Text("数据管理与单独备份")}
        }},confirmButton={TextButton(onClick={menu=false}) {Text("完成")}})
    DayCanvas("日记",today,{
        OrbitChip("写今天",true) { draft=""; edit=""; failed=false }
    }) {
        OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),singleLine=true,
            placeholder={Text("搜索文字或日期  ·  2026-12-21")},shape=CircleShape)
        if(hit!=null) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={cursor=(cursor+hits.size-1)%hits.size}) {Text("上一处")}
            Text("${cursor+1} / ${hits.size}",style=Infoset.type.label)
            TextButton(onClick={cursor=(cursor+1)%hits.size}) {Text("下一处")}
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally)) {
            listOf("全部","我","Aire").forEachIndexed { i,s -> OrbitChip(s,author==i) { author=i } }
            OrbitChip("设置") {menu=true}
        }
        LazyColumn(state=list,contentPadding=PaddingValues(bottom=60.dp)) {
            if (shown.isEmpty()) item {
                Text(if(query.isBlank()) "今天的纸页还是空的" else "没有找到这一页",
                    Modifier.padding(24.dp),style=Infoset.type.bodySmall)
            }
            itemsIndexed(shown,key={_,row->row.id}) { i,row ->
                val first = shown.getOrNull(i-1)?.day != row.day
                if (first) Text(row.day,Modifier.padding(top=20.dp,bottom=6.dp),style=Infoset.type.section)
                Row(Modifier.fillMaxWidth()) {
                    Canvas(Modifier.size(22.dp,40.dp)) {
                        drawLine(p.accent.copy(.35f),Offset(center.x,0f),Offset(center.x,size.height))
                        drawCircle(p.accent.copy(.18f),8.dp.toPx())
                        drawCircle(if(row.author==user) p.accent else p.ink2,3.dp.toPx())
                    }
                    Column(Modifier.weight(1f).padding(start=10.dp,bottom=18.dp)) {
                        val time = Instant.ofEpochMilli(row.created).atZone(ZoneId.systemDefault()).toLocalTime().toString().take(5)
                        Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.heightIn(min=40.dp)) {
                            Text((if(row.author==user) "我" else "Aire")+"   ·   "+time,Modifier.weight(1f),style=Infoset.type.label)
                            if(row.day==today && row.author==user) TextButton(onClick={edit=row.id;draft=row.body;failed=false}) { Text("编辑") }
                        }
                        val word=query.trim()
                        var layout by remember(row.body,dense) { mutableStateOf<TextLayoutResult?>(null) }
                        LaunchedEffect(hit,layout) {
                            if(hit!=null && hit.first==i && hit.second>=0) {
                                val y=layout?.getBoundingBox(hit.second)?.top ?: return@LaunchedEffect
                                list.scrollToItem(i,y.toInt())
                            }
                        }
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Text(buildAnnotatedString {
                                append(row.body)
                                if(word.isNotEmpty()) {
                                    var at=row.body.indexOf(word,ignoreCase=true)
                                    while(at>=0) {
                                        addStyle(SpanStyle(background=p.accent.copy(if(hit?.first==i && hit.second==at) .46f else .16f)),at,at+word.length)
                                        at=row.body.indexOf(word,at+word.length,true)
                                    }
                                }
                            },style=if(dense) Infoset.type.body else Infoset.type.bodyLong,onTextLayout={ layout=it })
                        }
                    }
                }
            }
        }
    }
    edit?.let { id ->
        SoftwareAlertDialog(onDismissRequest={if(!busy) edit=null},title={Text(if(id.isEmpty()) "续写今天" else "修改这一段")},
            text={Column {
                OutlinedTextField(draft,{draft=it},Modifier.fillMaxWidth(),minLines=5,maxLines=12)
                if(failed) Text("保存失败，请检查日期和字数")
            }},confirmButton={ TextButton(enabled=!busy && draft.isNotBlank(),onClick={
                busy=true
                scope.launch {
                    try {
                        dao.writeToday(user,draft,id.takeIf { it.isNotEmpty() })
                        draft="";edit=null;query="";author=0;list.scrollToItem(0)
                    } catch (_:Exception) { failed=true } finally {busy=false}
                }
            }) { Text("写入") } },dismissButton={TextButton(enabled=!busy,onClick={edit=null}) {Text("取消")}})
    }
}
