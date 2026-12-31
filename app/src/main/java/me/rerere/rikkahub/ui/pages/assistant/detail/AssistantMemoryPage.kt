package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.rikkahub.ui.pages.chat.WindowFloatingActions
import android.os.Build
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.rikkahub.ui.pages.software.dockPowerLimited
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.hugeicons.stroke.Delete02
import me.rerere.hugeicons.stroke.Add01
import me.rerere.rikkahub.ui.components.ui.IntegerValue
import me.rerere.rikkahub.ui.components.ui.SettingInfo
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.key
import android.text.format.DateUtils
import me.rerere.rikkahub.data.ai.MemoryWorkLane
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.util.fastForEach
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.*
import me.rerere.rikkahub.ui.components.ui.SetGlassAction
import me.rerere.rikkahub.data.ai.MEMORY_DECISION_PATH
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.InformationCircle
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.MemoryConsolidationStatus
import me.rerere.rikkahub.data.datastore.AUTO_COMPRESS_THRESHOLD_RANGE
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.editRecallPolicy
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.RecallPolicy
import me.rerere.rikkahub.data.model.budgetText
import me.rerere.rikkahub.data.model.groupByDirectory
import me.rerere.rikkahub.data.model.memoryTitleOf
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.ui.components.ai.ExtensionEmptyState
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.PagerTab
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.chat.TokenBudgetDialog
import me.rerere.rikkahub.ui.pages.memory.resultText
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareDockInset
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.memoryPrimaryGalaxyByAtom
import me.rerere.rikkahub.ui.pages.software.universe.GovernanceEntry
import me.rerere.rikkahub.ui.pages.software.universe.MemoryUniverseEntry
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader
import me.rerere.rikkahub.ui.pages.software.visual.SearchTopBar
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.pages.software.visual.SurfaceSettingsButton
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

private enum class MemoryTab(
    override val icon: ImageVector,
    @param:StringRes private val labelRes: Int,
) : PagerTab {
    FILES(HugeIcons.Brain02, R.string.assistant_page_manage_memory_title),
    SETTINGS(HugeIcons.Settings03, R.string.settings);

    override val label: String
        @Composable get() = stringResource(labelRes)
}

