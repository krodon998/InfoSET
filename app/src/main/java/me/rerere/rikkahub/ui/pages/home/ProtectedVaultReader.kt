@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package me.rerere.rikkahub.ui.pages.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.activityPolicyFor
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.ObservationSurface
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.pressSink
import org.koin.compose.koinInject

/**
 * 栖所 · drawn as the atelier cutaway (软件/.../visual/Habitat.kt). The desk shows today's real
 * Activity Journal entries; the vault door opens the same protected reader as before.
 */
@Composable
fun HabitatPage(
    isAxisRoot: Boolean = false,
    home: DaddyHomeRepository = koinInject(),
    room: me.rerere.rikkahub.data.repository.HabitatRoomRepository = koinInject(),
    references: me.rerere.rikkahub.data.repository.ObjectReferenceRepository = koinInject(),
    navigationOrigins: me.rerere.rikkahub.data.repository.NavigationOriginRepository = koinInject(),
    operations: me.rerere.rikkahub.data.repository.CrossAppOperationRepository = koinInject(),
) {
    var open by remember { mutableStateOf(false) }
    val nav = me.rerere.rikkahub.ui.context.LocalNavController.current
    val settings = me.rerere.rikkahub.ui.context.LocalSettings.current
    val scope = rememberCoroutineScope()
    var collecting by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf("") }
    val toaster = me.rerere.rikkahub.ui.context.LocalToaster.current
    val roomContext = LocalContext.current
    var removing by remember { mutableStateOf(false) }
    val taskRepo: me.rerere.rikkahub.data.repository.TaskRepository = koinInject()
    val tasks by remember(settings.assistantId) { taskRepo.observeOwned(settings.assistantId.toString()) }.collectAsState(initial=emptyList())
    var selectedObjectId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val now = remember { System.currentTimeMillis() }

    LaunchedEffect(room) {
        runCatching {
            room.ensurePrimaryLayout()
            room.ensureStructuralVault()
        }
    }

    val roomRows by remember(room) { room.observeRoom() }.collectAsState(initial = emptyList())
    val resolutions by produceState<Map<String, me.rerere.rikkahub.data.repository.ObjectResolution?>>(
        initialValue = emptyMap(),
        roomRows,
    ) {
        value = roomRows.associate { bundle ->
            val link = bundle.links.firstOrNull()
            bundle.objectRow.id to if (link == null) {
                null
            } else {
                runCatching {
                    references.resolve(
                        me.rerere.rikkahub.data.repository.ObjectRef(
                            link.sourceAppId,
                            link.sourceObjectType,
                            link.sourceObjectId,
                        ),
                        me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID,
                    )
                }.getOrNull()
            }
        }
    }

    val roomObjects = roomRows.mapNotNull { bundle ->
        val placement = bundle.placement ?: return@mapNotNull null
        if (bundle.objectRow.id == me.rerere.rikkahub.data.repository.HABITAT_VAULT_OBJECT_ID) {
            return@mapNotNull null
        }
        val link = bundle.links.firstOrNull()
        val resolution = resolutions[bundle.objectRow.id]
        val status = if (!settings.habitatSetting.showObjectSourceStatus) {
            null
        } else {
            when (resolution?.availability) {
                me.rerere.rikkahub.data.repository.ObjectAvailability.UNRESTORED -> "未恢复"
                me.rerere.rikkahub.data.repository.ObjectAvailability.DELETED -> "已删除"
                me.rerere.rikkahub.data.repository.ObjectAvailability.RESTRICTED -> "受限"
                me.rerere.rikkahub.data.repository.ObjectAvailability.UNSUPPORTED -> "暂不支持"
                else -> null
            }
        }
        me.rerere.rikkahub.ui.pages.software.visual.HabitatObjectUi(
            id = bundle.objectRow.id,
            label = bundle.objectRow.label,
            kind = bundle.objectRow.kind,
            slot = placement.slotIndex,
            layer = placement.layer,
            description = bundle.objectRow.description,
            acquiredAt = bundle.objectRow.acquiredAt,
            aireNote = bundle.objectRow.aireNote,
            favorite = bundle.objectRow.favorite,
            displayState = bundle.objectRow.displayState,
            containerKey = placement.containerKey,
            visible = placement.visible,
            sourceTitle = resolution?.title,
            sourceStatus = status,
            sourceAppId = link?.sourceAppId,
            sourceObjectType = link?.sourceObjectType,
            sourceObjectId = link?.sourceObjectId,
            canOpen = resolution?.availability == me.rerere.rikkahub.data.repository.ObjectAvailability.AVAILABLE,
        )
    }.sortedWith(
        compareByDescending<me.rerere.rikkahub.ui.pages.software.visual.HabitatObjectUi> { it.favorite }
            .thenByDescending { it.acquiredAt }
            .thenBy { it.containerKey }
            .thenBy { it.slot }
    )
    val selectedObject = roomObjects.firstOrNull { it.id == selectedObjectId }

    val activities by remember(home) {
        home.observeActivities(
            me.rerere.rikkahub.data.repository.ActivityRange(now - 86_400_000L * 2, now + 86_400_000L)
        )
    }.collectAsState(initial = emptyList())
    val emptyActivitySummary = remember {
        me.rerere.rikkahub.data.repository.ActivitySummary(
            activeDurationMs = 0,
            previousActiveDurationMs = 0,
            categories = emptyList(),
            activityCount = 0,
        )
    }
    val daySummary by remember(home) {
        home.observeSummary(
            me.rerere.rikkahub.data.repository.activityRange(me.rerere.rikkahub.data.repository.ActivityPeriod.DAY),
            me.rerere.rikkahub.data.repository.previousActivityRange(
                me.rerere.rikkahub.data.repository.ActivityPeriod.DAY
            ),
        )
    }.collectAsState(initial = emptyActivitySummary)
    val weekSummary by remember(home) {
        home.observeSummary(
            me.rerere.rikkahub.data.repository.activityRange(me.rerere.rikkahub.data.repository.ActivityPeriod.WEEK),
            me.rerere.rikkahub.data.repository.previousActivityRange(
                me.rerere.rikkahub.data.repository.ActivityPeriod.WEEK
            ),
        )
    }.collectAsState(initial = emptyActivitySummary)
    val monthSummary by remember(home) {
        home.observeSummary(
            me.rerere.rikkahub.data.repository.activityRange(me.rerere.rikkahub.data.repository.ActivityPeriod.MONTH),
            me.rerere.rikkahub.data.repository.previousActivityRange(
                me.rerere.rikkahub.data.repository.ActivityPeriod.MONTH
            ),
        )
    }.collectAsState(initial = emptyActivitySummary)
    val activitySummaries = if (!settings.habitatSetting.journalShowSummaries) {
        emptyList()
    } else {
        listOf("今日" to daySummary, "本周" to weekSummary, "本月" to monthSummary).map { pair ->
            val label = pair.first
            val summary = pair.second
            me.rerere.rikkahub.ui.pages.software.visual.HabitatActivitySummaryUi(
                label = label,
                activityCount = summary.activityCount,
                activeDurationMs = summary.activeDurationMs,
                previousActiveDurationMs = summary.previousActiveDurationMs
                    .takeIf { settings.habitatSetting.journalShowPeriodComparison },
                topCategory = summary.categories.firstOrNull()?.category?.label,
            )
        }
    }

    val orderedActivities = activities.sortedByDescending { it.startedAt }
    val traces = orderedActivities.take(8).map { activity ->
        me.rerere.rikkahub.ui.pages.software.visual.TraceUi(
            id = activity.id,
            title = activity.title,
            category = runCatching {
                me.rerere.rikkahub.data.repository.ActivityCategory.valueOf(activity.category).label
            }.getOrDefault(activity.category),
            at = activity.startedAt,
            running = activity.result == "RUNNING",
        )
    }
    val latestFailure = orderedActivities.firstOrNull { it.result == "FAILED" }
    val runtime = me.rerere.rikkahub.ui.pages.software.visual.HabitatRuntimeUi(
        runningCount = orderedActivities.count { it.result == "RUNNING" },
        latestFailureId = latestFailure?.id,
        latestFailureTitle = latestFailure?.title,
        latestFailureReason = latestFailure?.failureReason,
        latestFailureAt = latestFailure?.endedAt ?: latestFailure?.startedAt,
    )
    val incidents by remember(operations) { operations.observeIncidents() }.collectAsState(initial = emptyList())
    val maintenance = me.rerere.rikkahub.ui.pages.software.visual.HabitatMaintenanceUi(
        openCount = incidents.count { it.status == "OPEN" || it.status == "NEEDS_MANUAL" },
        verificationCount = incidents.count { it.status == "NEEDS_VERIFICATION" },
    )
    val autonomous = settings.activityPolicyFor()
    val autonomousStatus = when {
        !autonomous.enabled -> "关闭"
        autonomous.paused -> "已暂停"
        else -> "运行中 · " + autonomous.heartbeatIntervalMinutes + " 分钟 heartbeat"
    }

    fun openRoomSource(item: me.rerere.rikkahub.ui.pages.software.visual.HabitatObjectUi) {
        val appId = item.sourceAppId ?: return
        val objectType = item.sourceObjectType ?: return
        val objectId = item.sourceObjectId ?: return
        scope.launch {
            runCatching {
                val source = me.rerere.rikkahub.ui.context.NavigationRoutes.habitatObject(
                    objectId = item.id,
                    sourceStack = nav.backStackSnapshot(),
                )
                val destination = me.rerere.rikkahub.ui.context.NavigationRoutes.destination(
                    me.rerere.rikkahub.data.repository.ObjectRef(appId, objectType, objectId)
                )
                navigationOrigins.create(
                    actorId = me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID,
                    source = source,
                    sourceState = me.rerere.rikkahub.data.repository.NavigationSourceState(anchor = item.id),
                    destination = destination,
                    requestingActorId = me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID,
                )
            }.onSuccess { origin -> nav.navigateCrossApp(origin.entity.id) }
        }
    }

    me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost {
        me.rerere.rikkahub.ui.pages.software.visual.HabitatScreen(
            traces = traces,
            activitySummaries = activitySummaries,
            roomObjects = roomObjects,
            compactObjectLabels = settings.habitatSetting.compactObjectLabels,
            maintenance = maintenance,
            autonomousStatus = autonomousStatus,
            onOpenObject = { selectedObjectId = it.id; removing = false },
            taskCount = tasks.count { it.completedAt==null },
            taskTitles = tasks.asSequence().filter { it.completedAt == null }.take(4).map { it.title }.toList(),
            onTasks = { nav.navigate(me.rerere.rikkahub.Screen.AireTasks) },
            onCollect = { collecting=true },
            wakeNotesContent = {
                me.rerere.rikkahub.ui.pages.assistant.detail.WakeNotePanel(settings.assistantId.toString())
            },
            onOpenTrace = { id -> nav.navigate(me.rerere.rikkahub.Screen.ActivityDetail(id)) },
            onOpenJournal = { nav.navigate(me.rerere.rikkahub.Screen.ActivityJournal) },
            onOpenDaddyHome = {
                if (isAxisRoot) {
                    nav.navigate(me.rerere.rikkahub.Screen.DaddyHome) { launchSingleTop = true }
                } else {
                    nav.switchHabitatRoom(me.rerere.rikkahub.Screen.DaddyHome)
                }
            },
            onOpenAutonomousActivity = { nav.navigate(me.rerere.rikkahub.Screen.AutonomousActivity) },
            onOpenMaintenance = { nav.navigate(me.rerere.rikkahub.Screen.HabitatMaintenance) },
            onOpenSettings = { nav.navigate(me.rerere.rikkahub.Screen.HabitatSettings) },
            onOpenVault = { open = true },
            vaultLabel = "保险箱 · 本地上锁",
            onBack = if (isAxisRoot) null else nav::popBackStack,
            statusInset = statusInset,
            bottomInset = navInset + me.rerere.rikkahub.ui.pages.software.LocalSoftwareDockInset.current,
            runtime = runtime,
            onOpenRuntimeFailure = { id -> nav.navigate(me.rerere.rikkahub.Screen.ActivityDetail(id)) },
        )
        if(collecting) me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
            title={ Text("放到工作台") },onDismissRequest={ collecting=false },
            text={ OutlinedTextField(naming,{ naming=it.take(80) },label={Text("物件名称")}) },
            confirmButton={ TextButton(enabled=naming.isNotBlank(),onClick={
                val label=naming.trim()
                collecting=false
                scope.launch {
                    runCatching { room.addObject(label,"OBJECT",containerKey="WORKBENCH") }
                        .onSuccess { naming=""; selectedObjectId=it.id; removing=false }
                        .onFailure {
                            if (it is CancellationException) throw it
                            toaster.show("工作台暂时放不下，请先收起一件物品。")
                        }
                }
            }) {Text("放好")} },
            dismissButton={TextButton(onClick={ collecting=false }) { Text("取消") }}
        )
        selectedObject?.let { item ->
            fun changeRoom(action:suspend ()->Unit) {
                scope.launch {
                    runCatching { action() }.onFailure {
                        if (it is CancellationException) throw it
                        // The room editor is a separate dialog window above the host toaster.
                        android.widget.Toast.makeText(roomContext, "调整未完成，请检查空位后重试。",
                            android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            var noteDraft by remember(item.id, item.aireNote) { mutableStateOf(item.aireNote.orEmpty()) }
            me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
                onDismissRequest = { selectedObjectId = null },
                title = { Text((if (item.favorite) "★ " else "") + item.label) },
                text = {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        IText(
                            item.kind + " · " + when (item.containerKey) {
                                "DISPLAY_RACK" -> "展示架"
                                "DRAWER" -> "抽屉"
                                "CABINET" -> "柜子"
                                "WORKBENCH" -> "工作台"
                                "ARCHIVE" -> "归档"
                                else -> item.containerKey
                            },
                            Infoset.type.bodySmall,
                        )
                        if (item.containerKey=="DISPLAY_RACK") {
                            val occupied=roomObjects.filter { it.containerKey=="DISPLAY_RACK" }.map { it.slot }
                            IText("展示架 · 选择空位", Infoset.type.bodySmall)
                            (0 until 12).chunked(4).forEach { positions ->
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                                    positions.forEach { pos ->
                                        TextButton(enabled=pos !in occupied,onClick={ changeRoom { room.moveObject(item.id,pos) } }) {
                                            Text(if(pos==item.slot) "●" else if(pos in occupied) "·" else (pos+1).toString())
                                        }
                                    }
                                }
                            }
                        }
                        item.description?.let { IText(it, Infoset.type.bodySmall) }
                        item.sourceStatus?.let {
                            IText("来源 · " + it, Infoset.type.bodySmall, color = Infoset.palette.ink2)
                        }
                        OutlinedTextField(
                            value = noteDraft,
                            onValueChange = { noteDraft = it },
                            label = { Text("Aire 留言") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 4,
                        )
                        QuietAction("保存这句话", onClick = { changeRoom { room.setNote(item.id, noteDraft) } })
                        QuietAction(if (item.favorite) "取消置顶收藏" else "置顶收藏", onClick = {
                            changeRoom { room.setFavorite(item.id, !item.favorite) }
                        })
                        if (item.containerKey != me.rerere.rikkahub.data.repository.HabitatContainers.DISPLAY_RACK ||
                            item.displayState != me.rerere.rikkahub.data.repository.HabitatDisplayStates.DISPLAYED ||
                            !item.visible
                        ) {
                            QuietAction("摆到展示架", onClick = {
                                changeRoom {
                                    room.setCollectionState(
                                        item.id,
                                        me.rerere.rikkahub.data.repository.HabitatContainers.DISPLAY_RACK,
                                        me.rerere.rikkahub.data.repository.HabitatDisplayStates.DISPLAYED,
                                        true,
                                    )
                                }
                            })
                        }
                        QuietAction("收进抽屉", onClick = {
                            changeRoom {
                                room.setCollectionState(
                                    item.id,
                                    me.rerere.rikkahub.data.repository.HabitatContainers.DRAWER,
                                    me.rerere.rikkahub.data.repository.HabitatDisplayStates.STORED,
                                    false,
                                )
                            }
                        })
                        QuietAction("收进柜子", onClick = {
                            changeRoom {
                                room.setCollectionState(
                                    item.id,
                                    me.rerere.rikkahub.data.repository.HabitatContainers.CABINET,
                                    me.rerere.rikkahub.data.repository.HabitatDisplayStates.STORED,
                                    false,
                                )
                            }
                        })
                        QuietAction("放到工作台", onClick = {
                            changeRoom {
                                room.setCollectionState(
                                    item.id,
                                    me.rerere.rikkahub.data.repository.HabitatContainers.WORKBENCH,
                                    me.rerere.rikkahub.data.repository.HabitatDisplayStates.DISPLAYED,
                                    true,
                                )
                            }
                        })
                        if (item.displayState != me.rerere.rikkahub.data.repository.HabitatDisplayStates.ARCHIVED) {
                            QuietAction("归档这件收藏", onClick = {
                                changeRoom {
                                    room.setCollectionState(
                                        item.id,
                                        me.rerere.rikkahub.data.repository.HabitatContainers.ARCHIVE,
                                        me.rerere.rikkahub.data.repository.HabitatDisplayStates.ARCHIVED,
                                        false,
                                    )
                                }
                            })
                        }
                        if (item.canOpen) {
                            QuietAction("回到原对象", onClick = {
                                selectedObjectId = null
                                openRoomSource(item)
                            })
                        }
                        QuietAction(if (removing) "确认移出 · 保留来源" else "移出收藏室", onClick = {
                            if (!removing) { removing=true; return@QuietAction }
                            changeRoom {
                                room.removeObject(item.id)
                                selectedObjectId = null
                            }
                        })
                    }
                },
                confirmButton = { TextButton(onClick = { selectedObjectId = null }) { Text("收好") } },
            )
        }
        if (open) me.rerere.rikkahub.data.vault.VaultMovePanel { open = false }
    }
}

