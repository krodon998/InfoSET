package me.rerere.rikkahub.ui.pages.reading

import androidx.activity.compose.BackHandler
import androidx.compose.ui.semantics.clearAndSetSemantics
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.TransformOrigin
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.clickable
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.entity.ReadingAnnotationEntity
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.data.db.entity.ReadingPreferenceEntity
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.ReadingDocument
import me.rerere.rikkahub.data.repository.ReadingRepository
import me.rerere.rikkahub.data.repository.ReadingSection
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import org.koin.compose.koinInject

private const val FILTER_ALL="all"
private const val FILTER_SERIES="series"
private const val FILTER_RECENT="recent"
private const val FILTER_FAVORITE="favorite"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingShelfPage(
    onOpenBook:(String)->Unit,
    onOpenSettings:()->Unit,
    repository:ReadingRepository=koinInject(),
){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val allItems by remember(repository) { repository.observeItems() }.collectAsState(initial=emptyList())
    val series by remember(repository) { repository.observeSeries() }.collectAsState(initial=emptyList())
    val groups by remember(repository) { repository.observeGroups() }.collectAsState(initial=emptyList())
    var filter by rememberSaveable{mutableStateOf(FILTER_ALL)}
    var groupMemberIds by remember{mutableStateOf<Set<String>>(emptySet())}
    var query by rememberSaveable{mutableStateOf("")}
    var searchHits by remember{mutableStateOf<List<String>>(emptyList())}
    var notice by remember{mutableStateOf<String?>(null)}
    var showNewGroup by remember{mutableStateOf(false)}
    var newGroupName by remember{mutableStateOf("")}
    var addGroupTarget by remember{mutableStateOf<ReadingItemEntity?>(null)}

    LaunchedEffect(filter,allItems){
        val id=filter.removePrefix("group:").takeIf{filter.startsWith("group:")}
        groupMemberIds=if(id==null)emptySet() else repository.groupMembers(id).map{it.readingItemId}.toSet()
    }
    LaunchedEffect(query,allItems){
        searchHits=if(query.isBlank())emptyList() else withContext(Dispatchers.IO){repository.search(query).map{it.item.readingItemId}.distinct()}
    }
    val visible=remember(allItems,filter,groupMemberIds,query,searchHits){
        when{
            query.isNotBlank()->allItems.filter{it.readingItemId in searchHits}
            filter==FILTER_SERIES->allItems.filter{it.seriesId!=null}
            filter==FILTER_RECENT->allItems.filter{it.lastOpenedAt!=null}.sortedByDescending{it.lastOpenedAt}
            filter==FILTER_FAVORITE->allItems.filter{it.favorite}
            filter.startsWith("group:")->allItems.filter{it.readingItemId in groupMemberIds}
            else->allItems
        }
    }
    var tools by rememberSaveable { mutableStateOf(false) }
    var expandedImport by rememberSaveable { mutableStateOf(false) }
    var layout by rememberSaveable { mutableStateOf(0) }
    val actor = LocalSettings.current.getCurrentAssistant().id.toString()
    val marks by remember(actor, repository) { repository.shelfMarks(actor) }.collectAsState(initial=emptyList())
    val byBook = remember(marks) { marks.groupBy { it.readingItemId } }
    var focusId by rememberSaveable(filter,query) { mutableStateOf<String?>(null) }
    val seriesById=remember(series){series.associateBy{it.seriesId}}

    val environment=Infoset.env
    val quiet=environment.reducedMotion || environment.lowGpu || environment.thermalSevere
    val time=rememberAmbientSeconds(paused=quiet || allItems.isEmpty() || layout==2)
    val lift=remember(scope, quiet) { BookLift(scope,quiet,time) }
    val expanded=lift.id?.let { id -> allItems.firstOrNull { it.readingItemId==id } }
    LaunchedEffect(expanded?.readingItemId,lift.id) {
        if(expanded==null && lift.id!=null) lift.settle(false)
    }
    BackHandler(enabled=expanded!=null) {lift.settle(false)}

    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)scope.launch{
            notice="正在迁入…"
            val result=runCatching{
                withContext(Dispatchers.IO){
                    val name=displayName(context.contentResolver,uri)
                    val bytes=requireNotNull(context.contentResolver.openInputStream(uri)).use{it.readBytes()}
                    repository.importLocal(uri.toString(),name,bytes)
                }
            }
            notice=result.fold({"已放进书架 · "+it.title},{"迁入失败 · "+(it.message?:"未知错误")})
        }
    }

    Scaffold(
        containerColor=Infoset.palette.base,
        modifier=Modifier.testTag("reading.shelf"),
        topBar={TopAppBar(
            navigationIcon={
                if(expanded==null) BackButton()
                else TextButton(onClick={lift.settle(false)}){Text("‹  书架")}
            },
            title={Text(if(expanded==null)"书架" else "书籍详情",fontWeight=FontWeight.Bold,maxLines=1)},
            actions={if(expanded==null) {
                TextButton(onClick={tools=!tools}) { Text(if(tools) "收起" else "找书") }
                TextButton(onClick={expandedImport=!expandedImport}) { Text(if(expandedImport) "关闭" else "＋ 导入") }
            }},
        )}
    ){padding->
        Box(Modifier.fillMaxSize().padding(padding)) {
        LazyColumn(
            Modifier.fillMaxSize().then(if(expanded!=null) Modifier.clearAndSetSemantics{} else Modifier),
            userScrollEnabled=expanded==null,
            contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp),
        ){
            if (allItems.isEmpty() || expandedImport || notice!=null) item{
                Surface(shape=CutCornerShape(topEnd=22.dp,bottomStart=8.dp),color=Infoset.palette.sheet){
                    Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        if (expandedImport || allItems.isEmpty()) {
                        Text("导入 Markdown、TXT、EPUB 或 PDF。旧作品会按系列排好。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Button(onClick={picker.launch(arrayOf("text/*","application/pdf","application/epub+zip","application/octet-stream"))}){Text("导入文件")}
                            OutlinedButton(onClick={
                                scope.launch{
                                    notice="正在从 Aire-memory 搬旧作品…"
                                    val result=runCatching{withContext(Dispatchers.IO){repository.importKnownAireMemoryWorks()}}
                                    notice=result.fold(
                                        {"发现 "+it.discovered+" · 新增 "+it.imported+" · 更新 "+it.updated+" · 失败 "+it.failedPaths.size},
                                        {"迁入失败 · "+(it.message?:"未知错误")}
                                    )
                                }
                            }){Text("迁入旧作品")}
                        }
                        }
                        notice?.let{ msg ->
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(msg,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                                TextButton({notice=null}) { Text("关闭") }
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("书脊","封面","列表").forEachIndexed { i,label ->
                        filterChip(label,layout==i) { layout=i; if(filter==FILTER_SERIES)filter=FILTER_ALL }
                    }
                    TextButton(onClick=onOpenSettings) { Text("阅读设置") }
                    Text(visible.size.toString()+" 本",color=Infoset.palette.ink2,style=MaterialTheme.typography.labelMedium)
                }
            }
            if(!tools && (query.isNotBlank() || filter!=FILTER_ALL)) item {
                AssistChip(onClick={query="";filter=FILTER_ALL},label={Text((query.takeIf{it.isNotBlank()} ?: when(filter) {
                    FILTER_SERIES -> "系列"
                    FILTER_RECENT -> "最近阅读"
                    FILTER_FAVORITE -> "收藏"
                    else -> groups.find{filter=="group:"+it.groupId}?.name ?: "分组"
                })+"  ×",maxLines=1)})
            }
            if(tools) item{
                OutlinedTextField(query,{query=it},label={Text("搜书名、作者、正文")},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("reading.search"))
            }
            if(tools) item{
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    filterChip("全部",filter==FILTER_ALL){filter=FILTER_ALL;query=""}
                    filterChip("系列",filter==FILTER_SERIES){filter=FILTER_SERIES;query=""}
                    filterChip("最近阅读",filter==FILTER_RECENT){filter=FILTER_RECENT;query=""}
                    filterChip("收藏",filter==FILTER_FAVORITE){filter=FILTER_FAVORITE;query=""}
                    groups.forEach{g->
                        val owner=if(g.ownerActorId==INFOSET_USER_ACTOR_ID)"我" else "Aire"
                        filterChip(g.name+" · "+owner,filter=="group:"+g.groupId){filter="group:"+g.groupId;query=""}
                    }
                    AssistChip(onClick={showNewGroup=true},label={Text("+ 分组")})
                }
            }
            if(filter==FILTER_SERIES&&query.isBlank()){
                visible.groupBy{it.seriesId}.forEach{(seriesId,books)->
                    val meta=seriesById[seriesId]
                    item(key="series-header:"+seriesId){
                        Column{
                            Text(meta?.title?:"未命名系列",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                            Text("连载中 · "+books.size+" 章",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                        }
                    }
                    items(books.sortedBy{it.seriesOrder?:Int.MAX_VALUE},key={it.readingItemId}){book->
                        bookCard(book,meta?.title,{onOpenBook(book.readingItemId)},{scope.launch{repository.setFavorite(book.readingItemId,!book.favorite)}},{addGroupTarget=book})
                    }
                }
            } else if (layout == 0 && visible.isNotEmpty()) {
                item("standing-books") {
                    key(filter,query) {
                        ShelfGallery(visible,byBook,actor,repository,lift,focusId,{ focusId=it },
                            { book -> book.seriesId?.let { seriesById[it]?.title } },onOpenBook,
                            { book -> scope.launch { repository.setFavorite(book.readingItemId,!book.favorite) } },
                            { book -> addGroupTarget=book })
                    }
                }
            }else if (layout == 1) {
                items(visible.chunked(2),key={ "shelf-" + it.first().readingItemId }) { pair ->
                    val palette = Infoset.palette
                    Row(Modifier.fillMaxWidth().drawBehind {
                        drawLine(palette.line, Offset(0f,size.height),Offset(size.width,size.height), 2.dp.toPx())
                    }.padding(bottom=8.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        pair.forEach { book ->
                            Column(Modifier.weight(1f)) {
                                ShelfCover(book,book.seriesId?.let{seriesById[it]?.title},lift){onOpenBook(book.readingItemId)}
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                                    TextButton({ scope.launch { repository.setFavorite(book.readingItemId,!book.favorite) } }) { Text(if(book.favorite)"★" else "☆") }
                                    TextButton({addGroupTarget=book}) { Text("分组") }
                                }
                            }
                        }
                        if(pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }else{
                items(visible,key={it.readingItemId}){book->
                    bookCard(book,book.seriesId?.let{seriesById[it]?.title},{onOpenBook(book.readingItemId)},{scope.launch{repository.setFavorite(book.readingItemId,!book.favorite)}},{addGroupTarget=book})
                }
            }
            if(visible.isEmpty())item{
                Box(Modifier.fillMaxWidth().padding(vertical=48.dp),contentAlignment=Alignment.Center){Text(if(allItems.isEmpty()) "书架这里还空着。" else "这里没有匹配的书",color=MaterialTheme.colorScheme.onSurfaceVariant)}
            }
        }
        if(expanded!=null) key(expanded.readingItemId) {
            JacketDetails(lift,expanded,expanded.seriesId?.let{seriesById[it]?.title},
                byBook[expanded.readingItemId].orEmpty(),actor) {
                val id=expanded.readingItemId
                focusId=id
                lift.settle(false)
                onOpenBook(id)
            }
        }
        }
    }

    if(showNewGroup)AlertDialog(
        onDismissRequest={showNewGroup=false},
        title={Text("新建书架分组")},
        text={OutlinedTextField(newGroupName,{newGroupName=it},label={Text("分组名称")})},
        confirmButton={TextButton(onClick={
            val name=newGroupName.trim()
            if(name.isNotEmpty())scope.launch{repository.createGroup(INFOSET_USER_ACTOR_ID,name)}
            newGroupName="";showNewGroup=false
        }){Text("创建")}},
        dismissButton={TextButton(onClick={showNewGroup=false}){Text("取消")}},
    )

    addGroupTarget?.let{book->
        val ownGroups=groups.filter{it.ownerActorId==INFOSET_USER_ACTOR_ID}
        AlertDialog(
            onDismissRequest={addGroupTarget=null},
            title={Text("放进分组")},
            text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                if(ownGroups.isEmpty())Text("先新建一个自己的分组。")
                ownGroups.forEach{g->TextButton(onClick={
                    scope.launch{repository.addToGroup(INFOSET_USER_ACTOR_ID,g.groupId,book.readingItemId)}
                    addGroupTarget=null
                }){Text(g.name)}}
            }},
            confirmButton={TextButton(onClick={addGroupTarget=null}){Text("完成")}},
        )
    }
}

@Composable private fun filterChip(label:String,selected:Boolean,onClick:()->Unit)=FilterChip(selected=selected,onClick=onClick,label={Text(label)})

@Composable
private fun bookCard(item:ReadingItemEntity,seriesTitle:String?,onOpen:()->Unit,onFavorite:()->Unit,onAddGroup:()->Unit){
    val p = Infoset.palette
    val cover = if (item.favorite) p.gold else p.accent
    Surface(onClick=onOpen, shape=CutCornerShape(topEnd=18.dp,bottomEnd=5.dp), color=p.sheet,
        contentColor=p.ink, modifier=Modifier.fillMaxWidth().testTag("reading.book."+item.readingItemId)) {
        Column(Modifier.drawBehind {
            val spine = 14.dp.toPx()
            drawRect(cover.copy(alpha=.18f), size=androidx.compose.ui.geometry.Size(spine,size.height))
            for (x in listOf(spine,spine+3.dp.toPx())) {
                drawLine(cover.copy(alpha=.6f),Offset(x,0f),Offset(x,size.height),.65.dp.toPx())
            }
            val axis = Offset(size.width-29.dp.toPx(),size.height*.46f)
            for (r in listOf(30.dp,42.dp,65.dp)) {
                drawCircle(cover,r.toPx(),axis,alpha=.12f,style=Stroke(.7.dp.toPx()))
            }
            fourStar(axis,6.dp.toPx(),p.gold)
            if (item.favorite) drawLine(p.gold,Offset(spine*.5f,0f),Offset(spine*.5f,32.dp.toPx()),6.dp.toPx())
        }.padding(start=32.dp, end=16.dp, top=18.dp, bottom=8.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Row(verticalAlignment=Alignment.Top){
                Column(Modifier.weight(1f)){
                    Text(item.title,fontFamily=androidx.compose.ui.text.font.FontFamily.Serif,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                    item.author?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                }
                Text(item.sourceKind.uppercase(Locale.ROOT),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)
            }
            seriesTitle?.let{title->
                Text(title+" · 连载中"+(item.seriesOrder?.let{" · "+(it+1)}?:""),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
            }
            Text("v"+item.documentVersion+" · "+item.sourcePath.substringAfterLast('/'),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                TextButton(onClick=onFavorite){Text(if(item.favorite)"★ 已收藏" else "☆ 收藏")}
                TextButton(onClick=onAddGroup){Text("分组")}
                Spacer(Modifier.weight(1f))
                TextButton(onClick=onOpen){Text("继续读")}
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingBookPage(
    itemId:String,
    documentVersion:Int?=null,
    onOpenSettings:()->Unit,
    repository:ReadingRepository=koinInject(),
){
    val scope=rememberCoroutineScope()
    var document by remember(itemId,documentVersion){mutableStateOf<ReadingDocument?>(null)}
    var loadError by remember{mutableStateOf<String?>(null)}
    val observedPreference by remember(repository) { repository.observePreference() }.collectAsState(initial=null)
    val prefs=observedPreference?:ReadingPreferenceEntity()

    LaunchedEffect(itemId,documentVersion){
        runCatching{withContext(Dispatchers.IO){repository.openDocument(itemId,documentVersion)}}
            .onSuccess{document=it;loadError=null}
            .onFailure{loadError=it.message?:"无法打开"}
    }

    val bg=when(prefs.theme){"PAPER"->Color(0xFFF4EEDF);"NIGHT"->Color(0xFF101215);else->MaterialTheme.colorScheme.background}
    val fg=when(prefs.theme){"NIGHT"->Color(0xFFE9EDF2);"PAPER"->Color(0xFF2B2924);else->MaterialTheme.colorScheme.onBackground}

    Scaffold(
        modifier=Modifier.testTag("reading.reader"),
        topBar={TopAppBar(navigationIcon={BackButton()},title={Text(document?.item?.title?:"阅读")},actions={TextButton(onClick=onOpenSettings){Text("Aa")}})},
        containerColor=bg,
        contentColor=fg,
    ){padding->
        Box(Modifier.fillMaxSize().padding(padding).background(bg)){
            when{
                loadError!=null->Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text(loadError!!)}
                document==null->Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()}
                else->readingLoaded(requireNotNull(document),prefs,repository,scope,fg)
            }
            if(prefs.brightness<.999f)Box(Modifier.matchParentSize().background(Color.Black.copy(alpha=(1f-prefs.brightness)*.62f)))
        }
    }
}

@Composable
private fun readingLoaded(document:ReadingDocument,prefs:ReadingPreferenceEntity,repository:ReadingRepository,scope:kotlinx.coroutines.CoroutineScope,contentColor:Color){
    var saved by remember(document.item.readingItemId,document.documentVersion){mutableStateOf<me.rerere.rikkahub.data.db.entity.ReadingProgressEntity?>(null)}
    var search by rememberSaveable{mutableStateOf("")}
    var jumpTo by remember(document){mutableStateOf<Pair<String,Int>?>(null)}
    fun go(id:String) { jumpTo=id to ((jumpTo?.second ?: 0)+1) }
    var chapterMenu by remember{mutableStateOf(false)}
    val partner = LocalSettings.current.getCurrentAssistant().id.toString()
    var other by remember(document, partner) { mutableStateOf<me.rerere.rikkahub.data.db.entity.ReadingProgressEntity?>(null) }
    var ready by remember(document, partner) { mutableStateOf(false) }
    LaunchedEffect(document, partner) {
        saved=repository.progress(INFOSET_USER_ACTOR_ID,document.item.readingItemId,document.documentVersion)
        other=repository.progress(partner,document.item.readingItemId,document.documentVersion)
        ready = true
    }
    if (!ready) return
    if(document.sections.isEmpty()) {
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){ Text("这本书还没有正文",color=contentColor) }
        return
    }
    val annotations by remember(document) { repository.observeAnnotations(document.item.readingItemId,document.documentVersion) }.collectAsState(initial=emptyList())
    val liveMarks by remember(document,partner) { repository.observeMarks(document.item.readingItemId,document.documentVersion,partner) }
        .collectAsState(initial=listOfNotNull(saved,other))
    val matches=remember(document.sections,search){if(search.isBlank())emptyList()else document.sections.filter{it.title?.contains(search,true)==true||it.text.contains(search,true)}}

    Column(Modifier.fillMaxSize()){
        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(search,{search=it},placeholder={Text("在本书中搜索")},singleLine=true,modifier=Modifier.weight(1f))
            Box{
                TextButton(onClick={chapterMenu=true}){Text("章节")}
                DropdownMenu(chapterMenu,{chapterMenu=false}){
                    document.sections.forEach{s->DropdownMenuItem(text={Text(s.title?:s.id)},onClick={go(s.id);chapterMenu=false})}
                }
            }
        }
        if (liveMarks.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            listOf("我" to liveMarks.find{it.actorId==INFOSET_USER_ACTOR_ID},"Aire" to liveMarks.find{it.actorId==partner}).forEach { (name, marker) ->
                if (marker != null && document.sections.any { it.id == marker.sectionId }) {
                    TextButton({ go(marker.sectionId) }) {
                        Text(name + "  ▾  " + (marker.progress * 100).toInt() + "%",
                            color = if (name == "我") Infoset.palette.accent else Infoset.palette.gold)
                    }
                }
            }
        }
        if(search.isNotBlank())Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Text(matches.size.toString()+" 处",style=MaterialTheme.typography.labelMedium)
            matches.take(12).forEach{s->AssistChip(onClick={go(s.id)},label={Text(s.title?:s.id)})}
        }
        if(prefs.pageMode=="SCROLL")readingScrollMode(document,prefs,saved,annotations,repository,scope,contentColor,jumpTo)
        else readingPagedMode(document,prefs,saved,annotations,repository,scope,contentColor,jumpTo)
    }
}

@Composable
private fun readingPagedMode(
    document:ReadingDocument,prefs:ReadingPreferenceEntity,saved:me.rerere.rikkahub.data.db.entity.ReadingProgressEntity?,
    annotations:List<ReadingAnnotationEntity>,repository:ReadingRepository,scope:kotlinx.coroutines.CoroutineScope,contentColor:Color,jumpTo:Pair<String,Int>?
){
    val initial=document.sections.indexOfFirst{it.id==saved?.sectionId}.takeIf{it>=0}?:0
    val pager=rememberPagerState(initialPage=initial){document.sections.size.coerceAtLeast(1)}
    val quiet=Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    LaunchedEffect(jumpTo){
        val i=document.sections.indexOfFirst{it.id==jumpTo?.first}
        if(i>=0) { if(quiet) pager.scrollToPage(i) else pager.animateScrollToPage(i) }
    }
    val offsets=remember(document){mutableMapOf<String,Int>().apply{saved?.let{put(it.sectionId,it.anchorOffset)}}}
    LaunchedEffect(prefs.autoPageEnabled,pager.settledPage,prefs.autoPageIntervalMs,pager.isScrollInProgress){
        if(prefs.autoPageEnabled && !pager.isScrollInProgress && pager.settledPage<document.sections.lastIndex){
            delay(prefs.autoPageIntervalMs)
            if(quiet) pager.scrollToPage(pager.settledPage+1) else pager.animateScrollToPage(pager.settledPage+1)
        }
    }
    Column(Modifier.fillMaxSize()){
        if(prefs.progressVisible)Text((pager.currentPage+1).toString()+" / "+document.sections.size,Modifier.align(Alignment.End).padding(horizontal=16.dp,vertical=4.dp),style=MaterialTheme.typography.labelSmall,color=contentColor.copy(alpha=.6f))
        HorizontalPager(state=pager,modifier=Modifier.fillMaxSize()){page->
            val section=document.sections[page]
            Box(Modifier.fillMaxSize().graphicsLayer {
                if(!quiet) {
                    val turn=(page-pager.currentPage-pager.currentPageOffsetFraction).coerceIn(-1f,1f)
                    transformOrigin=TransformOrigin(if(turn<0f) 1f else 0f,.5f)
                    cameraDistance=16f*density
                    rotationY=turn*24f
                    alpha=1f-kotlin.math.abs(turn)*.4f
                }
            }) {
            sectionPage(section,document,prefs,offsets[section.id]?:0,annotations.filter{it.sectionId==section.id},repository,scope,contentColor,
                active=page==pager.settledPage && !pager.isScrollInProgress,onAnchor={offsets[section.id]=it})
            }
        }
    }
}

@Composable
private fun sectionPage(
    section:ReadingSection,document:ReadingDocument,prefs:ReadingPreferenceEntity,restoredAnchor:Int,
    annotations:List<ReadingAnnotationEntity>,repository:ReadingRepository,scope:kotlinx.coroutines.CoroutineScope,contentColor:Color,
    active:Boolean,onAnchor:(Int)->Unit,
){
    val scroll=rememberScrollState()
    var restored by remember(section.id){mutableStateOf(false)}
    LaunchedEffect(scroll.maxValue,restoredAnchor,section.id){
        if(!restored&&scroll.maxValue in 1 until Int.MAX_VALUE){
            val target=if(section.text.isEmpty())0 else (scroll.maxValue*(restoredAnchor.toFloat()/section.text.length.coerceAtLeast(1))).toInt()
            scroll.scrollTo(target.coerceIn(0,scroll.maxValue));restored=true
        }else if(scroll.maxValue==0)restored=true
    }
    LaunchedEffect(scroll.isScrollInProgress,restored,active){
        if(active && restored && !scroll.isScrollInProgress){
            val anchor=if(scroll.maxValue<=0)0 else (section.text.length*(scroll.value.toFloat()/scroll.maxValue)).toInt().coerceIn(0,section.text.length)
            onAnchor(anchor)
            val progress=chapterProgress(section.index,document.sections.size,scroll.value,scroll.maxValue)
            repository.saveProgress(INFOSET_USER_ACTOR_ID,document.item.readingItemId,document.documentVersion,section.id,anchor,progress)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy((14f*prefs.paragraphSpacing).dp)){
        section.title?.let{Text(it,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold,color=contentColor)}
        SelectionContainer{MarkdownBlock(section.text,style=MaterialTheme.typography.bodyLarge.copy(color=contentColor,fontSize=(17f*prefs.fontScale).sp,lineHeight=(17f*prefs.fontScale*prefs.lineSpacing).sp),modifier=Modifier.fillMaxWidth())}
        annotationComposer(section,document,repository,scope)
        annotations.forEach{annotationThread(it,repository,scope,contentColor)}
        Spacer(Modifier.height(64.dp))
    }
}

@Composable
private fun readingScrollMode(
    document:ReadingDocument,prefs:ReadingPreferenceEntity,saved:me.rerere.rikkahub.data.db.entity.ReadingProgressEntity?,
    annotations:List<ReadingAnnotationEntity>,repository:ReadingRepository,scope:kotlinx.coroutines.CoroutineScope,contentColor:Color,jumpTo:Pair<String,Int>?
){
    val initial=document.sections.indexOfFirst{it.id==saved?.sectionId}.takeIf{it>=0}?:0
    val state=rememberLazyListState(initialFirstVisibleItemIndex=initial)
    val quiet=Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    var ready by remember(document) { mutableStateOf(false) }
    LaunchedEffect(document) {
        val first=snapshotFlow { state.layoutInfo.visibleItemsInfo.firstOrNull() }.first { it!=null }
        if(first!=null && first.index==initial && saved!=null && saved.anchorOffset>0 && !state.isScrollInProgress) {
            val n=document.sections[initial].text.length.coerceAtLeast(1)
            val viewport=state.layoutInfo.viewportEndOffset-state.layoutInfo.viewportStartOffset
            val range=(first.size-viewport).coerceAtLeast(0)
            state.scrollToItem(initial,(range*(saved.anchorOffset.toFloat()/n).coerceIn(0f,1f)).toInt())
        }
        ready=true
    }
    LaunchedEffect(jumpTo,ready){
        if(!ready) return@LaunchedEffect
        val i=document.sections.indexOfFirst{it.id==jumpTo?.first}
        if(i>=0) { if(quiet) state.scrollToItem(i) else state.animateScrollToItem(i) }
    }
    LaunchedEffect(state.isScrollInProgress,ready){
        if(ready && !state.isScrollInProgress){
            val layout=state.layoutInfo
            val row=if(!state.canScrollForward) layout.visibleItemsInfo.lastOrNull() else layout.visibleItemsInfo.firstOrNull()
            if(row!=null) {
                val section=document.sections.getOrNull(row.index) ?: return@LaunchedEffect
                val range=(row.size-(layout.viewportEndOffset-layout.viewportStartOffset)).coerceAtLeast(0)
                val offset=if(!state.canScrollForward) range else state.firstVisibleItemScrollOffset
                val anchor=if(range>0) (section.text.length*(offset.toFloat()/range).coerceIn(0f,1f)).toInt() else 0
                repository.saveProgress(INFOSET_USER_ACTOR_ID,document.item.readingItemId,document.documentVersion,section.id,anchor,
                    chapterProgress(row.index,document.sections.size,offset,range))
            }
        }
    }
    LazyColumn(state=state,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy((18f*prefs.paragraphSpacing).dp)){
        items(document.sections,key={it.id}){section->
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                section.title?.let{Text(it,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold,color=contentColor)}
                SelectionContainer{MarkdownBlock(section.text,style=MaterialTheme.typography.bodyLarge.copy(color=contentColor,fontSize=(17f*prefs.fontScale).sp,lineHeight=(17f*prefs.fontScale*prefs.lineSpacing).sp))}
                annotationComposer(section,document,repository,scope)
                annotations.filter{it.sectionId==section.id}.forEach{annotationThread(it,repository,scope,contentColor)}
            }
            HorizontalDivider(Modifier.padding(top=14.dp),color=contentColor.copy(alpha=.12f))
        }
    }
}

@Composable
private fun annotationComposer(section:ReadingSection,document:ReadingDocument,repository:ReadingRepository,scope:kotlinx.coroutines.CoroutineScope){
    var open by remember(section.id){mutableStateOf(false)}
    var quote by remember(section.id){mutableStateOf("")}
    var note by remember(section.id){mutableStateOf("")}
    TextButton(onClick={quote=section.text.take(320);note="";open=true}){Text("高亮 / 批注")}
    if(open)AlertDialog(
        onDismissRequest={open=false},title={Text("写在这一段旁边")},
        text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
            OutlinedTextField(quote,{quote=it},label={Text("高亮原文")},minLines=2,maxLines=5)
            OutlinedTextField(note,{note=it},label={Text("旁注")},minLines=2,maxLines=5)
        }},
        confirmButton={TextButton(onClick={
            val q=quote.trim()
            if(q.isNotEmpty()){
                val start=section.text.indexOf(q).coerceAtLeast(0)
                scope.launch{repository.addAnnotation(INFOSET_USER_ACTOR_ID,document.item.readingItemId,document.documentVersion,section.id,start,(start+q.length).coerceAtMost(section.text.length),q,note)}
            }
            open=false
        }){Text("记下")}},
        dismissButton={TextButton(onClick={open=false}){Text("取消")}},
    )
}

@Composable
private fun annotationThread(annotation:ReadingAnnotationEntity,repository:ReadingRepository,scope:kotlinx.coroutines.CoroutineScope,contentColor:Color){
    val comments by repository.observeComments(annotation.annotationId).collectAsState(initial=emptyList())
    var reply by remember(annotation.annotationId){mutableStateOf("")}
    Surface(shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.42f),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Text("“"+annotation.quote+"”",style=MaterialTheme.typography.bodySmall,color=contentColor.copy(alpha=.74f))
            annotation.note?.let{Text(it,color=contentColor)}
            Text(if(annotation.actorId==INFOSET_USER_ACTOR_ID)"我" else "Aire",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)
            comments.forEach{c->Text((if(c.actorId==INFOSET_USER_ACTOR_ID)"我： " else "Aire： ")+c.body,style=MaterialTheme.typography.bodySmall,color=contentColor)}
            Row(verticalAlignment=Alignment.CenterVertically){
                OutlinedTextField(reply,{reply=it},placeholder={Text("继续讨论")},singleLine=true,modifier=Modifier.weight(1f))
                TextButton(onClick={val t=reply.trim();if(t.isNotEmpty())scope.launch{repository.reply(INFOSET_USER_ACTOR_ID,annotation.annotationId,t)};reply=""}){Text("发送")}
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingSettingsPage(repository:ReadingRepository=koinInject()){
    val scope=rememberCoroutineScope()
    val observed by remember(repository) { repository.observePreference() }.collectAsState(initial=null)
    val prefs=observed?:ReadingPreferenceEntity()
    var fontScale by remember(prefs.fontScale){mutableFloatStateOf(prefs.fontScale)}
    var lineSpacing by remember(prefs.lineSpacing){mutableFloatStateOf(prefs.lineSpacing)}
    var paragraphSpacing by remember(prefs.paragraphSpacing){mutableFloatStateOf(prefs.paragraphSpacing)}
    var brightness by remember(prefs.brightness){mutableFloatStateOf(prefs.brightness)}
    fun update(transform:(ReadingPreferenceEntity)->ReadingPreferenceEntity){scope.launch{repository.setPreference(transform)}}

    Scaffold(modifier=Modifier.testTag("reading.settings"),topBar={TopAppBar(navigationIcon={BackButton()},title={Text("阅读设置")})}){padding->
        LazyColumn(Modifier.fillMaxSize().padding(padding),contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
            item{
                Text("所有书共用这一套设置",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                Text("从共读 App 或系统设置进入，改的都是同一份事实。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item{settingSlider("字号",fontScale,.7f..2f,{fontScale=it}){update{it.copy(fontScale=fontScale)}}}
            item{settingSlider("行距",lineSpacing,1f..2.4f,{lineSpacing=it}){update{it.copy(lineSpacing=lineSpacing)}}}
            item{settingSlider("段距",paragraphSpacing,.5f..2.5f,{paragraphSpacing=it}){update{it.copy(paragraphSpacing=paragraphSpacing)}}}
            item{settingSlider("阅读亮度",brightness,.25f..1f,{brightness=it}){update{it.copy(brightness=brightness)}}}
            item{
                Text("阅读背景",style=MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    listOf("SYSTEM" to "跟随系统","PAPER" to "纸张","NIGHT" to "夜读").forEach{(id,label)->FilterChip(prefs.theme==id,{update{it.copy(theme=id)}},{Text(label)})}
                }
            }
            item{
                Text("翻页方式",style=MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    FilterChip(prefs.pageMode=="PAGED",{update{it.copy(pageMode="PAGED")}},{Text("左右分页")})
                    FilterChip(prefs.pageMode=="SCROLL",{update{it.copy(pageMode="SCROLL")}},{Text("连续滚动")})
                }
            }
            item{toggleSetting("显示阅读进度",prefs.progressVisible){v->update{it.copy(progressVisible=v)}}}
            item{toggleSetting("自动翻页",prefs.autoPageEnabled){v->update{it.copy(autoPageEnabled=v)}}}
            if(prefs.autoPageEnabled)item{
                Text("自动翻页间隔 · "+(prefs.autoPageIntervalMs/1000)+"s",style=MaterialTheme.typography.titleSmall)
                Slider(prefs.autoPageIntervalMs.toFloat(),{v->update{it.copy(autoPageIntervalMs=v.toLong())}},valueRange=3000f..60000f)
            }
        }
    }
}

@Composable
private fun settingSlider(title:String,value:Float,range:ClosedFloatingPointRange<Float>,onValue:(Float)->Unit,onFinished:()->Unit){
    Column{
        Text(title+" · "+"%.2f".format(Locale.US,value),style=MaterialTheme.typography.titleSmall)
        Slider(value,onValue,valueRange=range,onValueChangeFinished=onFinished)
    }
}
@Composable
private fun toggleSetting(title:String,checked:Boolean,onChecked:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(title,Modifier.weight(1f));Switch(checked,onChecked)}
}
private fun displayName(resolver:android.content.ContentResolver,uri:Uri):String{
    resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{c->if(c.moveToFirst())return c.getString(0)}
    return uri.lastPathSegment?.substringAfterLast('/')?:"document.txt"
}

@Composable
private fun ShelfCover(book: ReadingItemEntity, series: String?, lift: BookLift, read: () -> Unit) {
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(5.dp)) {
        LiftSource(book,lift,Modifier.widthIn(max=216.dp).fillMaxWidth())
        TextButton(onClick=read,modifier=Modifier.fillMaxWidth().testTag("reading.book."+book.readingItemId)) {
            Text(book.title+"  ›",maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Text(listOfNotNull(series,book.seriesOrder?.let { "卷 "+(it+1) },book.author,book.sourceKind.uppercase(Locale.ROOT),"v"+book.documentVersion)
            .joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=Infoset.palette.ink2,
            maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
internal fun StandingBook(book: ReadingItemEntity, repository: ReadingRepository, selected: Boolean,
    mine: Float, theirs: Float, select: () -> Unit) {
    val bytes by produceState(0L, book.sourceObjectId, book.documentVersion) {
        value = repository.volumeBytes(book) ?: 0L
    }
    val hue = listOf(0xFF163560,0xFF426675,0xFF44345D,0xFF314568,0xFF623C41)
    val leather = Color(hue[(book.seriesId ?: book.readingItemId).hashCode().ushr(1) % hue.size])
    val gold = Color(0xFFFFD490)
    val blue = Color(0xFF77CBFF)
    val thickness = (kotlin.math.ln(1.0 + bytes/12000.0) * 4).toInt().coerceIn(0,20)
    val quiet=Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val width by animateDpAsState((48 + thickness + if (selected) 6 else 0).coerceAtMost(70).dp,
        animationSpec=androidx.compose.animation.core.tween(if(quiet) 0 else InfosetMotion.SHORT,easing=InfosetMotion.Std),label="Spine width")
    val title = remember(book.title) {
        val chars = book.title.filterNot { it.isWhitespace() }.codePoints().toArray()
        chars.take(if(chars.size > 8) 7 else 8).joinToString("\n") { String(Character.toChars(it)) } +
            if (chars.size > 8) "\n…" else ""
    }
    Box(Modifier.width(width).height((185 + thickness).dp).graphicsLayer {
        shadowElevation = if (selected) 8.dp.toPx() else 2.dp.toPx()
    }.semantics { contentDescription = book.title }.clickable(onClickLabel = if(selected) "开始阅读" else "抽出这本书", onClick = select)
        .drawBehind {
            val w = size.width
            val h = size.height
            drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF101725), leather,
                androidx.compose.ui.graphics.lerp(leather,Color.White,.18f),leather,Color(0xFF101725))),
                cornerRadius=androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
            for (y in listOf(.06f,.085f,.90f,.925f)) {
                drawLine(gold.copy(alpha=.7f),Offset(.09f*w,y*h),Offset(.91f*w,y*h),.65.dp.toPx())
            }
            for (i in 1..3) drawLine(Color.White.copy(.24f),Offset(w-i*1.3.dp.toPx(),4f),Offset(w-i*1.3.dp.toPx(),h-4f),.4.dp.toPx())
            listOf(mine to blue,theirs to gold).forEachIndexed { i,(fraction,ink) ->
                val x = w*(if(i==0) .125f else .875f)
                drawLine(ink.copy(.14f), Offset(x,h*.88f),Offset(x,h*.11f),2.dp.toPx())
                drawLine(ink, Offset(x,h*.88f),Offset(x,h*(.88f-.77f*fraction.coerceIn(0f,1f))),2.dp.toPx())
            }
            if (mine >= 1f && theirs >= 1f) drawLine(gold,Offset(w*.125f,h*.11f),Offset(w*.875f,h*.11f),2.dp.toPx())
            if(selected) {
                drawRoundRect(Brush.verticalGradient(listOf(gold.copy(.25f),Color.Transparent,blue.copy(.17f))),
                    cornerRadius=androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                drawLine(gold,Offset(1.dp.toPx(),0f),Offset(1.dp.toPx(),h),1.dp.toPx())
            }
            if(book.favorite) fourStar(Offset(w*.5f,h*.048f),5.dp.toPx(),gold)
        }, contentAlignment=Alignment.Center) {
        Text(title, color=Color(0xFFFFF1CB), fontSize=15.sp, lineHeight=17.sp,
            textAlign=androidx.compose.ui.text.style.TextAlign.Center,
            fontFamily=androidx.compose.ui.text.font.FontFamily.Serif, maxLines=8)
    }
}