@Composable
fun AssistantMemoryPage(
    id: String,
    libraryKey: String? = null,
    management: Boolean = false,
    isAxisRoot: Boolean = false,
    initialSection: String? = null,
) {
    val vm: AssistantDetailVM = koinViewModel(
        key = libraryKey?.let { "set-memory/$id/$it" },
        parameters = {
            parametersOf(id)
        }
    )
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var showInfo by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var galaxySettingsDestination by remember(vm.memoryId) { mutableStateOf<GalaxySettingsDestination?>(null) }
    val managing = management && galaxySettingsDestination == null && initialSection !in listOf("atoms", "windows", "grants")
    // Every workbench folder is a real navigation entry, so NavDisplay owns the
    // same forward/pop/predictive transition and saved state as other software pages.
    val selectedSection = initialSection?.substringBefore('/')?.let { when {
        it == "recall" && initialSection?.contains("/") == true -> "recall-settings"
        it == "sync" -> "models"
        it == "clock" -> "base"
        else -> it
    } }
    // V2 owns its snapshot; do not subscribe to a second copy of every atom and galaxy in its parent.
    val needsAtoms = managing && selectedSection in listOf("organize", "decisions", "galaxy-settings", "dream")
    val visibleMemoryAtoms = if (needsAtoms || !management && !settings.memoryUniverseV2)
        vm.memoryAtoms.collectAsStateWithLifecycle().value else emptyList()
    val consolidation by vm.memoryConsolidation.collectAsStateWithLifecycle()
    val step by vm.step.collectAsStateWithLifecycle()
    val stepBusy = step?.let { it.library == vm.memoryId && it.running } == true
    step?.takeIf { it.library == vm.memoryId && !it.running }?.let { result ->
        val retry = result.confirmLedgerRetry
        if (retry == null) MemoryNotice(result.message) { vm.consumeStep(result) }
        else SoftwareAlertDialog(
            onDismissRequest = { vm.consumeStep(result) },
            title = { Text("账本请求待核对") },
            text = { Text("上一笔请求可能已被模型供应商接受。请先核对用量；确认重发这一页可能再次计费，已完成的其他页不会重做。") },
            dismissButton = { TextButton({ vm.consumeStep(result) }) { Text("暂不重发") } },
            confirmButton = { TextButton(retry) { Text("已核对，确认重发") } },
        )
    }
    val navController = LocalNavController.current
    val context = LocalContext.current
    val conversationRepository = koinInject<ConversationRepository>()
    val memoryGalaxyRepository = koinInject<MemoryGalaxyRepository>()
    val memoryGalaxyService = koinInject<MemoryGalaxyService>()
    val eventRunner = koinInject<EventRunner>()
    val database = koinInject<AppDatabase>()
    val memoryGalaxies = if (needsAtoms || managing && selectedSection in listOf("galaxies", "galaxy-settings")) remember(memoryGalaxyRepository, vm.memoryId) {
        memoryGalaxyRepository.observeAll(vm.memoryId)
    }.collectAsStateWithLifecycle(initialValue = emptyList()).value else emptyList()
    if (managing) LaunchedEffect(database, vm.memoryId) {
        vm.reconcileLegacyFiles(database, vm.memoryId)
    }
    if (managing) LaunchedEffect(memoryGalaxyService, vm.memoryId) {
        memoryGalaxyService.ensureUniverseBootstrap(vm.memoryId)
    }
    val scope = rememberCoroutineScope()
    val sourceWindow = initialSection?.takeIf { it.startsWith("organize/tags/") }?.substringAfterLast('/')
    val galaxyFilter = initialSection?.takeIf { it.startsWith("organize/galaxy/") }?.removePrefix("organize/galaxy/")
    val fromGalaxy = galaxyFilter
    val returnToMap: () -> Unit = { navController.popBackStack() }

    // Use the same paged, read-only destination as archive search. Keep the selected branch intact.
    fun openSource(conversationId: String, messageId: String?) {
        scope.launch {
            try {
                val id = Uuid.parse(conversationId.trim())
                if (!conversationRepository.belongsToAssistant(id, assistant.id)) {
                    Toast.makeText(context, "来源不在当前 Agent 的可读范围", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val window = conversationRepository.readerTitle(id.toString())
                if (window == null) {
                    Toast.makeText(context, "找不到来源窗口", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val target = messageId?.trim()?.takeIf { it.isNotEmpty() }
                val node = target?.let { conversationRepository.sourceNode(id.toString(), it) }
                val message = node?.let { row ->
                    row.messages.getOrNull(row.selectIndex)?.takeIf {
                        it.id.toString() == target || row.id.toString() == target
                    }
                }
                if (target != null &&
                    (message == null || message.isPermanentlyDeleted || message.isHiddenFromTimeline ||
                        message.isContextCheckpoint || message.role !in setOf(MessageRole.USER, MessageRole.ASSISTANT))) {
                    Toast.makeText(context, "来源消息已不可用", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                navController.navigate(Screen.HistoryReader(
                    conversationId = id.toString(),
                    title = window.ifBlank { "来源聊天" },
                    nodeId = node?.id?.toString(),
                    messageId = message?.id?.toString(),
                ))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Toast.makeText(context, "无法打开来源聊天", Toast.LENGTH_SHORT).show()
            }
        }
    }
    var pendingProposalCount by remember(vm.memoryId) { mutableIntStateOf(0) }
    var syncConflictCount by remember(vm.memoryId) { mutableIntStateOf(0) }

    if (managing && selectedSection in listOf("galaxies", "galaxy-settings")) LaunchedEffect(database, vm.memoryId) {
        database.invalidationTracker.createFlow("memory_galaxy_proposal").collectLatest {
            syncConflictCount = database.memoryUniverseDao().proposalCount(vm.memoryId, true)
            pendingProposalCount = database.memoryUniverseDao().proposalCount(vm.memoryId, false)
        }
    }

    if (management && initialSection in listOf("atoms", "windows", "grants", "dream-settings")) {
        AtomQueueSettings(
            assistant, when (initialSection) { "grants" -> "grants"; "dream-settings" -> "dream"; else -> "windows" }, { navController.popBackStack() }, settings,
        ) { vm.update(it) }
        return
    }
    if (management && initialSection?.startsWith("galaxies/") == true) {
        val tab = initialSection.substringAfter('/').substringBefore('/')
        val galaxyId = initialSection.substringAfter('/').substringAfter('/')
        val row = memoryGalaxies.firstOrNull { it.id == galaxyId }
        val leave: (String) -> Unit = { message ->
            if (message.isNotBlank()) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            navController.popBackStack()
        }
        if (row == null) {
            GalaxyPageFrame("星系整理", { leave("") }) {
                Text("正在读取星系。若已移除，请返回重选。")
            }
        } else key(assistant.id, vm.memoryId, galaxyId) {
            GalaxyReviewPage(row, memoryGalaxies, assistant, tab, consolidation.running || stepBusy,
                { vm.updateLedger(galaxyId) },
                { navController.navigate(Screen.AssistantMemory(id, true, "organize/galaxy/$galaxyId")) },
                leave, openBudget = { navController.navigate(Screen.AssistantMemory(id, true, "base")) })
        }
        return
    }
    if (management && initialSection?.startsWith("organize/atom/") == true) {
        val atomId = initialSection.substringAfterLast('/')
        MemoryUniverseEntry(
            useV2 = true, memoryId = vm.memoryId, atoms = visibleMemoryAtoms, sourceActor = assistant.id,
            modifier = Modifier.fillMaxSize(), initialArchive = true, reviewEntry = true,
            initialAtomId = atomId, onCloseInitialAtom = { navController.popBackStack() },
            onOpenMarkdownSource = { sourceMemoryId, path -> navController.navigate(Screen.MemoryFile(sourceMemoryId, path)) },
            onOpenChatSource = ::openSource, onUpdateAtom = vm::updateMemoryAtom, onDeleteAtom = vm::deleteMemoryAtom,
            overviewChrome = { RoundBack(onBack = { navController.popBackStack() }, label = "返回原子档案",
                modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 4.dp)) },
        )
        return
    }
    if (management && galaxySettingsDestination != null) {
        val destination = requireNotNull(galaxySettingsDestination)
        androidx.activity.compose.BackHandler { galaxySettingsDestination = null }
        Box(Modifier.fillMaxSize()) {
            MemoryUniverseEntry(
                useV2 = true,
                sourceActor = assistant.id,
                memoryId = vm.memoryId,
                atoms = visibleMemoryAtoms,
                modifier = Modifier.fillMaxSize(),
                initialArchive = true,
                reviewEntry = true,
                initialGovernanceEntry =
                when (destination) {
                    GalaxySettingsDestination.HISTORY -> GovernanceEntry()
                    GalaxySettingsDestination.PROPOSALS -> GovernanceEntry(openProposals = true)
                    GalaxySettingsDestination.SYNC -> GovernanceEntry(openSyncConflicts = true)
                    GalaxySettingsDestination.REVIEW -> null
                },
                onOpenMarkdownSource = { sourceMemoryId, path ->
                    navController.navigate(Screen.MemoryFile(sourceMemoryId, path))
                },
                onOpenChatSource = ::openSource,
                onUpdateAtom = vm::updateMemoryAtom,
                onDeleteAtom = vm::deleteMemoryAtom,
                overviewChrome = {
                    RoundBack(
                        onBack = { galaxySettingsDestination = null },
                        label = "返回设置",
                        modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 4.dp),
                    )
                },
            )
        }
        return
    }

    if (showInfo) {
        SoftwareAlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("关于忆脉") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedSection == "decisions") {
                        Text("主动整理与撤回", style = MaterialTheme.typography.titleSmall)
                        Text("允许单独删除时，仅移除错误或无效记忆，保留聊天原文。合并保留一颗星及双方来源；整理记录可撤回。")
                    }
                    Text("原文与星系", style = MaterialTheme.typography.titleSmall)
                    Text("从窗口分批提取原子，保留摘要与原话。点星系查看整理进度、原子和账本，长按管理星系。星系账本汇入记忆决策，决定每轮注入的内容。主时间线空闲时可自动做梦。")
                    Text("召回记录", style = MaterialTheme.typography.titleSmall)
                    Text("叙说消息旁的召回图标可打开该轮实际选中的记忆与来源。召回按当轮上下文预算使用记忆。")
                    Text(stringResource(R.string.memory_universe_context_desc))
                    Text(stringResource(R.string.memory_universe_unknown_time_desc))
                    Text("Aire 可以在叙说中维护记忆和星系，并在授权范围内调整同步设置。")
                }
            },
            confirmButton = { TextButton(onClick = { showInfo = false }) { Text("关闭") } },
        )
    }

    val header = remember(vm.memoryId, selectedSection) { ArchiveActions() }
    val archiveSelection = management && selectedSection == "organize" && header.selectedCount > 0
    // The same live backdrop and reduced-motion/power fallback used by All Windows.
    val archiveGlass = if (archiveSelection && Build.VERSION.SDK_INT >= 33 &&
        !systemReducedMotion() && !dockPowerLimited()) rememberHazeState() else null
    val atomSearch = management && selectedSection == "organize" && header.searchOpen && header.selectedCount == 0
    androidx.activity.compose.BackHandler(enabled = atomSearch) { header.closeSearch() }
    Scaffold(
        topBar = {
            if (management) SearchHeader(active = atomSearch, iconFromEnd = 120.dp) { expanded ->
                if (expanded) SearchTopBar {
                    SearchCapsule(header.searchQuery, { header.searchQuery = it },
                        if (sourceWindow == null) "搜索原子" else "搜索全部原子 · 当前窗口优先",
                        header::closeSearch, active = atomSearch, field = Modifier.testTag("memory.tags.search"),
                        clearLabel = "清除搜索", closeLabel = "收起搜索")
                } else androidx.compose.material3.TopAppBar(
                    title = {
                        Text(if (selectedSection == "organize" && header.selectedCount > 0) "已选 ${header.selectedCount}"
                            else if (selectedSection == "galaxies") "星系 · " + memoryGalaxies.count { it.status == "ACTIVE" }
                            else memoryTitle(selectedSection))
                    },
                    actions = {
                        if (selectedSection == "organize" && header.selectedCount > 0) {
                            TextButton(onClick = { header.onToggleAll?.invoke() }) {
                                Text(if (header.allSelected) "取消全选" else "全选")
                            }
                        } else if (selectedSection == "galaxies" || selectedSection == "organize") {
                            if (selectedSection == "organize") androidx.compose.material3.IconButton(
                                onClick = { header.searchOpen = !header.searchOpen }) {
                                androidx.compose.material3.Icon(HugeIcons.Search01, "搜索原子")
                            }
                            val enabled = header.actions != null
                            androidx.compose.material3.IconButton(onClick = { header.actions?.first?.invoke() }, enabled = enabled) {
                                androidx.compose.material3.Icon(HugeIcons.Delete02, "最近删除")
                            }
                            androidx.compose.material3.IconButton(onClick = { header.actions?.second?.invoke() }, enabled = enabled) {
                                androidx.compose.material3.Icon(HugeIcons.Add01, if (selectedSection == "organize") "手动记忆" else "新建星系")
                            }
                        }
                    },
                    navigationIcon = {
                        if (selectedSection == "organize" && header.selectedCount > 0) {
                            androidx.compose.material3.IconButton(onClick = { header.onCancelSelection?.invoke() }) {
                                androidx.compose.material3.Icon(HugeIcons.Cancel01, "取消多选")
                            }
                        } else SoftwareVisualHost {
                            RoundBack(
                                returnToMap,
                                stringResource(R.string.back),
                                Modifier.testTag("memory.management.back")
                            )
                        }
                    },
                    colors = CustomColors.topBarColors,
                )
            }
        },
        bottomBar = {
            if (archiveSelection) {
                val controls = header.selectionActions
                if (controls != null) WindowFloatingActions(backdrop = archiveGlass, actions = controls)
            }
        },
        // The V2 surface paints the current sky / paper all the way through the system bars.
        contentWindowInsets = when {
            !management && settings.memoryUniverseV2 -> WindowInsets(0, 0, 0, 0)
            isAxisRoot -> WindowInsets.statusBars.union(
                WindowInsets.navigationBars.add(WindowInsets(bottom = LocalSoftwareDockInset.current))
            )
            else -> ScaffoldDefaults.contentWindowInsets
        },
        containerColor = if (management) CustomColors.topBarColors.containerColor else NightPalette.base,
    ) { innerPadding ->
        val direction = LocalLayoutDirection.current
        // A floating capsule is an overlay, not a reserved opaque footer.
        // Like WindowBrowser, consume bottom space at the end of the scrolling
        // content so even its last row is reachable above the capsule.
        val bodyPadding = if (archiveSelection) PaddingValues(
            top = innerPadding.calculateTopPadding(),
            start = innerPadding.calculateStartPadding(direction),
            end = innerPadding.calculateEndPadding(direction),
        ) else innerPadding
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bodyPadding)
                .then(if (archiveGlass != null) Modifier.hazeSource(archiveGlass).testTag("memory.atom.glassSource") else Modifier)
        ) {
            if (!management) {
                Box(Modifier.fillMaxSize().testTag("memory.galaxy.overview")) {
                    MemoryUniverseEntry(
                        useV2 = settings.memoryUniverseV2,
                        axisRoot = isAxisRoot,
                        playerActor = assistant.id,
                        sourceActor = assistant.id,
                        onReviewGalaxy = { galaxy ->
                            navController.navigate(Screen.AssistantMemory(id, true, "galaxies/review/$galaxy")) {
                                launchSingleTop = true
                            }
                        },
                        memoryId = vm.memoryId,
                        atoms = visibleMemoryAtoms,
                        modifier = Modifier.fillMaxSize(),
                        onOpenMarkdownSource = { sourceMemoryId, path ->
                            Log.i(
                                "MemorySource",
                                "navigate memoryId=$sourceMemoryId path=$path vmMemoryId=${vm.memoryId}"
                            )
                            navController.navigate(Screen.MemoryFile(sourceMemoryId, path))
                        },
                        onOpenChatSource = ::openSource,
                        onUpdateAtom = vm::updateMemoryAtom,
                        onDeleteAtom = vm::deleteMemoryAtom,
                        overviewChrome = {
                            Row(
                                Modifier.fillMaxWidth().align(
                                    Alignment.TopCenter
                                ).padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = if (isAxisRoot) Arrangement.End else Arrangement.SpaceBetween,
                            ) {
                                if (!isAxisRoot) RoundBack(navController::popBackStack, stringResource(R.string.back))
                                SurfaceSettingsButton(
                                    label = stringResource(R.string.settings),
                                    onClick = {
                                        navController.navigate(Screen.AssistantMemory(id, management = true)) {
                                            launchSingleTop =
                                                true
                                        }
                                    },
                                    modifier = Modifier.testTag("memory.galaxy.settings"),
                                )
                            }
                        },
                    )
                }
            } else {
                MemorySettingsTab(
                    assistant = assistant,
                    settings = settings,
                    onRecallEdit = { edit -> vm.updateSettings { it.editRecallPolicy(assistant.id, edit) } },
                    onUpdateAssistant = { vm.update(it) },
                    onUpdateSettings = { vm.updateSettings { _ -> it } },
                    focus = initialSection?.substringAfter('/', ""),
                    scrollBottom = if (archiveSelection) innerPadding.calculateBottomPadding() else 0.dp,
                    group = selectedSection, select = { next ->
                        if (next == null) returnToMap()
                        else navController.navigate(Screen.AssistantMemory(id, true, next)) { launchSingleTop = true }
                    },
                    management = { group ->
                        if (stepBusy && group == "decisions") {
                            MemoryWorkStatusLabel(
                                step?.message.orEmpty(), assistant.id.toString(), vm.memoryId,
                                me.rerere.rikkahub.data.runtime.manualLedgerTaskKeys(assistant.id.toString(),
                                    memoryGalaxies.filter { it.status == "ACTIVE" }.map { it.id }),
                                active = true, style = MaterialTheme.typography.labelMedium,
                            )
                            androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if (group == "organize") AtomWorkspace(
                            header, vm.memoryId, visibleMemoryAtoms, memoryGalaxies.filter { it.status == "ACTIVE" },
                            sourceWindow, fromGalaxy, assistant.enableMemory, consolidation.running || stepBusy,
                            ownerId = assistant.id.toString(), consolidation = consolidation,
                            classify = vm::organizeSelected, openAtom = { atom -> navController.navigate(Screen.AssistantMemory(id, true, "organize/atom/$atom")) }, onDecide = { navController.navigate(Screen.AssistantMemory(id, true, "decisions")) { launchSingleTop = true } })
                        if (group == "galaxies") GalaxyWorkspace(header, vm.memoryId, memoryGalaxies,
                            assistant, running = consolidation.running || stepBusy) { galaxy, tab ->
                            navController.navigate(Screen.AssistantMemory(id, true, "galaxies/$tab/$galaxy"))
                        }
                        if (group == "decisions") {
                            val ready = assistant.enableMemory && assistant.atomizationModelEnabled && !stepBusy && !consolidation.running
                            if (assistant.enableMemory && !assistant.atomizationModelEnabled) {
                                TextButton({ navController.navigate(Screen.AssistantMemory(id, true, "windows")) }) { Text("前往启用模型处理") }
                            }
                            val library = vm.memoryId
                            val paths by key(library) {
                                remember(database, library) {
                                    database.invalidationTracker.createFlow("memory_file").map {
                                        database.memoryDao().syncFilePaths(library).toHashSet()
                                    }
                                }.collectAsStateWithLifecycle(initialValue = hashSetOf<String>())
                            }
                            val decision = observedVerifiedMemoryFile(library, MEMORY_DECISION_PATH)
                            val totalLedger = observedVerifiedMemoryFile(library, me.rerere.rikkahub.data.ai.MEMORY_TOTAL_PATH)
                            val active = memoryGalaxies.filter { it.status == "ACTIVE" }
                            val submitted = active.count { galaxyLedgerPath(it.id) in paths }
                            val cross = rememberCrossGalaxyDecisionAction(assistant.id, library, ready,
                                onDecision = { vm.decideMemory() }, onOpenAtom = { atom ->
                                    navController.navigate(Screen.AssistantMemory(id, true, "organize/atom/$atom"))
                                })
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SetGlassAction(HugeIcons.Refresh01, "更新账本（已有 $submitted 份）", Modifier.weight(1f).testTag("memory.ledger.all"),
                                    enabled = ready && !cross.busy && active.isNotEmpty()) { vm.updateLedger(null) }
                                SetGlassAction(HugeIcons.Brain02, "更新决策", Modifier.weight(1f).testTag("memory.decide"),
                                    enabled = ready && !cross.busy) { cross.click() }
                            }
                            if (cross.busy) {
                                Text("正在本机核对跨星系候选", style = MaterialTheme.typography.bodySmall)
                                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            if (cross.historyAvailable) TextButton(cross.openHistory, enabled = !cross.busy && !stepBusy && !consolidation.running) {
                                Text("跨系统合记录")
                            }
                            MemoryResult("总账本", totalLedger, "memory.decision.total")
                            MemoryResult("记忆注入", decision, "memory.decision.result")
                            if (!assistant.enableMemory) Text("在「基础设置」开启记忆后即可整理。")

                        }
                        if (group == "models") {
                            SoftwareVisualHost {
                                MemoryWorkbench(vm.memoryId, settings, assistant.id.toString()) { edit -> vm.updateSettings(edit) }
                            }
                            MemoryTaskPromptEditor(assistant, settings, vm)
                        }
                        if (group == "base") SoftwareVisualHost { MemoryCostPanel(settings, assistant.id) }
                        if (group == "decision-settings") SoftwareVisualHost { LedgerControl(vm.memoryId, assistant.id) }
                        if (group == "dream") {
                            val dream = consolidation.progress(MemoryWorkLane.DREAM)?.takeIf {
                                it.owner == null || it.owner == assistant.id.toString()
                            }
                            val other = consolidation.active?.takeUnless { it.lane == MemoryWorkLane.DREAM }
                            val title = dream?.label() ?: if (consolidation.pendingTurns > 0) {
                                if (other != null) "做梦待处理 · 记忆库正在${other.lane.label}"
                                else "等待空闲 · ${consolidation.pendingTurns} 轮"
                            } else "没有新的梦境任务"
                            MemoryWorkStatusLabel(title, assistant.id.toString(), vm.memoryId,
                                setOfNotNull(dream?.taskKey), active = dream != null)
                            if (dream != null) {
                                if (dream.total > 0) androidx.compose.material3.LinearProgressIndicator(
                                    progress = { dream.completed.toFloat() / dream.total }, modifier = Modifier.fillMaxWidth())
                                else androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        }
                        if (group == "recall") me.rerere.rikkahub.ui.pages.memory.RecallHistoryPanel(vm.memoryId)
                        if (group == "galaxy-settings") DreamReceipts(vm.memoryId, assistant, visibleMemoryAtoms, showHistory = false)
                    },
                )
            }
        }
    }
}

