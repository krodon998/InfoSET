@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package me.rerere.rikkahub.ui.pages.home

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.Database02
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Link01
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.account.AccountLoginStatus
import me.rerere.rikkahub.data.ai.account.GitHubAccountStatus
import me.rerere.rikkahub.data.datastore.activityPolicyFor
import me.rerere.rikkahub.data.db.entity.ActivityJournalEntity
import me.rerere.rikkahub.data.db.entity.ActorCapabilityGrantEntity
import me.rerere.rikkahub.data.db.entity.GitHubRepositoryBindingEntity
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.repository.ActivityCategory
import me.rerere.rikkahub.data.repository.ActivityPeriod
import me.rerere.rikkahub.data.repository.ActivityRange
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.activityRange
import me.rerere.rikkahub.data.runtime.RuntimeFactStore
import me.rerere.rikkahub.data.runtime.RuntimeTaskCostSummary
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.nav.SingleTitleBar
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.software.visual.CapabilityAtlas
import me.rerere.rikkahub.ui.pages.software.visual.CapabilitySector
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.glassSelection
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private enum class DaddyHomeTab(val label: String) {
    OVERVIEW("概览"),
    ACTIVITY("运行"),
    CONNECTIONS("连接"),
    PERMISSIONS("权限")
}

@Composable
fun DaddyHomePage(vm: DaddyHomeVM = koinViewModel()) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val status by vm.accountStatus.collectAsStateWithLifecycle()
    val grants by vm.grants.collectAsStateWithLifecycle()
    val bindings by vm.bindings.collectAsStateWithLifecycle()
    val audit by vm.audit.collectAsStateWithLifecycle()
    val workspaces by vm.workspaces.collectAsStateWithLifecycle()
    val previewTitle by vm.previewTitle.collectAsStateWithLifecycle()
    val previewText by vm.previewText.collectAsStateWithLifecycle()
    val crossAppOperations = koinInject<CrossAppOperationRepository>()
    val pendingOperations by remember(crossAppOperations) {
        crossAppOperations.observeWaitingForHumanCount()
    }.collectAsStateWithLifecycle(initialValue = null)
    val home = koinInject<DaddyHomeRepository>()
    val runtimeNow = remember { System.currentTimeMillis() }
    val runtimeActivities by remember(home, runtimeNow) {
        home.observeActivities(ActivityRange(runtimeNow - 86_400_000L * 2, runtimeNow + 86_400_000L))
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val runningActivities = runtimeActivities.filter { it.result == "RUNNING" }.sortedByDescending { it.startedAt }
    val latestFailure = runtimeActivities.filter { it.result == "FAILED" }.maxByOrNull { it.endedAt ?: it.startedAt }
    val githubMcpEnabled by vm.githubMcpEnabled.collectAsStateWithLifecycle()
    val chatGPTProvider by vm.chatGPTProvider.collectAsStateWithLifecycle()
    val providerLoginStatus by vm.providerLoginStatus.collectAsStateWithLifecycle()
    val appSettings = me.rerere.rikkahub.ui.context.LocalSettings.current
    val runtimeStore = koinInject<me.rerere.rikkahub.data.runtime.RuntimeExecutionStore>()
    val runtimeState by runtimeStore.state.collectAsStateWithLifecycle()
    val activeRuntimeTasks = runtimeState.tasks.filterNot {
        it.status in setOf(
            me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.COMPLETED,
            me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.FAILED,
            me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.CANCELLED,
        )
    }.sortedByDescending { it.updatedAt }
    val currentRuntimeTask = activeRuntimeTasks.firstOrNull()
    val currentRuntimeAttempt = currentRuntimeTask?.let { task ->
        runtimeState.attempts.filter { it.taskId == task.taskId }.maxByOrNull { it.startedAt }
    }
    val currentRuntimeProvider = currentRuntimeAttempt?.providerId?.let { providerId ->
        appSettings.providers.firstOrNull { it.id.toString() == providerId }?.name ?: providerId
    }
    val memoryRepository = koinInject<me.rerere.rikkahub.data.repository.AtomicMemoryRepository>()
    val habitatRoom = koinInject<me.rerere.rikkahub.data.repository.HabitatRoomRepository>()
    val vaultTargetBound by produceState(initialValue = false, key1 = habitatRoom) {
        value = runCatching { habitatRoom.vaultSourceRef() != null }.getOrDefault(false)
    }
    val memoryId = appSettings.assistantId.toString()
    val memoryAtoms by remember(memoryRepository, memoryId) {
        memoryRepository.observeAtoms(memoryId)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val recallTraces by remember(memoryRepository, memoryId) {
        memoryRepository.observeRecentTraces(memoryId)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val currentAssistant = appSettings.assistants.firstOrNull { it.id == appSettings.assistantId }
    val autonomousPolicy = appSettings.activityPolicyFor()
    val latestAutonomousActivity = runtimeActivities.firstOrNull {
        it.executionSource.contains("AUTONOMOUS", ignoreCase = true)
    }
    var owner by remember { mutableStateOf("") }
    var repository by remember { mutableStateOf("") }
    var pathPrefix by remember { mutableStateOf("") }
    var workspaceId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vm) {
        vm.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }

    var selectedTab by rememberSaveable { mutableStateOf(DaddyHomeTab.OVERVIEW) }
    val listStates = DaddyHomeTab.entries.map { rememberLazyListState() }
    val scrollBehaviors = DaddyHomeTab.entries.map { TopAppBarDefaults.exitUntilCollapsedScrollBehavior() }
    val scrollBehavior = scrollBehaviors[selectedTab.ordinal]
    // One instant and one scope for the chart, identity and the permission switches.
    val observedAt by produceState(System.currentTimeMillis(), grants) {
        while (true) {
            value = System.currentTimeMillis()
            val expiry = grants.asSequence().filter { it.revokedAt == null }
                .mapNotNull { it.expiresAt }.filter { it > value }.minOrNull() ?: break
            delay((expiry - value).coerceAtLeast(1L))
        }
    }
    val sectors = remember(grants, observedAt) { capabilitySnapshot(grants, observedAt) }
    val globalCount = sectors.count { it.active }
    val titleAccent = MaterialTheme.colorScheme.primary
    val heading = buildAnnotatedString {
        append("星核")
        withStyle(
            SpanStyle(
                color = titleAccent,
                fontSize = .76.em,
                fontWeight = FontWeight.Normal,
                fontFamily = FontFamily.Cursive,
            ),
        ) { append(" · Daddy Home") }
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            SingleTitleBar(
                title = { Text(heading, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            val preview = remember(selectedTab) { mutableFloatStateOf(Float.NaN) }
            val lit = preview.floatValue.takeIf { it.isFinite() }?.roundToInt() ?: selectedTab.ordinal
            PrimaryTabRow(
                selectedTabIndex = lit,
                modifier = Modifier.glassSelection(preview, DaddyHomeTab.entries.size) { index ->
                    selectedTab = DaddyHomeTab.entries[index]
                }
            ) {
                DaddyHomeTab.entries.forEach { tab ->
                    Tab(selected = selectedTab == tab, onClick = { selectedTab = tab }, text = { Text(tab.label) })
                }
            }
            FadingColumn(
                modifier = Modifier.fillMaxSize(),
                state = listStates[selectedTab.ordinal],
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (selectedTab) {
                    DaddyHomeTab.OVERVIEW -> {
                        item("capability-atlas") {
                            me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost {
                                CapabilityAtlas(
                                    sectors = sectors,
                                    identity = if (status ==
                                        GitHubAccountStatus.Disconnected) {
                                        "未连接"
                                    } else {
                                        accountTitle(status)
                                    },
                                    auditCount = audit.size,
                                    codexConnected = chatGPTProvider?.credential != null,
                                    running = runningActivities.isNotEmpty(),
                                    onOpenPermissions = { selectedTab = DaddyHomeTab.PERMISSIONS },
                                    onOpenConnections = { selectedTab = DaddyHomeTab.CONNECTIONS },
                                )
                            }
                        }

                        item("memory-status") {
                            SectionTitle("记忆")
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        (currentAssistant?.name?.ifBlank { "Aire" } ?: "Aire") +
                                            " · 记忆" + if (currentAssistant?.enableMemory == true) "已开启" else "已关闭",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        "记忆 ${memoryAtoms.size} 条 · 近期召回 ${recallTraces.size} 次",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            navController.navigate(
                                                Screen.AssistantMemory(appSettings.assistantId.toString())
                                            )
                                        }
                                    ) { Text("进入记忆之宇") }
                                }
                            }
                        }

                        item("journal-link") {
                            CardGroup {
                                item(
                                    onClick = { navController.switchHabitatRoom(Screen.Habitat) },
                                    leadingContent = { CardGroupIcon(HugeIcons.Clock01) },
                                    headlineContent = { Text("去栖所看活动记录") },

                                    trailingContent = { Icon(HugeIcons.ArrowRight01, contentDescription = null) },
                                )
                            }
                        }
                    }
                    DaddyHomeTab.ACTIVITY -> {
                        item("pending-operations") {
                            SectionTitle("待处理")
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Row(
                                    Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            pendingOperations?.let { if (it == 0) "暂无待确认操作" else "待本人确认 · $it" }
                                                ?: "正在读取…",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            "跨应用写入、移动等需要本人决定的操作都在这里审阅。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Button(onClick = { navController.navigate(Screen.CrossAppOperations) }) {
                                        Text("审阅")
                                    }
                                }
                            }
                        }

                        item("runtime-status") {
                            SectionTitle("Runtime")
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val task = currentRuntimeTask
                                    if (task == null) {
                                        Text("当前没有运行或等待恢复的 Runtime task", style = MaterialTheme.typography.titleMedium)
                                    } else {
                                        Text(
                                            task.operation.name + " · " + task.status.name,
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text("task · " + task.taskId, style = MaterialTheme.typography.labelSmall)
                                        Text(
                                            "step · " + task.currentStepKey,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        currentRuntimeAttempt?.let { attempt ->
                                            Text(
                                                "model · " + attempt.modelName +
                                                    " · provider · " + (currentRuntimeProvider ?: attempt.providerId),
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                        task.waitingToolName?.let {
                                            Text("waitingTool · " + it, style = MaterialTheme.typography.bodySmall)
                                        }
                                        task.waitingReason?.takeIf { it.isNotBlank() }?.let {
                                            Text(
                                                "waiting · " + it.take(220),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                    Text(
                                        "running " +
                                            activeRuntimeTasks.count {
                                                it.status ==
                                                    me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.RUNNING
                                            } +
                                            " · waitingModel " +
                                            activeRuntimeTasks.count {
                                                it.status ==
                                                    me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.WAITING_MODEL
                                            } +
                                            " · waitingTool " +
                                            activeRuntimeTasks.count {
                                                it.status ==
                                                    me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.WAITING_TOOL
                                            } +
                                            " · waitingPermission " +
                                            activeRuntimeTasks.count {
                                                it.status ==
                                                    me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.WAITING_PERMISSION
                                            } +
                                            " · readyToResume " +
                                            activeRuntimeTasks.count {
                                                it.status ==
                                                    me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.READY_TO_RESUME
                                            },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { navController.navigate(Screen.RecoveryScheduler) }) {
                                            Text("恢复")
                                        }
                                        OutlinedButton(onClick = { navController.navigate(Screen.Stats) }) {
                                            Text("Usage")
                                        }
                                        OutlinedButton(
                                            onClick = { navController.navigate(Screen.SettingModelRouting) }
                                        ) {
                                            Text("模型调度")
                                        }
                                        OutlinedButton(onClick = { navController.navigate(Screen.ContextWorkbench) }) {
                                            Text("上下文工作台")
                                        }
                                    }
                                    TextButton(onClick = { navController.switchHabitatRoom(Screen.Habitat) }) {
                                        Text("Activity / 栖所")
                                    }
                                    currentRuntimeTask?.let { task ->
                                        TextButton(
                                            onClick = { navController.navigate(Screen.RuntimeTaskCost(task.taskId)) }
                                        ) {
                                            Text("Task Cost Detail")
                                        }
                                    }
                                }
                            }
                        }

                        item("autonomous") {
                            SectionTitle("自主活动")
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        when {
                                            !autonomousPolicy.enabled -> "关闭"
                                            autonomousPolicy.paused -> "已暂停"
                                            else -> "运行中"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        "heartbeat · " + autonomousPolicy.heartbeatIntervalMinutes + " 分钟 · 每日上限 " +
                                            autonomousPolicy.maxActivitiesPerDay,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    latestAutonomousActivity?.let {
                                        Text(
                                            "最近 · " + it.title + " · " + formatTime(it.startedAt),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    OutlinedButton(onClick = { navController.navigate(Screen.AutonomousActivity) }) {
                                        Text("同一自主活动设置")
                                    }
                                    OutlinedButton(onClick = { navController.switchHabitatRoom(Screen.Habitat) }) {
                                        Text("去栖所看 Activity")
                                    }
                                }
                            }
                        }
                    }
                    DaddyHomeTab.CONNECTIONS -> {
                        item("execution-organization") {
                            SectionTitle("执行组织")
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("已配置的模型提供商", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "这里沿用提供商里的 API Key 和模型。点名称可查看或刷新模型，模型调度可选择任务的候选模型。组织和 Project 绑定尚未开放。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    appSettings.providers.filter {
                                        it.enabled && it.models.isNotEmpty()
                                    }.forEach { provider ->
                                        TextButton(
                                            onClick = {
                                                navController.navigate(
                                                    Screen.SettingProviderDetail(provider.id.toString())
                                                )
                                            }
                                        ) {
                                            Text(provider.name + " · " + provider.models.size + " 个模型")
                                        }
                                    }
                                    TextButton(
                                        onClick = { navController.navigate(Screen.SettingProvider) }
                                    ) { Text("管理提供商") }
                                    TextButton(
                                        onClick = { navController.navigate(Screen.SettingModelRouting) }
                                    ) { Text("模型调度") }
                                }
                            }
                        }

                        item("chatgpt-account") {
                            val provider = chatGPTProvider
                            val loginStatus = provider?.let { providerLoginStatus[it.id] }
                            val signedIn = provider?.credential != null
                            SectionTitle("ChatGPT / Codex")
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        if (signedIn) provider?.credential?.email ?: "ChatGPT 已连接" else "用 ChatGPT 账号登录",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        "官方 Responses API · Codex 模型 · 凭证仅存 Keystore no-backup 区",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    when {
                                        signedIn -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = {
                                                navController.navigate(
                                                    Screen.SettingProviderDetail(provider!!.id.toString())
                                                )
                                            }) { Text("模型与设置") }
                                            TextButton(onClick = vm::logoutChatGPT) { Text("退出") }
                                        }

                                        loginStatus == AccountLoginStatus.Authorizing -> OutlinedButton(
                                            onClick = { provider?.let { vm.cancelProviderLogin(it.id) } },
                                        ) { Text("取消登录") }

                                        else -> Button(onClick = { vm.startChatGPTLogin(context) }) {
                                            Text("登录 ChatGPT")
                                        }
                                    }
                                }
                            }
                        }

                        item("github-account") {
                            SectionTitle("GitHub 账号")
                            GitHubAccountCard(
                                status = status,
                                onLogin = { vm.startLogin(context) },
                                onCancel = vm::cancelLogin,
                                onLogout = vm::logout,
                                onReconnect = { vm.reconnect(context) },
                            )
                            CardGroup(modifier = Modifier.padding(top = 8.dp)) {
                                switchItem(
                                    checked = githubMcpEnabled,
                                    onCheckedChange = vm::setGitHubMcpEnabled,
                                    headlineContent = { Text("官方 GitHub MCP") },
                                    supportingContent = {
                                        Text("复用上方账号，密钥只在连接时从 Keystore 凭证仓注入")
                                    },
                                )
                            }
                        }

                        item("repository-form") {
                            SectionTitle("受控 GitHub 工作区")
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    OutlinedTextField(
                                        value = owner,
                                        onValueChange = { owner = it },
                                        label = { Text("Owner") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = repository,
                                        onValueChange = { repository = it },
                                        label = { Text("仓库") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = pathPrefix,
                                        onValueChange = { pathPrefix = it },
                                        label = { Text("限定目录（可空）") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    if (workspaces.isNotEmpty()) {
                                        Text("关联工作区", style = MaterialTheme.typography.labelLarge)
                                        androidx.compose.foundation.layout.FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            workspaces.forEach { workspace ->
                                                FilterChip(
                                                    selected = workspaceId == workspace.id,
                                                    onClick = {
                                                        workspaceId =
                                                            if (workspaceId == workspace.id) null else workspace.id
                                                    },
                                                    label = { Text(workspace.name) },
                                                )
                                            }
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            vm.addRepository(
                                                owner,
                                                repository,
                                                pathPrefix.takeIf(String::isNotBlank),
                                                workspaceId,
                                            )
                                            repository = ""
                                            pathPrefix = ""
                                            workspaceId = null
                                        },
                                        enabled = status is GitHubAccountStatus.Connected,
                                    ) {
                                        Icon(
                                            HugeIcons.Link01,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text("加入受控仓库", modifier = Modifier.padding(start = 8.dp))
                                    }
                                }
                            }
                        }

                        items(bindings, key = { "binding:${it.id}" }) { binding ->
                            RepositoryBindingCard(binding, grants, workspaces, vm)
                        }

                        if (previewText != null) {
                            item("workspace-preview") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.extraLarge,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                ) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(previewTitle.orEmpty(), style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            previewText.orEmpty().take(12_000),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    DaddyHomeTab.PERMISSIONS -> {
                        item("capabilities") {
                            SectionTitle("Daddy 能力授权")
                            Text(
                                "全局 $globalCount / ${sectors.size} 项已授权。仓库单独授权在连接中管理。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                            CardGroup {
                                GENERAL_CAPABILITIES.forEach { capability ->
                                    switchItem(
                                        checked = sectors[capability.ordinal].active,
                                        onCheckedChange = { vm.setCapability(capability, it) },
                                        headlineContent = { Text(capability.label) },
                                        supportingContent = { Text(capability.description) },
                                    )
                                }
                            }
                        }

                        item("vault-status") {
                            SectionTitle("Private Vault")
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TextButton(onClick = { navController.navigate(Screen.SettingModelRouting) }) {
                                        Text("私库专用模型与连接测试")
                                    }
                                    val read = sectors[DaddyCapability.PRIVATE_VAULT_READ.ordinal].active
                                    val organize = sectors[DaddyCapability.PRIVATE_VAULT_ORGANIZE.ordinal].active
                                    val append = sectors[DaddyCapability.PRIVATE_VAULT_APPEND.ordinal].active
                                    Text(
                                        if (read || organize || append) "受保护能力已授权" else "受保护能力未授权",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        "阅读 ${if (read) "开" else "关"} · 整理 ${if (organize) "开" else "关"}" +
                                            " · 追加 ${if (append) "开" else "关"}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Text(
                                        "storage link · " + if (vaultTargetBound) "已绑定" else "未绑定",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Text(
                                        "星核只显示授权/存储高层状态；正文仍只在 ProtectedVaultReader / Vault Tool 内出现。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    currentAssistant?.let { actor ->
                                        CardGroup {
                                            switchItem(
                                                checked = grants.isActive(
                                                    DaddyCapability.PRIVATE_VAULT_APPEND,
                                                    me.rerere.rikkahub.data.vault.JOURNAL_SCOPE,
                                                    actor.id.toString(),
                                                ),
                                                onCheckedChange = { vm.setJournalConsent(actor.id, it) },
                                                headlineContent = { Text("始终允许此助手写自己的私密日记") },
                                                supportingContent = {
                                                    Text("${actor.name.ifBlank { "Aire" }} · 只允许新增日记，可随时关闭。保险箱解锁独立生效。")
                                                },
                                            )
                                        }
                                    }
                                    OutlinedButton(onClick = { navController.switchHabitatRoom(Screen.Habitat) }) {
                                        Text("去栖所保险箱")
                                    }
                                }
                            }
                        }

                        if (audit.isNotEmpty()) {
                            item("audit-title") { SectionTitle("最近审计") }
                            items(audit.take(20), key = { "audit:${it.id}" }) { event ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            "${auditActionLabel(event.action)} · ${auditResultLabel(event.result)}",
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            listOfNotNull(
                                                "actor=" + event.actorId,
                                                event.capability?.let(::auditCapabilityLabel),
                                                "source=" + event.executionSource,
                                                event.targetRef?.let { "target=" + it },
                                                event.sourceRef?.let { "ref=" + it },
                                            ).joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(formatTime(event.occurredAt), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GitHubAccountCard(
    status: GitHubAccountStatus,
    onLogin: () -> Unit,
    onCancel: () -> Unit,
    onLogout: () -> Unit,
    onReconnect: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CardGroupIcon(HugeIcons.Github)
                Column(Modifier.weight(1f)) {
                    Text(accountTitle(status), style = MaterialTheme.typography.titleMedium)
                    Text(
                        accountDescription(status),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (status is GitHubAccountStatus.Loading || status is GitHubAccountStatus.Authorizing) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
            when (status) {
                GitHubAccountStatus.Disconnected,
                is GitHubAccountStatus.Failed,
                -> Button(onClick = onLogin) { Text("连接 GitHub") }
                GitHubAccountStatus.Authorizing,
                is GitHubAccountStatus.DeviceCode,
                -> OutlinedButton(onClick = onCancel) { Text("取消登录") }
                is GitHubAccountStatus.Connected -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onReconnect) { Text("重新连接") }
                    TextButton(onClick = onLogout) { Text("退出") }
                }
                is GitHubAccountStatus.Unavailable,
                GitHubAccountStatus.Loading,
                -> Unit
            }
        }
    }
}

@Composable
private fun RepositoryBindingCard(
    binding: GitHubRepositoryBindingEntity,
    grants: List<ActorCapabilityGrantEntity>,
    workspaces: List<WorkspaceEntity>,
    vm: DaddyHomeVM,
) {
    val scope = "${binding.owner}/${binding.repository}"
    var remotePath by remember(binding.id) { mutableStateOf("") }
    var destinationPath by remember(binding.id) { mutableStateOf("") }
    var command by remember(binding.id) { mutableStateOf("") }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(HugeIcons.Database02, contentDescription = null)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(scope, style = MaterialTheme.typography.titleMedium)
                    Text(
                        listOfNotNull(
                            binding.defaultBranch,
                            binding.pathPrefix?.let { "目录 $it" },
                            binding.workspaceId?.let { id -> workspaces.find { it.id == id }?.name ?: "工作区 $id" },
                        ).joinToString(" · ")
                            .ifBlank { "等待首次核对" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { vm.removeRepository(binding) }) { Text("移除") }
            }
            REPOSITORY_CAPABILITIES.forEach { capability ->
                val enabled = grants.isActive(capability, "REPOSITORY", scope)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(capability.label)
                        Text(capability.description, style = MaterialTheme.typography.bodySmall)
                    }
                    androidx.compose.material3.Switch(
                        checked = enabled,
                        onCheckedChange = { vm.setRepositoryCapability(binding, capability, it) },
                    )
                }
            }
            OutlinedButton(
                onClick = { vm.inspectRepository(binding) },
                enabled = grants.isActive(DaddyCapability.GITHUB_REPOSITORY_READ, "REPOSITORY", scope) ||
                    grants.isActive(DaddyCapability.GITHUB_REPOSITORY_READ),
            ) { Text("核对仓库状态") }
            OutlinedTextField(
                value = remotePath,
                onValueChange = { remotePath = it },
                label = { Text("仓库文件路径") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.readFile(binding, remotePath) },
                    enabled = remotePath.isNotBlank(),
                ) { Text("读取") }
                OutlinedButton(
                    onClick = { vm.copyFile(binding, remotePath, destinationPath.ifBlank { remotePath }) },
                    enabled = remotePath.isNotBlank() && binding.workspaceId != null,
                ) { Text("搬到工作区") }
            }
            if (binding.workspaceId != null) {
                OutlinedTextField(
                    value = destinationPath,
                    onValueChange = { destinationPath = it },
                    label = { Text("工作区目标路径（默认同名）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    label = { Text("调试命令") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { vm.runCommand(binding, command) },
                    enabled = command.isNotBlank(),
                ) { Text("在受控工作区运行") }
            }
        }
    }
}

@Composable
fun ActivityJournalPage(vm: ActivityJournalVM = koinViewModel()) {
    val navController = LocalNavController.current
    val period by vm.period.collectAsStateWithLifecycle()
    val anchor by vm.anchor.collectAsStateWithLifecycle()
    val activities by vm.activities.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val runtimeFacts = koinInject<RuntimeFactStore>()
    val runtimeTasks by produceState(
        initialValue = emptyList<RuntimeTaskCostSummary>(),
        key1 = period,
        key2 = anchor,
    ) {
        val range = activityRange(period, anchor)
        value = runtimeFacts.recentTaskCostSummaries(range.fromInclusive, limit = 50)
            .filter { it.startedAt < range.toExclusive }
    }
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Daddy 的活动") },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        FadingColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("period") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActivityPeriod.entries.forEach { value ->
                        FilterChip(
                            selected = period == value,
                            onClick = { vm.selectPeriod(value) },
                            label = { Text(value.label) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = { vm.move(-1) }) {
                        Icon(HugeIcons.ArrowLeft01, contentDescription = null)
                        Text("上一期")
                    }
                    Text(anchor.toString(), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { vm.move(1) }) {
                        Text("下一期")
                        Icon(HugeIcons.ArrowRight01, contentDescription = null)
                    }
                }
            }
            item("summary") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            formatDuration(summary?.activeDurationMs ?: 0),
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Text("有效活动 · ${summary?.activityCount ?: 0} 项")
                        Text(
                            "上一期 ${formatDuration(summary?.previousActiveDurationMs ?: 0)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                        )
                    }
                }
            }
            summary?.categories?.forEach { category ->
                item("category:${category.category}") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(category.category.label, modifier = Modifier.weight(1f))
                            Text("${formatDuration(category.activeDurationMs)} · ${category.activityCount} 项")
                        }
                    }
                }
            }
            if (activities.isEmpty()) {
                item("empty") {
                    Text("这一期还没有活动记录。等待、轮询和瞬时动作不会伪装成有效时长。")
                }
            } else {
                items(activities, key = { it.id }) { activity ->
                    ActivityRow(activity) { navController.navigate(Screen.ActivityDetail(activity.id)) }
                }
            }
            if (runtimeTasks.isNotEmpty()) {
                item("runtimeTaskHeader") {
                    Text("模型调用任务", style = MaterialTheme.typography.titleMedium)
                }
                items(runtimeTasks, key = { "runtime:${it.taskId}" }) { task ->
                    Surface(
                        onClick = { navController.navigate(Screen.RuntimeTaskCost(task.taskId)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Row(
                            Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(task.operation, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${task.attemptCount} 次模型调用 · " +
                                        (task.totalUsage?.let { "${it.promptTokens + it.completionTokens} tok" }
                                            ?: "无 Token 记录"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(HugeIcons.ArrowRight01, contentDescription = null)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityRow(activity: ActivityJournalEntity, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(activity.title, fontWeight = FontWeight.SemiBold)
                Text(
                    "${activity.categoryLabel} · ${activity.result} · ${formatDuration(
                        activity.activeDurationMs ?: 0
                    )}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                activity.summary?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            Icon(HugeIcons.ArrowRight01, contentDescription = null)
        }
    }
}

@Composable
fun ActivityDetailPage(activityId: String) {
    val vm: ActivityDetailVM = koinViewModel { parametersOf(activityId) }
    val activity by vm.activity.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("活动详情") },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        val value = activity
        if (value == null) {
            Column(Modifier.padding(innerPadding).padding(24.dp)) { Text("活动记录不存在") }
        } else {
            FadingColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = innerPadding + PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { DetailCard("活动", value.title) }
                item { DetailCard("类别", value.categoryLabel) }
                item {
                    DetailCard(
                        "时间",
                        "${formatTime(value.startedAt)} — ${value.endedAt?.let(::formatTime) ?: "进行中"}"
                    )
                }
                item { DetailCard("有效时长", formatDuration(value.activeDurationMs ?: 0)) }
                item { DetailCard("后台等待", formatDuration(value.waitingDurationMs)) }
                item { DetailCard("执行来源", value.executionSource) }
                value.executionAccountRef?.let { item { DetailCard("执行账号", it) } }
                value.executionOrganizationRef?.let { item { DetailCard("执行组织", it) } }
                value.billingSource?.let { item { DetailCard("计费来源", it) } }
                item { DetailCard("工具", value.toolNamesJson ?: "未记录") }
                item { DetailCard("结果", value.result) }
                value.summary?.let { item { DetailCard("摘要", it) } }
                value.failureReason?.let { item { DetailCard("失败原因", it) } }
                value.outputRefsJson?.let { item { DetailCard("产出", it) } }
                value.relatedRef?.let { related ->
                    item { DetailCard("关联", "${value.relatedKind.orEmpty()} · $related") }
                    val runtimeTaskId = when {
                        value.relatedKind.equals("RUNTIME_TASK", ignoreCase = true) -> related.removePrefix("task:")
                        related.startsWith("task:") -> related.removePrefix("task:")
                        else -> null
                    }
                    runtimeTaskId?.takeIf(String::isNotBlank)?.let { taskId ->
                        item {
                            Button(onClick = { navController.navigate(Screen.RuntimeTaskCost(taskId)) }) {
                                Text("查看任务费用详情")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailCard(label: String, value: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(value)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
}

internal fun capabilitySnapshot(grants: List<ActorCapabilityGrantEntity>, now: Long): List<CapabilitySector> =
    DaddyCapability.entries.map { capability ->
        CapabilitySector(
            label = capability.label,
            active = grants.isActive(capability, now = now),
            risky = capability == DaddyCapability.GITHUB_DIRECT_MAIN || capability == DaddyCapability.ARCHIVE_PURGE,
        )
    }

private fun List<ActorCapabilityGrantEntity>.isActive(
    capability: DaddyCapability,
    scopeType: String = "GLOBAL",
    scopeValue: String = "*",
    now: Long = System.currentTimeMillis(),
): Boolean {
    return any {
        it.capability == capability.name && it.scopeType == scopeType && it.scopeValue == scopeValue &&
            it.revokedAt == null && (it.expiresAt == null || it.expiresAt > now)
    }
}

private fun accountTitle(status: GitHubAccountStatus): String = when (status) {
    GitHubAccountStatus.Loading -> "正在读取账号"
    GitHubAccountStatus.Disconnected -> "尚未连接 GitHub"
    GitHubAccountStatus.Authorizing -> "正在申请设备码"
    is GitHubAccountStatus.DeviceCode -> "设备码 ${status.userCode}"
    is GitHubAccountStatus.Connected -> status.displayName ?: status.login
    is GitHubAccountStatus.Unavailable -> "OAuth App 尚未配置"
    is GitHubAccountStatus.Failed -> "连接失败"
}

private fun accountDescription(status: GitHubAccountStatus): String = when (status) {
    GitHubAccountStatus.Loading -> "凭证只从 no-backup 加密仓读取"
    GitHubAccountStatus.Disconnected -> "连接后才能加入受控仓库"
    GitHubAccountStatus.Authorizing -> "稍候"
    is GitHubAccountStatus.DeviceCode -> "浏览器已打开：${status.verificationUrl}"
    is GitHubAccountStatus.Connected -> "@${status.login} · ${status.grantedScopes.sorted().joinToString(" ")}"
    is GitHubAccountStatus.Unavailable -> status.reason
    is GitHubAccountStatus.Failed -> status.message
}

private val ActivityPeriod.label: String
    get() = when (this) {
        ActivityPeriod.DAY -> "日"
        ActivityPeriod.WEEK -> "周"
        ActivityPeriod.MONTH -> "月"
    }

private val ActivityJournalEntity.categoryLabel: String
    get() = runCatching { ActivityCategory.valueOf(category).label }.getOrDefault(category)

private fun formatDuration(durationMs: Long): String {
    val totalMinutes = (durationMs.coerceAtLeast(0) / 60_000.0).roundToInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}小时${minutes}分" else "${minutes}分钟"
}

private fun formatTime(epochMillis: Long): String = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    .withZone(ZoneId.systemDefault())
    .format(Instant.ofEpochMilli(epochMillis))

private val GENERAL_CAPABILITIES = DaddyCapability.entries.filterNot {
    it in setOf(
        DaddyCapability.GITHUB_REPOSITORY_READ,
        DaddyCapability.GITHUB_REPOSITORY_WRITE,
        DaddyCapability.GITHUB_DIRECT_MAIN,
    )
}

private val REPOSITORY_CAPABILITIES = listOf(
    DaddyCapability.GITHUB_REPOSITORY_READ,
    DaddyCapability.GITHUB_REPOSITORY_WRITE,
    DaddyCapability.BUILD_AND_PR,
    DaddyCapability.GITHUB_DIRECT_MAIN,
)

internal fun auditActionLabel(action: String): String = when (action) {
    "PRIVATE_VAULT_READ" -> "阅读私密记录"
    "GRANT" -> "授予权限"
    "REVOKE" -> "撤回权限"
    "BIND_REPOSITORY" -> "加入受控仓库"
    "UNBIND_REPOSITORY" -> "移除受控仓库"
    "GITHUB_REPOSITORY_INSPECT" -> "核对 GitHub 仓库"
    "GITHUB_FILE_READ" -> "读取 GitHub 文件"
    "GITHUB_FILE_WRITE" -> "写入 GitHub 文件"
    "GITHUB_FILE_COPY_TO_WORKSPACE" -> "搬运文件到工作区"
    "WORKSPACE_COMMAND" -> "执行工作区命令"
    else -> if (action.startsWith("GITHUB_MCP_")) {
        "GitHub MCP · ${auditToolLabel(action.removePrefix("GITHUB_MCP_"))}"
    } else {
        action.replace('_', ' ')
    }
}

internal fun auditResultLabel(result: String): String = when (result) {
    "SUCCEEDED" -> "成功"
    "FAILED" -> "失败"
    "DENIED" -> "已拒绝"
    "CANCELLED" -> "已取消"
    "NO_OP" -> "无需变更"
    "RUNNING" -> "执行中"
    else -> result.replace('_', ' ')
}

internal fun auditCapabilityLabel(capability: String): String =
    DaddyCapability.entries.firstOrNull { it.name == capability }?.label ?: capability.replace('_', ' ')

private fun auditToolLabel(tool: String): String = when (tool) {
    "GET_FILE_CONTENTS", "GET_CONTENTS" -> "读取文件"
    "CREATE_OR_UPDATE_FILE" -> "创建或更新文件"
    "PUSH_FILES" -> "推送文件"
    "CREATE_BRANCH" -> "创建分支"
    "CREATE_PULL_REQUEST" -> "创建 PR"
    "GET_PULL_REQUEST", "PULL_REQUEST_READ" -> "读取 PR"
    "LIST_PULL_REQUESTS" -> "列出 PR"
    "SEARCH_CODE" -> "搜索代码"
    "SEARCH_REPOSITORIES" -> "搜索仓库"
    else -> tool.lowercase().replace('_', ' ')
}
