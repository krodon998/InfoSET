package me.rerere.rikkahub.ui.pages.desktop

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.InfoOsDesktopFolder
import me.rerere.rikkahub.data.datastore.InfoOsDesktopItem
import me.rerere.rikkahub.data.datastore.InfoOsDesktopItemKind
import me.rerere.rikkahub.data.datastore.InfoOsSettings
import kotlin.math.abs
import kotlin.math.roundToInt

private val DesktopInk = Color(0xFF327F9E)
private val DesktopGlass = Color.White.copy(alpha = 0.72f)

private enum class InfoSetSurface(val id: String, @StringRes val labelRes: Int) {
    Chat("chat", R.string.infoset_desktop_chat),
    Memory("memory", R.string.infoset_desktop_memory),
    Mailbox("mailbox", R.string.infoset_desktop_mailbox),
    Diary("daybook", R.string.infoset_daybook),
    Agenda("agenda", R.string.infoset_agenda),
    Reading("reading", R.string.infoset_desktop_reading),
    Habitat("habitat", R.string.infoset_desktop_habitat),
    Settings("settings", R.string.infoset_desktop_settings),
}

private enum class InfoSetWidget(val id: String, @StringRes val titleRes: Int) {
    Memory("memory", R.string.infoset_desktop_memory),
    Mailbox("mailbox", R.string.infoset_desktop_mailbox),
    QuickAccess("quick-access", R.string.infoos_desktop_quick_widget),
}