@Composable
private fun MemoryManagementItems(
    assistant: Assistant,
    memoryCount: Int,
    consolidation: MemoryConsolidationStatus?,
    onOpenArchive: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenRecall: () -> Unit,
    onOrganizeMemory: () -> Unit,
) {
    CardGroup(
        title = { Text(stringResource(R.string.memory_universe_for_assistant, assistant.name)) },
    ) {
        item(
            onClick = onOpenArchive,
            headlineContent = { Text(stringResource(R.string.memory_universe_archive)) },
            supportingContent = { Text(stringResource(R.string.memory_universe_archive_desc)) },
            trailingContent = { Text(stringResource(R.string.memory_universe_open)) },
        )
        item(
            onClick = onOpenFiles,
            headlineContent = { Text(stringResource(R.string.memory_universe_documents)) },
            supportingContent = { Text(stringResource(R.string.memory_universe_documents_desc)) },
            trailingContent = { Text(stringResource(R.string.memory_universe_entry_count, memoryCount)) },
        )
        item(
            onClick = onOpenRecall,
            headlineContent = { Text(stringResource(R.string.memory_recall_inspector)) },
            supportingContent = { Text(stringResource(R.string.memory_recall_inspector_selection_desc)) },
            trailingContent = { Text(stringResource(R.string.memory_universe_open)) },
        )
    }

    if (consolidation != null) {
        MemoryConsolidationSection(
            status = consolidation,
            onOrganize = onOrganizeMemory,
        )
    }
}

