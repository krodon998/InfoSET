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
import me.rerere.rikkahub.data.repository.HABITAT_COLLECTION_ROOM
import me.rerere.rikkahub.data.repository.HabitatRoomRepository
import me.rerere.rikkahub.data.repository.InfoSetObjectTypes
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.ui.components.nav.BackButton
import org.koin.compose.koinInject

/**
 * 栖所 · drawn as the atelier cutaway (软件/.../visual/Habitat.kt). The desk shows today's real
 * Activity Journal entries; the vault door opens the same protected reader as before.
 */
@Composable
fun HabitatPage(
    home: DaddyHomeRepository = koinInject(),
    room: HabitatRoomRepository = koinInject(),
) {
    var open by remember { mutableStateOf(false) }
    val nav = me.rerere.rikkahub.ui.context.LocalNavController.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val now = remember { System.currentTimeMillis() }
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
    val activitySummaries = listOf(
        "今日" to daySummary,
        "本周" to weekSummary,
        "本月" to monthSummary,
    ).map { (label, summary) ->
        me.rerere.rikkahub.ui.pages.software.visual.HabitatActivitySummaryUi(
            label = label,
            activityCount = summary.activityCount,
            activeDurationMs = summary.activeDurationMs,
            previousActiveDurationMs = summary.previousActiveDurationMs,
            topCategory = summary.categories.firstOrNull()?.category?.label,
        )
    }
    val roomRows by remember(room) { room.observeObjects() }.collectAsState(initial = emptyList())
    val roomObjects = roomRows.mapNotNull { row ->
        val placement = row.placement ?: return@mapNotNull null
        if (!placement.visible || placement.roomKey != HABITAT_COLLECTION_ROOM) return@mapNotNull null
        me.rerere.rikkahub.ui.pages.software.visual.HabitatObjectUi(
            id = row.objectRow.id,
            label = row.objectRow.label,
            kind = row.objectRow.kind,
            slot = placement.slotIndex,
            sourceAppId = row.objectRow.sourceAppId,
            sourceObjectType = row.objectRow.sourceObjectType,
            sourceObjectId = row.objectRow.sourceObjectId,
        )
    }

    val orderedActivities = activities.sortedByDescending { it.startedAt }
    val traces = orderedActivities.take(8).map { a ->
        me.rerere.rikkahub.ui.pages.software.visual.TraceUi(
            id = a.id,
            title = a.title,
            category = runCatching { me.rerere.rikkahub.data.repository.ActivityCategory.valueOf(a.category).label }.getOrDefault(a.category),
            at = a.startedAt,
            running = a.result == "RUNNING",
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
    me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost {
        me.rerere.rikkahub.ui.pages.software.visual.HabitatScreen(
            traces = traces,
            activitySummaries = activitySummaries,
            roomObjects = roomObjects,
            onOpenObject = { item ->
                val sourceId = item.sourceObjectId
                if (sourceId != null) {
                    when (item.sourceAppId to item.sourceObjectType) {
                        InfoSetObjectTypes.NOW_APP to InfoSetObjectTypes.NOW_POST ->
                            nav.navigate(me.rerere.rikkahub.Screen.SoftwareMoment(sourceId))
                        InfoSetObjectTypes.MAILBOX_APP to InfoSetObjectTypes.MAILBOX_LETTER ->
                            nav.navigate(me.rerere.rikkahub.Screen.MailboxLetter(sourceId))
                        InfoSetObjectTypes.TODO_APP to InfoSetObjectTypes.TASK ->
                            nav.navigate(me.rerere.rikkahub.Screen.Todo)
                    }
                }
            },
            onOpenTrace = { id -> nav.navigate(me.rerere.rikkahub.Screen.ActivityDetail(id)) },
            onOpenJournal = { nav.navigate(me.rerere.rikkahub.Screen.ActivityJournal) },
            onOpenDaddyHome = { nav.navigate(me.rerere.rikkahub.Screen.DaddyHome) },
            onOpenVault = { open = true },
            vaultLabel = "保险箱 · Aire 的私密记录",
            onBack = { nav.popBackStack() },
            statusInset = statusInset,
            bottomInset = navInset,
            runtime = runtime,
            onOpenRuntimeFailure = { id -> nav.navigate(me.rerere.rikkahub.Screen.ActivityDetail(id)) },
        )
    }
    if (open) ProtectedVaultReader(VaultEntrance.HABITAT) { open = false }
}

@Composable
internal fun ProtectedVaultReader(
    entrance: VaultEntrance,
    home: DaddyHomeRepository = koinInject(),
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
    val link = remember(context) { VaultObjectLink(context.applicationContext) }
    val target = remember(grant) { grant?.ref ?: link.resolve() }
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
                                val authorized = AireVaultGateway.authorize(context)
                                link.bind(authorized.ref)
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