@Composable
fun InfoSetDesktopPage(
    infoOsSettings: InfoOsSettings,
    onUpdateInfoOsSettings: ((InfoOsSettings) -> InfoOsSettings) -> Unit,
    onOpenChat: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenHabitat: () -> Unit,
    onOpenMailbox: () -> Unit,
    onOpenReading: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiary: () -> Unit = {},
    onOpenAgenda: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val registryIds = remember { InfoSetSurface.entries.map { it.id } }
    val normalized = remember(infoOsSettings) {
        normalizeDesktopSettings(infoOsSettings, registryIds)
    }
    LaunchedEffect(normalized, infoOsSettings) {
        if (normalized != infoOsSettings) onUpdateInfoOsSettings { normalized }
    }
    val pages = normalized.desktopPages
    val pagerState = rememberPagerState(initialPage = 1) { pages.size + 1 }
    val scope = rememberCoroutineScope()
    var drawerOpen by remember { mutableStateOf(false) }
    var widgetPickerOpen by remember { mutableStateOf(false) }
    var widgetDestinationMinusOne by remember { mutableStateOf(false) }
    var openFolderId by remember { mutableStateOf<String?>(null) }
    val activeWallpaper = normalized.wallpapers.find { it.id == normalized.activeWallpaperId }

    fun update(transform: (InfoOsSettings) -> InfoOsSettings) {
        onUpdateInfoOsSettings { current ->
            transform(normalizeDesktopSettings(current, registryIds))
        }
    }
    fun actionFor(surface: InfoSetSurface): () -> Unit = when (surface) {
        InfoSetSurface.Habitat -> onOpenHabitat
        InfoSetSurface.Chat -> onOpenChat
        InfoSetSurface.Memory -> onOpenMemory
        InfoSetSurface.Mailbox -> onOpenMailbox
        InfoSetSurface.Diary -> onOpenDiary
        InfoSetSurface.Agenda -> onOpenAgenda
        InfoSetSurface.Reading -> onOpenReading
        InfoSetSurface.Settings -> onOpenSettings
    }

    Box(modifier.fillMaxSize()) {
        DesktopWallpaper(
            activeWallpaper?.homeUri,
            activeWallpaper?.homeScale ?: 1f,
            activeWallpaper?.homeOffsetX ?: 0f,
            activeWallpaper?.homeOffsetY ?: 0f,
        )
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { pagerIndex ->
            if (pagerIndex == 0) {
                MinusOnePage(
                    settings = normalized,
                    onAddWidget = {
                        widgetDestinationMinusOne = true
                        widgetPickerOpen = true
                    },
                    onRemove = { id ->
                        if (!normalized.layoutLocked) update { removeDesktopItem(it, id) }
                    },
                    onOpenMemory = onOpenMemory,
                    onOpenMailbox = onOpenMailbox,
                    onOpenSettings = onOpenSettings,
                )
            } else {
                val page = pages[pagerIndex - 1]
                DesktopHomePage(
                    settings = normalized,
                    pageIndex = pagerIndex - 1,
                    pageId = page.id,
                    items = page.items,
                    onOpenSurface = { actionFor(it)() },
                    onOpenFolder = { openFolderId = it },
                    onDrop = { sourceIndex, source, drag ->
                        if (!normalized.layoutLocked) {
                            update { current ->
                                handleDesktopDrop(current, pagerIndex - 1, sourceIndex, source, drag)
                            }
                        }
                    },
                    onAddPage = {
                        update { addDesktopPage(it, "home-${System.currentTimeMillis()}") }
                    },
                    onRemovePage = {
                        update { removeDesktopPage(it, page.id) }
                        scope.launch {
                            pagerState.animateScrollToPage((pagerIndex - 1).coerceAtLeast(1))
                        }
                    },
                    onAddWidget = {
                        widgetDestinationMinusOne = false
                        widgetPickerOpen = true
                    },
                )
            }
        }
        PageIndicator(
            count = pages.size + 1,
            selected = pagerState.currentPage,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(
                bottom = if (normalized.dockVisible && pagerState.currentPage > 0) (52 * normalized.dockScale + 40).dp else 34.dp,
            ),
        )
        if (normalized.dockVisible && pagerState.currentPage > 0) {
            DesktopDock(
                settings = normalized,
                onOpenDrawer = { drawerOpen = true },
                onOpenSurface = { actionFor(it)() },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(18.dp),
            )
        }
        var drawerDrag by remember { mutableFloatStateOf(0f) }
        Box(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().fillMaxWidth().height(42.dp)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onVerticalDrag = { _, amount -> drawerDrag += amount },
                        onDragEnd = {
                            if (drawerDrag < -36f) drawerOpen = true
                            drawerDrag = 0f
                        },
                        onDragCancel = { drawerDrag = 0f },
                    )
                }
        )
        if (drawerOpen) {
            AppDrawer(
                settings = normalized,
                onDismiss = { drawerOpen = false },
                onOpen = {
                    drawerOpen = false
                    actionFor(it)()
                },
                onAddToHome = { surface ->
                    val pageId = pages.getOrNull((pagerState.currentPage - 1).coerceAtLeast(0))?.id
                        ?: pages.first().id
                    update { addAppToDesktop(it, surface.id, pageId) }
                },
                onOpenWidgets = {
                    drawerOpen = false
                    widgetDestinationMinusOne = pagerState.currentPage == 0
                    widgetPickerOpen = true
                },
            )
        }
        if (widgetPickerOpen) {
            WidgetPicker(
                onDismiss = { widgetPickerOpen = false },
                onAdd = { widget ->
                    val instanceId = System.currentTimeMillis().toString()
                    update { current ->
                        if (widgetDestinationMinusOne) {
                            addWidgetToMinusOne(current, widget.id, instanceId)
                        } else {
                            val pageId = pages.getOrNull((pagerState.currentPage - 1).coerceAtLeast(0))?.id
                                ?: pages.first().id
                            addWidgetToDesktop(current, widget.id, instanceId, pageId)
                        }
                    }
                    widgetPickerOpen = false
                },
            )
        }
        val openFolder = normalized.desktopFolders.find { it.id == openFolderId }
        if (openFolder != null) {
            DesktopFolderOverlay(
                folder = openFolder,
                onDismiss = { openFolderId = null },
                onRename = { name ->
                    update { current ->
                        current.copy(desktopFolders = current.desktopFolders.map { folder ->
                            if (folder.id == openFolder.id) folder.copy(name = name) else folder
                        })
                    }
                },
                onOpenSurface = { actionFor(it)() },
                onMoveOut = { appId ->
                    val pageId = pages.getOrNull((pagerState.currentPage - 1).coerceAtLeast(0))?.id
                        ?: pages.first().id
                    update { removeAppFromFolder(it, appId, openFolder.id, pageId) }
                },
                onDelete = {
                    update { deleteDesktopFolder(it, openFolder.id) }
                    openFolderId = null
                },
            )
        }
    }
}