internal fun memoryParent(group: String?): String? = when (group) {
    "atom-hub", "galaxies", "decisions", "dream", "recall" -> "process"
    "organize" -> "atom-hub"
    "base", "models", "process-settings" -> "settings"
    "atom-settings", "galaxy-settings", "decision-settings", "recall-settings" -> "process-settings"
    else -> null
}

private fun memoryTitle(group: String?): String = when (group) {
    "process" -> "记忆处理"
    "settings" -> "设置"
    "atom-hub", "atoms", "windows", "atom-settings" -> "原子"
    "organize" -> "原子档案"
    "galaxies", "galaxy-settings" -> "星系"
    "decisions", "decision-settings" -> "决策"
    "dream", "dream-settings" -> "做梦"
    "recall", "recall-settings" -> "召回"
    "base", "clock" -> "基础设置"
    "models", "sync" -> "模型与提示词"
    "process-settings" -> "记忆处理设置"
    else -> "记忆工作台"
}

@Composable
private fun MemoryCapacityEditor(
    title: String, value: Int, default: Int, range: IntRange, note: String,
    save: (Int) -> Unit,
) {
    CardGroup {
        item(headlineContent = {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f, fill = false))
                SettingInfo(title) { Text(note); Text("范围 ${range.first}–${range.last}，留空恢复默认 $default") }
            }
        }, trailingContent = { IntegerValue(title, value, range, default, save) })
    }
}