@Composable
internal fun ProtectedVaultReader(
    entrance: VaultEntrance,
    home: DaddyHomeRepository = koinInject(),
    room: me.rerere.rikkahub.data.repository.HabitatRoomRepository = koinInject(),
    grants: kotlinx.coroutines.flow.StateFlow<VaultReadingGrant?> = AireVaultGateway.grants,
    onClose: () -> Unit,
) {
    val scopes = remember(home) { home.observeGrants() }.collectAsState(initial = emptyList())
    val grant by grants.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var foreground by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var openedGrant by remember(entrance) { mutableStateOf<VaultReadingGrant?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var returnHint by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var persistedTarget by remember { mutableStateOf<PrivateVaultRef?>(null) }
    LaunchedEffect(room) {
        persistedTarget = runCatching {
            room.vaultSourceRef()
                ?.takeIf {
                    it.sourceAppId == me.rerere.rikkahub.data.repository.HABITAT_VAULT_SOURCE_APP &&
                        it.objectType == me.rerere.rikkahub.data.repository.HABITAT_VAULT_SOURCE_TYPE
                }
                ?.objectId
                ?.let { java.util.UUID.fromString(it) }
                ?.let(::PrivateVaultRef)
        }.getOrNull()
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (event == Lifecycle.Event.ON_PAUSE) openedGrant = null
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val now = System.currentTimeMillis()
    val required = setOf(DaddyCapability.PRIVATE_VAULT_READ.name, DaddyCapability.ACTIVITY_JOURNAL_WRITE.name)
    val active = scopes.value.filter {
        it.scopeType == "GLOBAL" && it.scopeValue == "*" && it.revokedAt == null &&
            it.capability in required
    }
    val deadline = (active.mapNotNull { it.expiresAt } + listOfNotNull(
        grant?.expiresAt
    )).filter { it > now }.minOrNull()
    var tick by remember { mutableLongStateOf(now) }
    LaunchedEffect(deadline) {
        if (deadline != null) {
            delay((deadline - System.currentTimeMillis()).coerceAtLeast(0))
            tick = System.currentTimeMillis()
        }
    }
    val time = maxOf(tick, now)
    val permitted = active.filter { (it.expiresAt ?: Long.MAX_VALUE) > time }.map { it.capability }.containsAll(
        required
    )
    val validGrant = grant?.takeIf { it.expiresAt > time }
    LaunchedEffect(permitted, validGrant) { openedGrant = null }
    val reading = foreground && permitted && validGrant != null && openedGrant === validGrant
    val policy = vaultWindowPolicy(entrance, busy, validGrant != null, openedGrant != null)

    // A neutral request may inherit the host policy. Never lower FLAG_SECURE on a window that
    // has displayed a record, including the frame where a grant expires or is withdrawn.
    key(policy) {
        Dialog(
            onDismissRequest = onClose,
            properties = DialogProperties(dismissOnClickOutside = true, securePolicy = policy),
        ) {
            ObservationSurface {
                val palette = Infoset.palette
                val type = Infoset.type
                Surface(
                    shape = RoundedCornerShape(32.dp),
                    color = palette.paper,
                    border = BorderStroke(
                        1.dp,
                        Brush.linearGradient(listOf(
                            palette.ink.copy(alpha = .40f),
                            palette.ink.copy(alpha = .06f),
                            palette.gold.copy(alpha = .26f)
                        )),
                    ),
                ) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 580.dp)
                            .background(Brush.verticalGradient(listOf(
                                Color(0xFF1D2028),
                                Color(0xFF101218),
                                Color(0xFF090B10)
                            )))
                            .padding(horizontal = 22.dp, vertical = 12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            IText("Vault", type.script, color = palette.ink2)
                            QuietAction("返回", onClose, color = palette.ink)
                        }
                        Column(
                            Modifier.weight(1f, fill = false).fillMaxWidth()
                                .verticalScroll(rememberScrollState()).padding(vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (!reading) {
                                Box(Modifier.size(58.dp), contentAlignment = Alignment.Center) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        drawCircle(
                                            Brush.radialGradient(listOf(palette.gold.copy(.17f), Color.Transparent))
                                        )
                                        val radius = size.minDimension * .42f
                                        drawCircle(palette.gold.copy(.37f), radius, style = Stroke(.75.dp.toPx()))
                                        drawCircle(palette.gold.copy(.14f), radius * .82f, style = Stroke(.6.dp.toPx()))
                                    }
                                    GlyphIcon(Glyph.Seal, palette.gold, size = 26.dp)
                                }
                                IText("Aire 的私密记录", type.section.copy(textAlign = TextAlign.Center))
                            }
                            when {
                                !foreground -> IText("受保护", type.label)
                                !permitted -> IText(
                                    "暂不可访问。请在星核允许阅读私密记录和写活动账本。",
                                    type.bodySmall.copy(textAlign = TextAlign.Center),
                                )
                                reading && validGrant != null -> {
                                    var entry by remember(validGrant) { mutableStateOf<PrivateVaultEntry?>(null) }
                                    LaunchedEffect(validGrant, entrance) {
                                        try {
                                            entry =
                                                PrivateVaultReader(
                                                    home,
                                                    validGrant::read
                                                ).open(validGrant.ref, entrance)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            failed = true
                                            openedGrant = null
                                        }
                                    }
                                    entry?.title?.let { IText(it, type.title, Modifier.fillMaxWidth()) }
                                    entry?.category?.let { IText(it, type.label, Modifier.fillMaxWidth()) }
                                    val text = entry?.plaintext
                                    if (text == null) me.rerere.ui.toast.QuietLoading("读取记录")
                                    else IText(text, type.bodyDetail, Modifier.fillMaxWidth())
                                }
                                validGrant != null -> {
                                    IText(if (failed) "读取失败，请重试。" else "已获准阅读一条记录", type.bodySmall)
                                    VaultAction(
                                        label = "阅读获准的记录",
                                        onClick = {
                                            failed = false
                                            openedGrant = validGrant
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                else -> {
                                    val hint = when {
                                        busy -> "请在授权页确认本次阅读。"
                                        failed -> returnHint ?: "未获得授权，可重新申请。"
                                        grant != null -> "本次授权已到期，请重新申请。"
                                        else -> "获准后，你可以打开这一条记录。"
                                    }
                                    IText(hint, type.bodySmall.copy(textAlign = TextAlign.Center), color = palette.ink2)
                                    VaultAction(
                                        label = if (busy) "等待授权…" else "申请阅读一条记录",
                                        enabled = !busy,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            busy = true
                                            failed = false
                                            returnHint = null
                                            scope.launch {
                                                try {
                                                    check(home.hasCapability(DaddyCapability.PRIVATE_VAULT_READ))
                                                    check(home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE))
                                                    val authorized = AireVaultGateway.authorize(
                                                        context,
                                                        persistedTarget
                                                    )
                                                    room.bindVaultSource(authorized.ref.id.toString())
                                                    persistedTarget = authorized.ref
                                                } catch (cancelled: CancellationException) {
                                                    throw cancelled
                                                } catch (issue: VaultReturnIssue) {
                                                    returnHint = issue.hint
                                                    failed = true
                                                } catch (_: Exception) {
                                                    failed = true
                                                } finally {
                                                    busy = false
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (validGrant != null && foreground) {
                            HorizontalDivider(color = palette.line)
                            QuietAction(
                                label = "结束阅读授权",
                                onClick = {
                                    openedGrant = null
                                    AireVaultGateway.forget()
                                },
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun vaultWindowPolicy(
    entrance: VaultEntrance,
    authorizing: Boolean,
    granted: Boolean,
    opened: Boolean,
): SecureFlagPolicy =
    if (entrance == VaultEntrance.HABITAT && !authorizing && !granted && !opened) {
        SecureFlagPolicy.Inherit
    } else {
        SecureFlagPolicy.SecureOn
    }

@Composable
private fun VaultAction(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = Infoset.palette
    val press = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(26.dp)
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = press,
        modifier = modifier.padding(top = 8.dp).pressSink(press),
        color = Color.Transparent,
        contentColor = palette.ink,
        shape = shape,
        border = BorderStroke(
            .9.dp,
            Brush.linearGradient(listOf(palette.gold.copy(.66f), palette.ink.copy(.16f), palette.gold.copy(.32f)))
        )
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .background(Brush.verticalGradient(listOf(palette.gold.copy(.14f), palette.gold.copy(.045f))))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
        ) {
            if (!enabled) CircularProgressIndicator(Modifier.size(16.dp), color = palette.gold, strokeWidth = 1.4.dp)
            IText(label, Infoset.type.action, Modifier.weight(1f, fill = false), color = palette.ink)
            if (enabled) GlyphIcon(Glyph.Arrow, palette.gold, size = 16.dp)
        }
    }
}