private fun handleDesktopDrop(
    settings: InfoOsSettings,
    pageIndex: Int,
    sourceIndex: Int,
    source: InfoOsDesktopItem,
    drag: Offset,
): InfoOsSettings {
    val page = settings.desktopPages.getOrNull(pageIndex) ?: return settings
    if (abs(drag.x) > 2.4f) {
        val destinationIndex = if (drag.x < 0) pageIndex + 1 else pageIndex - 1
        val destination = settings.desktopPages.getOrNull(destinationIndex) ?: return settings
        return moveDesktopItem(settings, source.id, destination.id, Int.MAX_VALUE)
    }
    val targetIndex = (sourceIndex + drag.y.roundToInt() * settings.homeGrid.columns +
        drag.x.roundToInt()).coerceIn(0, page.items.lastIndex)
    if (targetIndex == sourceIndex) return settings
    val target = page.items[targetIndex]
    if (source.kind == InfoOsDesktopItemKind.APP && target.kind == InfoOsDesktopItemKind.APP) {
        return createDesktopFolder(
            settings,
            target.targetId,
            source.targetId,
            "folder-${System.currentTimeMillis()}",
            "Folder",
            page.id,
            targetIndex,
        )
    }
    if (source.kind == InfoOsDesktopItemKind.APP && target.kind == InfoOsDesktopItemKind.FOLDER) {
        return addAppToFolder(settings, source.targetId, target.targetId)
    }
    return moveDesktopItem(settings, source.id, page.id, targetIndex)
}

@Composable
private fun DesktopWallpaper(uri: String?, scale: Float, offsetX: Float, offsetY: Float) {
    if (!uri.isNullOrBlank()) {
        AsyncImage(
            model = uri,
            contentDescription = null,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offsetX
                translationY = offsetY
            },
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(Color(0xFFCBEAF7), Color(0xFFF9FDFF), Color(0xFFBDE9FB))
                )
            )
        )
    }
    Canvas(Modifier.size(260.dp)) {
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.7f), Color.Transparent)))
    }
}