@Composable
private fun MemoryAutoTriggerEditor(
    value: me.rerere.rikkahub.data.model.MemoryAutoTrigger,
    unit: String,
    save: (me.rerere.rikkahub.data.model.MemoryAutoTrigger) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var minimum by remember(value) { mutableStateOf(value.minimumChanges?.toString().orEmpty()) }
    var cooldown by remember(value) { mutableStateOf(value.cooldownMinutes?.toString().orEmpty()) }
    var maxWait by remember(value) { mutableStateOf(value.maxWaitMinutes?.toString().orEmpty()) }
    val labels = listOfNotNull(value.minimumChanges?.takeIf { it > 0 }?.let { "$it $unit" },
        value.cooldownMinutes?.takeIf { it > 0 }?.let { "间隔 $it 分" },
        value.maxWaitMinutes?.takeIf { it > 0 }?.let { "等待 $it 分" })
    CardGroup {
        item(onClick = { editing = true },
            headlineContent = { Text("自动启动条件") },
            trailingContent = { Text(labels.takeIf { it.isNotEmpty() }?.joinToString(" / ") ?: "有变化") })
    }
    if (editing) {
        fun valid(raw: String): Boolean = raw.isBlank() || raw.toIntOrNull()?.let { it in 0..100000 } == true
        fun parsed(raw: String): Int? = raw.toIntOrNull()?.takeIf { it > 0 }
        SoftwareAlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("自动启动 · 任一条件") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(minimum, { minimum = it }, singleLine = true,
                        label = { Text("启动量 ($unit)") }, isError = !valid(minimum),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    TextField(cooldown, { cooldown = it }, singleLine = true,
                        label = { Text("距上次处理分钟") }, isError = !valid(cooldown),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    TextField(maxWait, { maxWait = it }, singleLine = true,
                        label = { Text("积压最长等待分钟") }, isError = !valid(maxWait),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Text("空或 0 = 不采用该条件；全空 = 有变化即处理。仅在已启用的自动做梦时段执行，原文及进度不丢失。")
                }
            },
            confirmButton = { TextButton(enabled = valid(minimum) && valid(cooldown) && valid(maxWait), onClick = {
                save(me.rerere.rikkahub.data.model.MemoryAutoTrigger(parsed(minimum), parsed(cooldown), parsed(maxWait)))
                editing = false
            }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun MemorySettingsTab(
    assistant: Assistant,
    settings: Settings,
    onRecallEdit: ((RecallPolicy) -> RecallPolicy) -> Unit,
    onUpdateAssistant: (Assistant) -> Unit,
    onUpdateSettings: (Settings) -> Unit,
    focus: String?, group: String?, select: (String?) -> Unit,
    scrollBottom: Dp = 0.dp,
    management: @Composable (String) -> Unit,
) {
    var showTimeReminderIntervalDialog by remember(assistant.id) { mutableStateOf(false) }
    var timeReminderIntervalInput by remember(assistant.id) { mutableStateOf("") }

    if (showTimeReminderIntervalDialog) {
        val interval = timeReminderIntervalInput.toIntOrNull()?.takeIf { it > 0 }
        SoftwareAlertDialog(
            onDismissRequest = { showTimeReminderIntervalDialog = false },
            title = { Text(stringResource(R.string.assistant_page_time_reminder_interval)) },
            text = {
                TextField(
                    value = timeReminderIntervalInput,
                    onValueChange = { timeReminderIntervalInput = it },
                    label = { Text(stringResource(R.string.assistant_page_time_reminder_interval_label)) },
                    supportingText = { Text(stringResource(R.string.assistant_page_time_reminder_interval_hint)) },
                    isError = interval == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = interval != null,
                    onClick = {
                        interval?.let {
                            onUpdateAssistant(assistant.copy(timeReminderIntervalMinutes = it))
                        }
                        showTimeReminderIntervalDialog = false
                    },
                ) {
                    Text(stringResource(R.string.assistant_page_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimeReminderIntervalDialog = false }) {
                    Text(stringResource(R.string.assistant_page_cancel))
                }
            },
        )
    }

    val indexScroll = rememberScrollState()
    val sectionScroll = key(group) { rememberScrollState() }
    val target = remember(group, focus) { BringIntoViewRequester() }
    val accent = MaterialTheme.colorScheme.primary
    val active = focus?.takeIf { group == "recall-settings" && it.isNotEmpty() && it != "inspector" }
    var highlight by remember(group, active) { mutableStateOf(active) }
    fun anchor(id: String): Modifier {
        val row = Modifier.testTag("memory.recall.$id")
        if (id != active) return row
        val focused = row.bringIntoViewRequester(target)
        return if (highlight != null) focused.border(1.dp, accent, RoundedCornerShape(14.dp)) else focused
    }
    LaunchedEffect(target, active) {
        if (active == null) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        try {
            target.bringIntoView()
            kotlinx.coroutines.delay(1800L)
        } finally {
            highlight = null
        }
    }
    // The NavDisplay entry owns system/predictive back; do not consume it here.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(if (group == "organize") Modifier.testTag("memory.atom.viewport") else Modifier)
            .verticalScroll(if (group == null) indexScroll else sectionScroll)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .padding(bottom = scrollBottom),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val folders = when (group) {
            null -> listOf("process" to HugeIcons.Brain02, "settings" to HugeIcons.Settings03)
            "process" -> listOf("atom-hub" to HugeIcons.ScanText, "galaxies" to HugeIcons.View,
                "decisions" to HugeIcons.Brain02, "dream" to HugeIcons.Clock01, "recall" to HugeIcons.Search01)
            "settings" -> listOf("base" to HugeIcons.Settings03, "models" to HugeIcons.Brain02,
                "process-settings" to HugeIcons.ScanText)
            "process-settings" -> listOf("atom-settings" to HugeIcons.ScanText, "galaxy-settings" to HugeIcons.View,
                "decision-settings" to HugeIcons.Brain02, "dream-settings" to HugeIcons.Clock01, "recall-settings" to HugeIcons.Search01)
            "atom-hub" -> listOf("windows" to HugeIcons.ScanText, "organize" to HugeIcons.File02)
            else -> emptyList()
        }
        if (folders.isNotEmpty()) CardGroup {
            folders.forEach { (id, icon) ->
                item(
                    modifier = Modifier.testTag("memory.settings.$id"),
                    onClick = { select(id) },
                    leadingContent = { me.rerere.rikkahub.ui.components.ui.CardGroupIcon(icon) },
                    headlineContent = { Text(if (id == "windows") "原子提取" else memoryTitle(id)) },
                    trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                )
            }
        } else if (group != null) management(group)
        if (group == "atom-settings") CardGroup {
            switchItem(checked = assistant.atomizationEnabled && assistant.atomizationModelEnabled,
                onCheckedChange = { enabled -> onUpdateAssistant(assistant.copy(atomizationEnabled = true,
                    atomizationModelEnabled = enabled)) },
                headlineContent = { Text("原子提取") })
        }
        if (group == "atom-settings") MemoryAutoTriggerEditor(assistant.atomAutoTrigger, "条消息") {
            onUpdateAssistant(assistant.copy(atomAutoTrigger = it))
        }
        if (group == "galaxy-settings") MemoryAutoTriggerEditor(assistant.galaxyAutoTrigger, "颗记忆星") {
            onUpdateAssistant(assistant.copy(galaxyAutoTrigger = it))
        }
        if (group == "decision-settings") MemoryAutoTriggerEditor(assistant.decisionAutoTrigger, "个变化") {
            onUpdateAssistant(assistant.copy(decisionAutoTrigger = it))
        }
        val capacities = assistant.memoryLedgerCapacity.normalized()
        if (group == "galaxy-settings") MemoryCapacityEditor(
            "星系账本容量（字）", capacities.galaxyChars, 3700, 200..12000,
            "更新星系账本时生效；完整原子与原文仍保留。",
        ) { onUpdateAssistant(assistant.copy(memoryLedgerCapacity = capacities.copy(galaxyChars = it))) }
        if (group == "decision-settings") {
            MemoryCapacityEditor("长期记忆总账本容量（字）", capacities.totalChars, 8000, 200..12000,
                "下次更新总账本时生效；超出文件安全上限的低优先项保留于原记录。") {
                onUpdateAssistant(assistant.copy(memoryLedgerCapacity = capacities.copy(totalChars = it)))
            }
            MemoryCapacityEditor("常驻记忆注入容量（字）", capacities.injectionChars, 1320, 200..6000,
                "下一轮叙说立即遵守上限；增加容量须更新决策才会加入新内容。") {
                onUpdateAssistant(assistant.copy(memoryLedgerCapacity = capacities.copy(injectionChars = it)))
            }
        }
        if (group == "base") CardGroup {
            switchItem(
                checked = assistant.enableMemory,
                onCheckedChange = {
                    onUpdateAssistant(
                        assistant.copy(
                            enableMemory = it
                        )
                    )
                },
                supportingContent = { Text(stringResource(R.string.assistant_page_memory_desc)) },
                headlineContent = { Text(stringResource(R.string.assistant_page_memory)) },
            )
            switchItem(
                checked = assistant.useGlobalMemory,
                onCheckedChange = {
                    onUpdateAssistant(
                        assistant.copy(
                            useGlobalMemory = it
                        )
                    )
                },
                enabled = assistant.enableMemory,
                supportingContent = { Text(stringResource(R.string.assistant_page_global_memory_desc)) },
                headlineContent = { Text(stringResource(R.string.assistant_page_global_memory)) },
            )
            switchItem(
                checked = assistant.enableRecentChatsReference,
                onCheckedChange = {
                    onUpdateAssistant(
                        assistant.copy(
                            enableRecentChatsReference = it
                        )
                    )
                },
                supportingContent = { Text(stringResource(R.string.assistant_page_recent_chats_desc)) },
                headlineContent = { Text(stringResource(R.string.assistant_page_recent_chats)) },
            )
        }

        if (group == "recall-settings") CardGroup {
            item(
                modifier = anchor("request"),
                headlineContent = { Text(stringResource(R.string.memory_recall_request_control)) },
                supportingContent = { Text("窗口可单独设置。跟随助手的窗口会一起更新。") },
                trailingContent = {
                    val open = remember { mutableStateOf(false) }
                    TextButton(
                        onClick = { open.value = true }
                    ) { Text(assistant.contextTokenBudgetOverride?.budgetText() ?: "自动") }
                    if (open.value) {
                        TokenBudgetDialog(assistant.contextTokenBudgetOverride, { open.value = false }) { tokens, _ ->
                            onUpdateAssistant(assistant.copy(contextTokenBudgetOverride = tokens))
                            open.value = false
                        }
                    }
                },
            )
            switchItem(
                checked = assistant.recallPolicy.current.includeAtoms,
                onCheckedChange = { enabled ->
                    onRecallEdit {
                        it.change(
                            it.revision,
                            it.current.copy(includeAtoms = enabled)
                        )
                    }
                },
                modifier = anchor("atoms"),
                headlineContent = { Text(stringResource(R.string.memory_recall_atoms_control)) },
            )
            switchItem(
                checked = assistant.recallPolicy.current.includeGalaxyLedgers,
                onCheckedChange = { enabled ->
                    onRecallEdit { it.change(it.revision, it.current.copy(includeGalaxyLedgers = enabled)) }
                },
                modifier = anchor("ledgers"),
                controlTestTag = "memory.recall.ledgers.control",
                headlineContent = { Text(stringResource(R.string.memory_recall_ledgers_control)) },
                supportingContent = { Text(stringResource(R.string.memory_recall_ledgers_desc)) },
            )
            switchItem(
                checked = assistant.recallPolicy.current.semanticRecall,
                onCheckedChange = { enabled ->
                    onRecallEdit { it.change(it.revision, it.current.copy(semanticRecall = enabled)) }
                },
                headlineContent = { Text("语义混合召回") },
                supportingContent = { Text("优先本地已有向量。长查询仅在启用记忆预算时可额外请求一次向量；没有索引或模型则使用字词。") },
            )
            switchItem(
                checked = assistant.recallPolicy.current.includeArchive,
                onCheckedChange = { enabled ->
                    onRecallEdit {
                        it.change(
                            it.revision,
                            it.current.copy(includeArchive = enabled)
                        )
                    }
                },
                modifier = anchor("messages"),
                headlineContent = { Text(stringResource(R.string.memory_recall_messages_control)) },
                supportingContent = { Text("允许自动浮现和主动搜索引用原始聊天记录") },
            )
            item(
                modifier = anchor("count"),
                headlineContent = { Text(stringResource(R.string.memory_recall_count_control)) },
                trailingContent = {
                    TextButton(onClick = {
                        onRecallEdit { policy ->
                            val options = listOf(null, 1, 3, 6, 9, 12)
                            val next = options[(options.indexOf(policy.current.topK) + 1) % options.size]
                            policy.change(policy.revision, policy.current.copy(topK = next))
                        }
                    }) { Text(assistant.recallPolicy.current.topK?.toString() ?: "自动") }
                },
            )
            formItem(
                modifier = anchor("time"),
                headlineContent = { Text(stringResource(R.string.memory_recall_time_control)) },
                trailingContent = {
                    CardGroupValue(
                        "%.0f%%".format(assistant.recallPolicy.current.weights.chronology * 100)
                    )
                },
            ) {
                Slider(
                    value = assistant.recallPolicy.current.weights.chronology.toFloat(),
                    onValueChange = { value ->
                        onRecallEdit { policy ->
                            val updated = policy.current.weights.copy(chronology = (value * 10).roundToInt() / 10.0)
                            policy.change(policy.revision, policy.current.copy(weights = updated))
                        }
                    },
                    steps = 9
                )
            }
            if (assistant.recallPolicy.current.weights.chronology > 0.0) {
                formItem(
                    headlineContent = { Text("更早的往事　/　近期的事") },
                    trailingContent = {
                        CardGroupValue(
                            "近期 %.0f%%".format(assistant.recallPolicy.current.weights.preferRecent * 100)
                        )
                    },
                ) {
                    Slider(
                        value = assistant.recallPolicy.current.weights.preferRecent.toFloat(),
                        onValueChange = { value ->
                            onRecallEdit { policy ->
                                val updated = policy.current.weights.copy(preferRecent =
                                    (value * 10).roundToInt() / 10.0)
                                policy.change(policy.revision, policy.current.copy(weights = updated))
                            }
                        },
                        steps = 9
                    )
                }
            }
            formItem(
                modifier = anchor("score"),
                headlineContent = { Text(stringResource(R.string.memory_recall_score_control)) },
                trailingContent = { CardGroupValue("%.2f".format(assistant.recallPolicy.current.threshold)) },
            ) {
                Slider(
                    value = assistant.recallPolicy.current.threshold.toFloat(),
                    onValueChange = { value ->
                        onRecallEdit { policy ->
                            policy.change(
                                policy.revision,
                                policy.current.copy(threshold = (value * 20).roundToInt() / 20.0)
                            )
                        }
                    },
                    steps = 19,
                )
            }
            if (assistant.recallPolicy.current.semanticRecall) formItem(
                headlineContent = { Text("语义准入阈值") },
                trailingContent = { CardGroupValue("%.2f".format(assistant.recallPolicy.current.semanticThreshold)) },
            ) {
                Slider(value = assistant.recallPolicy.current.semanticThreshold.toFloat(), valueRange = 0.65f..1f,
                    onValueChange = { value ->
                        onRecallEdit { policy -> policy.change(policy.revision,
                            policy.current.copy(semanticThreshold = ((value * 100).roundToInt() / 100.0).coerceIn(0.65, 1.0))) }
                    })
            }
            item(
                modifier = anchor("budget"),
                headlineContent = { Text(stringResource(R.string.memory_recall_budget_control)) },
                supportingContent = { Text("实际使用量受下方的预算上限约束") },
                trailingContent = {
                    TextButton(onClick = {
                        onRecallEdit { policy ->
                            val options = listOf(null, 500, 1000, 1500, 2000, 4000, 8000, 10000, 12000, 14000)
                            val next = options[(options.indexOf(policy.current.tokenBudget) + 1) % options.size]
                            policy.change(policy.revision, policy.current.copy(tokenBudget = next))
                        }
                    }) { Text(assistant.recallPolicy.current.tokenBudget?.toString() ?: "自动") }
                },
            )
            if (assistant.recallPolicy.previous != null) {
                item(
                    headlineContent = { Text("撤销上次召回设置") },
                    onClick = {
                        onRecallEdit { live ->
                            if (live.revision == assistant.recallPolicy.revision) live.undo(live.revision) else live
                        }
                    },
                )
            }
            formItem(
                modifier = anchor("limit"),
                headlineContent = { Text(stringResource(R.string.memory_recall_limit_control)) },
                supportingContent = { Text("限制每轮自动浮现和主动召回可使用的记忆词元数") },
                trailingContent = { CardGroupValue("${assistant.contextRecallTokenBudget / 1_000.0}K") },
            ) {
                Slider(
                    value = assistant.contextRecallTokenBudget.toFloat(),
                    onValueChange = {
                        val value = (it / 500).roundToInt() * 500
                        onUpdateAssistant(assistant.copy(contextRecallTokenBudget = value))
                    },
                    valueRange = 1_000f..14_000f,
                    steps = 25,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            formItem(
                modifier = anchor("turns"),
                headlineContent = { Text(stringResource(R.string.memory_recall_turns_control)) },
                supportingContent = { Text("预算回落时仍完整保留的最近用户轮次") },
                trailingContent = { CardGroupValue("${assistant.contextMinimumRecentTurns}") },
            ) {
                Slider(
                    value = assistant.contextMinimumRecentTurns.toFloat(),
                    onValueChange = {
                        onUpdateAssistant(
                            assistant.copy(contextMinimumRecentTurns = it.roundToInt().coerceIn(2, 12))
                        )
                    },
                    valueRange = 2f..12f,
                    steps = 9,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (group == "base") CardGroup {
            switchItem(
                checked = assistant.enableTimeReminder,
                onCheckedChange = {
                    onUpdateAssistant(
                        assistant.copy(
                            enableTimeReminder = it
                        )
                    )
                },
                supportingContent = { Text(stringResource(R.string.assistant_page_time_reminder_desc)) },
                headlineContent = { Text(stringResource(R.string.assistant_page_time_reminder)) },
            )
            if (assistant.enableTimeReminder) {
                item(
                    headlineContent = { Text(stringResource(R.string.assistant_page_time_reminder_interval)) },
                    supportingContent = { Text(stringResource(R.string.assistant_page_time_reminder_interval_desc)) },
                    trailingContent = {
                        Text(
                            text = stringResource(
                                R.string.assistant_page_time_reminder_interval_value,
                                assistant.timeReminderIntervalMinutes
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    onClick = {
                        timeReminderIntervalInput = assistant.timeReminderIntervalMinutes.toString()
                        showTimeReminderIntervalDialog = true
                    },
                )
            }
        }
    }
}

@Composable
private fun MemoryFilesTab(
    memories: List<MemoryFile>,
    atoms: List<MemoryAtom>,
    galaxies: List<MemoryGalaxy>,
    consolidation: MemoryConsolidationStatus?,
    onOrganizeMemory: () -> Unit,
    onOpenMemory: (path: String) -> Unit,
    onDeleteMemory: (MemoryFile) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var pendingDeleteMemory by remember { mutableStateOf<MemoryFile?>(null) }
    val memoryGroups = remember(memories) { memories.groupByDirectory() }
    val primaryByAtom = remember(galaxies) { memoryPrimaryGalaxyByAtom(galaxies) }
    val visibleAtoms = remember(atoms) {
        atoms.filter { it.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED }
    }
    val unassigned = remember(visibleAtoms, primaryByAtom) {
        visibleAtoms.filter { it.id !in primaryByAtom }
    }

    if (visibleAtoms.isEmpty() && memoryGroups.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (consolidation != null) {
                MemoryConsolidationSection(
                    status = consolidation,
                    onOrganize = onOrganizeMemory,
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                ExtensionEmptyState(
                    message = "暂无原子记忆",
                    description = "聊天整理后的原子记忆会直接出现在六个星系里；Markdown 只保留为兼容文档与来源投影。",
                    buttonText = stringResource(R.string.settings).takeIf { consolidation == null },
                    onAction = onOpenSettings,
                    icon = HugeIcons.Brain02,
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (consolidation != null) {
            MemoryConsolidationSection(
                status = consolidation,
                onOrganize = onOrganizeMemory,
            )
        }

        galaxies.fastForEach { galaxy ->
            val members = visibleAtoms.filter { primaryByAtom[it.id] == galaxy.id }
            CardGroup(
                title = { Text("${galaxy.name} · ${members.size} 颗") },
            ) {
                if (members.isEmpty()) {
                    item(
                        headlineContent = { Text("暂无归属") },
                        supportingContent = { Text("忆脉整理或手动归类后，原子记忆会出现在这里。") },
                    )
                } else {
                    members.fastForEach { atom ->
                        val secondary = galaxies
                            .filter { it.id != galaxy.id && atom.id in it.atomIds }
                            .joinToString(" · ") { it.name }
                        item(
                            headlineContent = {
                                Text(
                                    atom.topic?.takeIf(String::isNotBlank)
                                        ?: atom.statement.lineSequence().first().take(36),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(atom.statement, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    if (secondary.isNotBlank()) {
                                        Text(
                                            "同时归属 · $secondary",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        if (unassigned.isNotEmpty()) {
            CardGroup(
                title = { Text("游离星 · ${unassigned.size} 颗") },
            ) {
                unassigned.fastForEach { atom ->
                    item(
                        headlineContent = {
                            Text(
                                atom.topic?.takeIf(String::isNotBlank)
                                    ?: atom.statement.lineSequence().first().take(36),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(atom.statement, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        },
                    )
                }
            }
        }

        if (memoryGroups.isNotEmpty()) {
            CardGroup(
                title = { Text("兼容文档 / 来源投影") },
            ) {
                memoryGroups.flatMap { it.second }.fastForEach { memory ->
                    item(
                        onClick = { onOpenMemory(memory.path) },
                        trailingContent = {
                            ItemActionMenu(
                                actions = listOf(
                                    ItemAction(
                                        text = stringResource(R.string.delete),
                                        icon = HugeIcons.Delete01,
                                        destructive = true,
                                        onClick = { pendingDeleteMemory = memory },
                                    ),
                                )
                            )
                        },
                        headlineContent = {
                            Text(
                                text = memory.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(memory.path, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (memory.description.isNotEmpty()) {
                                    Text(
                                        text = memory.description,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    RikkaConfirmDialog(
        show = pendingDeleteMemory != null,
        title = stringResource(R.string.confirm_delete),
        confirmText = stringResource(R.string.confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            pendingDeleteMemory?.let(onDeleteMemory)
            pendingDeleteMemory = null
        },
        onDismiss = { pendingDeleteMemory = null },
        text = {
            Text(
                text = pendingDeleteMemory?.path.orEmpty(),
                maxLines = 8,
                overflow = TextOverflow.Ellipsis
            )
        }
    )
}

/** 后台整理的状态和手动入口 */
@Composable
private fun MemoryConsolidationSection(
    status: MemoryConsolidationStatus,
    onOrganize: () -> Unit,
    onDrifters: (() -> Unit)? = null,
    busy: Boolean = false,
) {
    val lastRun = status.lastRun
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            onDrifters?.let {
                SetGlassAction(HugeIcons.Search01, "归类漂流星", Modifier.weight(1f).testTag("memory.drifters"),
                    enabled = !status.running && !busy, click = it)
            }
            SetGlassAction(HugeIcons.Play, if (lastRun?.error != null && !lastRun.driftOnly) "重试统合" else "统合整理",
                Modifier.weight(1f).testTag("memory.organize.all"),
                enabled = !status.running && !busy, click = onOrganize)
        }
        if (status.running) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(memoryConsolidationSummary(status), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun memoryConsolidationSummary(status: MemoryConsolidationStatus): String {
    val lastRun = status.lastRun
    return when {
        status.running -> (status.active ?: status.requested)?.label().orEmpty()
        lastRun?.error != null -> lastRun.resultText()
        else -> listOfNotNull(
            status.pendingTurns.takeIf { it > 0 }?.let {
                stringResource(R.string.assistant_page_memory_dream_pending, it)
            },
            lastRun?.let { "${relativeTimeOf(it.finishedAt)}: ${it.resultText()} (${durationTextOf(it.duration)})" },
        ).joinToString("\n").ifEmpty { "统合待处理对话与记忆库，更新星系账本与注入内容。" }
    }
}

// 按整秒显示成 "42s"、"1m 5s"
private fun durationTextOf(duration: Duration): String = duration.inWholeSeconds.coerceAtLeast(1).seconds.toString()

// 根目录下是 profile 和 preferences，都是关于用户本人的；记忆格式约定的几个目录有译名，其余的从目录名推
@Composable
private fun memorySectionTitle(directory: String): String = when (directory) {
    "/" -> stringResource(R.string.assistant_page_memory_section_you)
    "/topics" -> stringResource(R.string.assistant_page_memory_section_topics)
    "/areas" -> stringResource(R.string.assistant_page_memory_section_areas)
    "/people" -> stringResource(R.string.assistant_page_memory_section_people)
    else -> memoryTitleOf(directory.removePrefix("/"))
}

// 一周内显示"41 分钟前"这样的相对时间，更早的显示日期
private fun relativeTimeOf(time: Long): String = DateUtils.getRelativeTimeSpanString(
    time,
    System.currentTimeMillis(),
    DateUtils.MINUTE_IN_MILLIS,
    DateUtils.FORMAT_ABBREV_MONTH,
).toString()
