@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package me.rerere.rikkahub.ui.pages.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.ConversationPageResult
import me.rerere.rikkahub.ui.components.nav.BackButton
import org.koin.compose.koinInject

/**
 * 栖所 · drawn as the atelier cutaway (软件/.../visual/Habitat.kt). The desk shows today's real
 * Activity Journal entries; the vault door opens the same protected reader as before.
 */
@Composable
fun HabitatPage(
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
        if (!placement.visible || placement.slotIndex !in 0 until me.rerere.rikkahub.data.repository.HABITAT_COLLECTION_SLOTS) {
            return@mapNotNull null
        }
        val link = bundle.links.firstOrNull()
        val resolution = resolutions[bundle.objectRow.id]
        val status = if (!settings.habitatSetting.showObjectSourceStatus) null else when (resolution?.availability) {
            me.rerere.rikkahub.data.repository.ObjectAvailability.UNRESTORED -> "未恢复"
            me.rerere.rikkahub.data.repository.ObjectAvailability.DELETED -> "已删除"
            me.rerere.rikkahub.data.repository.ObjectAvailability.RESTRICTED -> "受限"
            me.rerere.rikkahub.data.repository.ObjectAvailability.UNSUPPORTED -> "暂不支持"
            else -> null
        }
        me.rerere.rikkahub.ui.pages.software.visual.HabitatObjectUi(
            id = bundle.objectRow.id,
            label = bundle.objectRow.label,
            kind = bundle.objectRow.kind,
            slot = placement.slotIndex,
            layer = placement.layer,
            sourceTitle = resolution?.title,
            sourceStatus = status,
            sourceAppId = link?.sourceAppId,
            sourceObjectType = link?.sourceObjectType,
            sourceObjectId = link?.sourceObjectId,
            canOpen = resolution?.availability == me.rerere.rikkahub.data.repository.ObjectAvailability.AVAILABLE,
        )
    }.sortedWith(compareBy({ it.slot }, { it.layer }, { it.id }))

    val activities by remember(home) {
        home.observeActivities(me.rerere.rikkahub.data.repository.ActivityRange(now - 86_400_000L * 2, now + 86_400_000L))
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
            me.rerere.rikkahub.data.repository.previousActivityRange(me.rerere.rikkahub.data.repository.ActivityPeriod.DAY),
        )
    }.collectAsState(initial = emptyActivitySummary)
    val weekSummary by remember(home) {
        home.observeSummary(
            me.rerere.rikkahub.data.repository.activityRange(me.rerere.rikkahub.data.repository.ActivityPeriod.WEEK),
            me.rerere.rikkahub.data.repository.previousActivityRange(me.rerere.rikkahub.data.repository.ActivityPeriod.WEEK),
        )
    }.collectAsState(initial = emptyActivitySummary)
    val monthSummary by remember(home) {
        home.observeSummary(
            me.rerere.rikkahub.data.repository.activityRange(me.rerere.rikkahub.data.repository.ActivityPeriod.MONTH),
            me.rerere.rikkahub.data.repository.previousActivityRange(me.rerere.rikkahub.data.repository.ActivityPeriod.MONTH),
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
    val autonomous = settings.autonomousActivityPolicy
    val autonomousStatus = when {
        !autonomous.enabled -> "关闭"
        autonomous.paused -> "已暂停"
        else -> "运行中 · " + autonomous.heartbeatIntervalMinutes + " 分钟 heartbeat"
    }

    fun openRoomObject(item: me.rerere.rikkahub.ui.pages.software.visual.HabitatObjectUi) {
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
            }.onSuccess { origin ->
                nav.navigateCrossApp(origin.entity.id)
            }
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
            onOpenObject = ::openRoomObject,
            onOpenTrace = { id -> nav.navigate(me.rerere.rikkahub.Screen.ActivityDetail(id)) },
            onOpenJournal = { nav.navigate(me.rerere.rikkahub.Screen.ActivityJournal) },
            onOpenDaddyHome = { nav.navigate(me.rerere.rikkahub.Screen.DaddyHome) },
            onOpenAutonomousActivity = { nav.navigate(me.rerere.rikkahub.Screen.AutonomousActivity) },
            onOpenMaintenance = { nav.navigate(me.rerere.rikkahub.Screen.HabitatMaintenance) },
            onOpenSettings = { nav.navigate(me.rerere.rikkahub.Screen.HabitatSettings) },
            onOpenVault = { open = true },
            vaultLabel = "保险箱 · Aire 的私密记录",
            onBack = { nav.popBackStack() },
            statusInset = statusInset,
            bottomInset = navInset,
            runtime = runtime,
            onOpenRuntimeFailure = { id -> nav.navigate(me.rerere.rikkahub.Screen.ActivityDetail(id)) },
        )
    }
    if (open) ProtectedVaultReader(VaultEntrance.HABITAT, actorControls = { ledger, grant ->
        HabitatVaultActorPicker(ledger, grant)
    }, onClose = { open = false })
}