@Composable
private fun DesktopHomePage(
    settings: InfoOsSettings,
    pageIndex: Int,
    pageId: String,
    items: List<InfoOsDesktopItem>,
    onOpenSurface: (InfoSetSurface) -> Unit,
    onOpenFolder: (String) -> Unit,
    onDrop: (Int, InfoOsDesktopItem, Offset) -> Unit,
    onAddPage: () -> Unit,
    onRemovePage: () -> Unit,
    onAddWidget: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 16.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.app_name),
                color = DesktopInk,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (!settings.layoutLocked) {
                DesktopTextAction(stringResource(R.string.infoos_desktop_add_widget), onAddWidget)
                DesktopTextAction("＋", onAddPage)
                if (settings.desktopPages.size > 1) DesktopTextAction("－", onRemovePage)
            }
        }
        // The dock is drawn above the pager. Reserve its real footprint and the system gesture strip here.
        val footer = 34.dp + if (settings.dockVisible) (52f * settings.dockScale + 20f).dp else 0.dp
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp, bottom = footer)) {
            val rows = settings.homeGrid.homeRows(settings.dockVisible)
            val rowHeight = with(LocalDensity.current) { (maxHeight.roundToPx() / rows).toDp().coerceAtLeast(48.dp) }
            val columnStep = (maxWidth + 12.dp) / settings.homeGrid.columns
            LazyVerticalGrid(
                columns = GridCells.Fixed(settings.homeGrid.columns),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.Top,
            ) {
                itemsIndexed(
                    items = items,
                    key = { _, item -> item.id },
                    span = { _, item -> GridItemSpan(item.spanColumns.coerceIn(1, settings.homeGrid.columns)) },
                ) { index, item ->
                    var drag by remember(item.id) { mutableStateOf(Offset.Zero) }
                    val slotHeight = rowHeight * item.spanRows.coerceAtLeast(1)
                    val iconSize = (slotHeight - 23.dp).coerceIn(24.dp, if (settings.largeAppIcons) 78.dp else 70.dp)
                    val dragModifier = Modifier.height(slotHeight).zIndex(if (drag == Offset.Zero) 0f else 2f)
                        .graphicsLayer {
                            translationX = drag.x
                            translationY = drag.y
                            if (drag != Offset.Zero) {
                                scaleX = 1.08f
                                scaleY = 1.08f
                            }
                        }
                        .pointerInput(item.id, settings.layoutLocked, pageId, pageIndex, rowHeight, columnStep) {
                            if (!settings.layoutLocked) {
                                detectDragGesturesAfterLongPress(
                                    onDrag = { change, amount ->
                                        change.consume()
                                        drag += amount
                                    },
                                    onDragEnd = {
                                        onDrop(index, item, Offset(drag.x / columnStep.toPx(), drag.y / rowHeight.toPx()))
                                        drag = Offset.Zero
                                    },
                                    onDragCancel = { drag = Offset.Zero },
                                )
                            }
                        }
                    when (item.kind) {
                        InfoOsDesktopItemKind.APP -> {
                            val surface = InfoSetSurface.entries.find { it.id == item.targetId }
                            if (surface != null) {
                                DesktopSurfaceIcon(
                                    surface,
                                    stringResource(surface.labelRes),
                                    settings.largeAppIcons,
                                    { onOpenSurface(surface) },
                                    dragModifier,
                                    iconSize = iconSize,
                                )
                            }
                        }
                        InfoOsDesktopItemKind.FOLDER -> {
                            val folder = settings.desktopFolders.find { it.id == item.targetId }
                            if (folder != null) {
                                DesktopFolderIcon(
                                    folder,
                                    settings.largeAppIcons,
                                    { onOpenFolder(folder.id) },
                                    dragModifier,
                                    iconSize = iconSize,
                                )
                            }
                        }
                        InfoOsDesktopItemKind.WIDGET -> DesktopWidget(
                            item.targetId,
                            when (item.targetId) {
                                InfoSetWidget.Memory.id -> { { onOpenSurface(InfoSetSurface.Memory) } }
                                InfoSetWidget.Mailbox.id -> { { onOpenSurface(InfoSetSurface.Mailbox) } }
                                else -> { { onOpenSurface(InfoSetSurface.Settings) } }
                            },
                            dragModifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MinusOnePage(
    settings: InfoOsSettings,
    onAddWidget: () -> Unit,
    onRemove: (String) -> Unit,
    onOpenMemory: () -> Unit,
    onOpenMailbox: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.infoos_desktop_minus_one),
                color = DesktopInk,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (!settings.layoutLocked) {
                DesktopTextAction(stringResource(R.string.infoos_desktop_add_widget), onAddWidget)
            }
        }
        if (settings.minusOneItems.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.infoos_desktop_minus_one_empty), color = DesktopInk)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(settings.minusOneItems, key = { it.id }) { item ->
                    Box {
                        DesktopWidget(
                            item.targetId,
                            when (item.targetId) {
                                InfoSetWidget.Memory.id -> onOpenMemory
                                InfoSetWidget.Mailbox.id -> onOpenMailbox
                                else -> onOpenSettings
                            },
                            Modifier.fillMaxWidth(),
                        )
                        if (!settings.layoutLocked) {
                            Text(
                                "×",
                                Modifier.align(Alignment.TopEnd).clip(CircleShape)
                                    .clickable { onRemove(item.id) }.padding(8.dp),
                                color = DesktopInk,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppDrawer(
    settings: InfoOsSettings,
    onDismiss: () -> Unit,
    onOpen: (InfoSetSurface) -> Unit,
    onAddToHome: (InfoSetSurface) -> Unit,
    onOpenWidgets: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val labels = mapOf(
        InfoSetSurface.Chat to stringResource(InfoSetSurface.Chat.labelRes),
        InfoSetSurface.Memory to stringResource(InfoSetSurface.Memory.labelRes),
        InfoSetSurface.Mailbox to stringResource(InfoSetSurface.Mailbox.labelRes),
        InfoSetSurface.Diary to stringResource(InfoSetSurface.Diary.labelRes),
        InfoSetSurface.Agenda to stringResource(InfoSetSurface.Agenda.labelRes),
        InfoSetSurface.Reading to stringResource(InfoSetSurface.Reading.labelRes),
        InfoSetSurface.Habitat to stringResource(InfoSetSurface.Habitat.labelRes),
        InfoSetSurface.Settings to stringResource(InfoSetSurface.Settings.labelRes),
    )
    val filtered = InfoSetSurface.entries.filter { surface ->
        query.isBlank() || labels.getValue(surface).contains(query, true) || surface.id.contains(query, true)
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)).clickable(onClick = onDismiss)) {
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.88f)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
            color = Color.White.copy(alpha = 0.94f),
            tonalElevation = 12.dp,
        ) {
            Column(Modifier.navigationBarsPadding().padding(22.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.infoos_desktop_all_apps),
                        color = DesktopInk,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    DesktopTextAction(stringResource(R.string.infoos_desktop_widgets), onOpenWidgets)
                    DesktopTextAction("×", onDismiss)
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.infoos_desktop_search_apps)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                )
                LazyVerticalGrid(
                    columns = GridCells.Fixed(settings.homeGrid.columns),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(filtered, key = { it.id }) { surface ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            DesktopSurfaceIcon(
                                surface,
                                labels.getValue(surface),
                                settings.largeAppIcons,
                                { onOpen(surface) },
                            )
                            Text(
                                stringResource(R.string.infoos_desktop_add_to_home),
                                color = DesktopInk,
                                fontSize = 11.sp,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp))
                                    .clickable { onAddToHome(surface) }.padding(6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetPicker(onDismiss: () -> Unit, onAdd: (InfoSetWidget) -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)).clickable(onClick = onDismiss)) {
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 520.dp)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
            color = Color.White.copy(alpha = 0.96f),
        ) {
            Column(
                Modifier.navigationBarsPadding().padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.infoos_desktop_widgets),
                        color = DesktopInk,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    DesktopTextAction("×", onDismiss)
                }
                InfoSetWidget.entries.forEach { widget ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onAdd(widget) },
                        shape = RoundedCornerShape(22.dp),
                        color = DesktopGlass,
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(stringResource(widget.titleRes), color = DesktopInk, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.infoos_desktop_add_widget), color = DesktopInk.copy(alpha = 0.7f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopFolderOverlay(
    folder: InfoOsDesktopFolder,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onOpenSurface: (InfoSetSurface) -> Unit,
    onMoveOut: (String) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember(folder.id, folder.name) { mutableStateOf(folder.name) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.16f)).clickable(onClick = onDismiss)) {
        Surface(
            modifier = Modifier.align(Alignment.Center).fillMaxWidth().padding(24.dp)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(32.dp),
            color = Color.White.copy(alpha = 0.94f),
            tonalElevation = 12.dp,
        ) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            onRename(it)
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    DesktopTextAction("×", onDismiss)
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(folder.expandedGrid.columns),
                    modifier = Modifier.height((folder.expandedGrid.rows * 116).dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(folder.appIds, key = { it }) { appId ->
                        val surface = InfoSetSurface.entries.find { it.id == appId }
                        if (surface != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                DesktopSurfaceIcon(
                                    surface,
                                    stringResource(surface.labelRes),
                                    false,
                                    { onOpenSurface(surface) },
                                )
                                Text(
                                    stringResource(R.string.infoos_desktop_move_out),
                                    color = DesktopInk,
                                    fontSize = 11.sp,
                                    modifier = Modifier.clickable { onMoveOut(appId) }.padding(5.dp),
                                )
                            }
                        }
                    }
                }
                DesktopTextAction(stringResource(R.string.delete), onDelete)
            }
        }
    }
}