@Composable
private fun HabitatVaultActorPicker(home: DaddyHomeRepository, grant: VaultReadingGrant?) {
    val settings = me.rerere.rikkahub.ui.context.LocalSettings.current
    val repo = koinInject<ConversationRepository>()
    val owner = settings.assistantId
    var choosing by remember(owner) { mutableStateOf(false) }
    var chosen by remember(owner) { mutableStateOf<me.rerere.rikkahub.data.model.Conversation?>(null) }
    TextButton(onClick = { choosing = true }) {
        Text(chosen?.title?.takeIf { it.isNotBlank() } ?: "选择可另行授权的对话")
    }
    if (choosing) {
        var offset by remember { mutableIntStateOf(0) }
        val page by produceState<ConversationPageResult?>(null, owner, offset) {
            value = null
            value = repo.getConversationsOfAssistantPage(owner, offset, 12)
        }
        AlertDialog(
            onDismissRequest = { choosing = false }, title = { Text("选择对话") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val rows = page
                    if (rows != null && rows.items.isEmpty()) Text("当前助手还没有聊天记录")
                    rows?.items?.forEach { chat ->
                        TextButton(onClick = { chosen = chat; choosing = false }) {
                            Text(chat.title.ifBlank { chat.id.toString().take(8) })
                        }
                    }
                    Row {
                        if (offset > 0) TextButton(onClick = { offset = (offset - 12).coerceAtLeast(0) }) { Text("上一页") }
                        rows?.nextOffset?.let { next -> TextButton(onClick = { offset = next }) { Text("下一页") } }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text("关闭") } },
        )
    }
    chosen?.let { chat ->
        val brain = privateBrain(settings, settings.getChatModelOf(chat), owner, chat.id)
        key(chat.id) { VaultActorControls(brain, home, grant) }
    }
}

@Composable
internal fun ProtectedVaultReader(
    entrance: VaultEntrance,
    home: DaddyHomeRepository = koinInject(),
    room: me.rerere.rikkahub.data.repository.HabitatRoomRepository = koinInject(),
    grants: kotlinx.coroutines.flow.StateFlow<VaultReadingGrant?> = AireVaultGateway.grants,
    actorControls: (@Composable (DaddyHomeRepository, VaultReadingGrant?) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val scopes = remember(home) { home.observeGrants() }.collectAsState(initial = emptyList())
    val grant by grants.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var foreground by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var reading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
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
    val target = grant?.ref ?: persistedTarget
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (event == Lifecycle.Event.ON_PAUSE) reading = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val now = System.currentTimeMillis()
    val required = setOf(DaddyCapability.PRIVATE_VAULT_READ.name, DaddyCapability.ACTIVITY_JOURNAL_WRITE.name)
    val active = scopes.value.filter { it.scopeType == "GLOBAL" && it.scopeValue == "*" && it.revokedAt == null && it.capability in required }
    val deadline = (active.mapNotNull { it.expiresAt } + listOfNotNull(grant?.expiresAt)).filter { it > now }.minOrNull()
    var tick by remember { mutableLongStateOf(now) }
    LaunchedEffect(deadline) {
        if (deadline != null) { delay((deadline - System.currentTimeMillis()).coerceAtLeast(0)); tick = System.currentTimeMillis() }
    }
    val time = maxOf(tick, now)
    val permitted = active.filter { (it.expiresAt ?: Long.MAX_VALUE) > time }.map { it.capability }.containsAll(required)
    val validGrant = grant?.takeIf { it.expiresAt > time }
    LaunchedEffect(permitted, validGrant) { reading = false }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().heightIn(max = 550.dp).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Aire 的私密记录", style = MaterialTheme.typography.titleLarge)
                when {
                    !permitted -> Text("暂不可访问。阅读需要 Daddy Home 的私密阅读与活动账本授权。")
                    !foreground -> Text("受保护")
                    reading && validGrant != null && target != null -> {
                        var entry by remember(validGrant) { mutableStateOf<PrivateVaultEntry?>(null) }
                        LaunchedEffect(validGrant, entrance) {
                            try {
                                entry = PrivateVaultReader(home, validGrant::read).open(target, entrance)
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { failed = true; reading = false }
                        }
                        entry?.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                        entry?.category?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                        Text(entry?.plaintext ?: "正在读取…")
                    }
                    validGrant != null -> Button(onClick = { failed = false; reading = true }) { Text("阅读获准的记录") }
                    else -> Button(enabled = !busy, onClick = {
                        busy = true
                        failed = false
                        scope.launch {
                            try {
                                check(home.hasCapability(DaddyCapability.PRIVATE_VAULT_READ))
                                val authorized = AireVaultGateway.authorize(context, persistedTarget)
                                room.bindVaultSource(authorized.ref.id.toString())
                                persistedTarget = authorized.ref
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { failed = true }
                            finally { busy = false }
                        }
                    }) { Text(if (busy) "等待授权…" else "申请阅读一条记录") }
                }
                if (foreground && !reading) actorControls?.invoke(home, validGrant)
                if (failed) Text("记录暂不可访问，请重新授权或稍后重试。")
                if (validGrant != null) TextButton(onClick = { reading = false; AireVaultGateway.forget() }) { Text("结束阅读授权") }
                TextButton(onClick = onClose) { Text("关闭") }
            }
        }
    }
}