@Composable
private fun DesktopWidget(widgetId: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val widget = InfoSetWidget.entries.find { it.id == widgetId }
    Surface(
        modifier = modifier.height(94.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        color = DesktopGlass,
        tonalElevation = 2.dp,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.Center) {
            Text(
                widget?.let { stringResource(it.titleRes) }
                    ?: stringResource(R.string.infoos_desktop_quick_widget),
                color = DesktopInk,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(stringResource(R.string.infoos_desktop_home), color = DesktopInk.copy(alpha = 0.68f), fontSize = 12.sp)
        }
    }
}

@Composable
private fun DesktopDock(
    settings: InfoOsSettings,
    onOpenDrawer: () -> Unit,
    onOpenSurface: (InfoSetSurface) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = Color.White.copy(
            alpha = (1f - settings.dockTransparencyPercent / 100f).coerceIn(0.12f, 0.92f)
        ),
        tonalElevation = if (settings.dockEffectStrengthPercent > 50) 8.dp else 2.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (settings.dockShowsAppDrawer) DesktopTextAction("•••", onOpenDrawer)
            if (settings.dockShowsSuggestions) {
                InfoSetSurface.entries.forEach { surface ->
                    AppGlyph(
                        surface,
                        Modifier.size((52 * settings.dockScale).dp).clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = 0.58f)).clickable { onOpenSurface(surface) }
                            .padding(8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PageIndicator(count: Int, selected: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { index ->
            Box(
                Modifier.size(if (index == selected) 8.dp else 6.dp).clip(CircleShape)
                    .background(DesktopInk.copy(alpha = if (index == selected) 0.9f else 0.35f))
            )
        }
    }
}

@Composable
private fun DesktopTextAction(text: String, onClick: () -> Unit) {
    Text(
        text,
        color = DesktopInk,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

@Composable
private fun DesktopFolderIcon(
    folder: InfoOsDesktopFolder,
    large: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp? = null,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(
            modifier = Modifier.size(iconSize ?: if (large || folder.coverSize.columns == 2) 78.dp else 70.dp)
                .clip(RoundedCornerShape(20.dp)).background(DesktopGlass)
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                folder.appIds.take(4).joinToString(" ") {
                    when (it) {
                        "chat" -> "●"
                        "memory" -> "◉"
                        "habitat" -> "⌂"
                        "mailbox" -> "✉"
                        else -> "⚙"
                    }
                }.ifBlank { "□" },
                color = DesktopInk,
                fontSize = 18.sp,
            )
        }
        Text(folder.name, Modifier.padding(top = 2.dp), color = DesktopInk, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun DesktopSurfaceIcon(
    surface: InfoSetSurface,
    label: String,
    large: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp? = null,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(
            modifier = Modifier.size(iconSize ?: if (large) 78.dp else 70.dp).clip(RoundedCornerShape(20.dp))
                .background(DesktopGlass).testTag("infoset-desktop-${surface.name.lowercase()}")
                .semantics { contentDescription = label }.clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            AppGlyph(surface, Modifier.fillMaxSize().padding(10.dp))
        }
        Text(
            label,
            Modifier.padding(top = 2.dp),
            color = DesktopInk,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun AppGlyph(surface: InfoSetSurface, modifier: Modifier = Modifier) {
    when (surface) {
        InfoSetSurface.Chat -> Image(
            painterResource(R.drawable.infoset_launcher_foreground),
            null,
            modifier,
        )
        InfoSetSurface.Habitat -> Text("⌂", modifier = modifier, color = DesktopInk, fontSize = 22.sp)
        InfoSetSurface.Memory -> Icon(HugeIcons.Brain02, null, modifier, tint = DesktopInk)
        InfoSetSurface.Mailbox -> MailboxGlyph(modifier, DesktopInk)
        InfoSetSurface.Diary -> Text("✎", modifier=modifier, color=DesktopInk, fontSize=24.sp)
        InfoSetSurface.Agenda -> Text("◷", modifier=modifier, color=DesktopInk, fontSize=24.sp)
        InfoSetSurface.Reading -> Text("▤", modifier = modifier, color = DesktopInk, fontSize = 22.sp)
        InfoSetSurface.Settings -> Icon(HugeIcons.Settings03, null, modifier, tint = DesktopInk)
    }
}

@Composable
private fun MailboxGlyph(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.065f
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.08f, size.height * 0.2f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.84f, size.height * 0.62f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width * 0.08f),
            style = Stroke(stroke),
        )
        drawLine(
            color,
            Offset(size.width * 0.12f, size.height * 0.27f),
            Offset(size.width * 0.5f, size.height * 0.58f),
            stroke,
            StrokeCap.Round,
        )
        drawLine(
            color,
            Offset(size.width * 0.88f, size.height * 0.27f),
            Offset(size.width * 0.5f, size.height * 0.58f),
            stroke,
            StrokeCap.Round,
        )
    }
}
