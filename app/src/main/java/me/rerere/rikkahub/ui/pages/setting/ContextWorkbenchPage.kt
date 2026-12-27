package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.components.ui.SettingInfo
import me.rerere.hugeicons.stroke.Layers01
import me.rerere.rikkahub.data.datastore.promptView
import me.rerere.rikkahub.data.datastore.saveContextFor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.afterPresetEdit
import me.rerere.rikkahub.data.ai.editPreset
import me.rerere.rikkahub.data.ai.presetDocument
import me.rerere.rikkahub.data.ai.saveControlsAsPreset
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.navigationBarsPadding
import me.rerere.rikkahub.data.ai.previewSlots
import me.rerere.rikkahub.data.ai.applySlotEdits
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.model.ProjectContext
import me.rerere.rikkahub.data.ai.ContextPreview
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.runtime.RuntimeFactStore
import me.rerere.rikkahub.ui.hooks.readStringPreference
import org.koin.compose.koinInject
import kotlin.uuid.Uuid
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.DragDropHorizontal
import me.rerere.hugeicons.stroke.Refresh
import me.rerere.rikkahub.data.ai.ContextActivationCondition
import me.rerere.rikkahub.data.ai.ContextActivationKind
import me.rerere.rikkahub.data.ai.ContextCachePolicy
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.ContextInsertionPoint
import me.rerere.rikkahub.data.ai.ContextSlot
import me.rerere.rikkahub.data.ai.ContextSlotManager
import me.rerere.rikkahub.data.ai.ContextSlotRole
import me.rerere.rikkahub.data.ai.ContextSlotScope
import me.rerere.rikkahub.data.ai.ContextSlotSourceType
import me.rerere.rikkahub.data.ai.changed
import me.rerere.rikkahub.data.ai.removeEditableSlot
import me.rerere.rikkahub.data.ai.rollbackLast
import me.rerere.rikkahub.data.ai.withRequiredDefaults
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.datastore.getCurrentChatModel
import me.rerere.rikkahub.data.ai.toContextInsertionPoint
import me.rerere.rikkahub.data.ai.toContextSlotRole
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.LiftReorderList
import me.rerere.rikkahub.ui.components.ui.liftedCardBorder
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.theme.CustomColors
import org.koin.androidx.compose.koinViewModel

@Composable
fun ContextWorkbenchPage(vm: SettingVM = koinViewModel(), activeChat: String? = null, forAssistant: Uuid? = null) {
    val raw by vm.settings.collectAsStateWithLifecycle()
    if (raw.init || (forAssistant != null && raw.assistants.none { it.id == forAssistant })) return
    val settings = remember(raw, forAssistant) { if (forAssistant == null) raw else raw.promptView(forAssistant) }
    fun applyContext(live: Settings, next: ContextConfiguration): Settings =
        if (forAssistant == null) live.copy(contextConfiguration = next) else live.saveContextFor(forAssistant, next)
    fun currentConfig(live: Settings) = if (forAssistant == null) live.contextConfiguration
        else live.promptView(forAssistant).contextConfiguration
    val context = LocalContext.current
    val conversations = koinInject<ConversationRepository>()
    val facts = koinInject<RuntimeFactStore>()
    val owner = settings.assistantId
    var preview by remember(owner, activeChat) { mutableStateOf(ContextPreview()) }
    var refresh by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { refresh++ }
    LaunchedEffect(owner, activeChat, refresh) {
        val choices = listOfNotNull(activeChat, context.readStringPreference("lastConversationId"),
            context.readStringPreference("infoset.primaryConversationIdV2.$owner")).distinct()
        val id = choices.mapNotNull { runCatching { Uuid.parse(it) }.getOrNull() }
            .firstOrNull { conversations.belongsToAssistant(it, owner) }
        if (id == null) {
            preview = ContextPreview()
            return@LaunchedEffect
        }
        conversations.observeProjectContext(id, owner).collectLatest { project ->
            preview = ContextPreview(id, project, facts.latestChatProjection(id, owner))
        }
    }
    var draft by remember { mutableStateOf(settings.contextConfiguration.withRequiredDefaults()) }
    var selectedSlotId by remember(owner, activeChat) { mutableStateOf<String?>(null) }
    var projectRouting by remember(owner, activeChat) { mutableStateOf(false) }
    var showNewSlot by remember { mutableStateOf(false) }
    var showPreset by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }
    val toaster = me.rerere.rikkahub.ui.context.LocalToaster.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    LaunchedEffect(settings.init, settings.contextConfiguration.version, settings.modeInjections, settings.lorebooks) {
        val loaded = settings.contextConfiguration.withMaterializedLegacySlots(settings)
        draft = draft.afterPresetEdit(loaded)
    }

    val scope = rememberCoroutineScope()
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val file = vm.pendingPresetExport
        vm.pendingPresetExport = null
        if (uri != null && file != null) {
            val resolver = context.applicationContext.contentResolver
            scope.launch {
                val outcome = try {
                    withContext(Dispatchers.IO) {
                        checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use {
                            file.writeTo(it)
                        }
                    }
                    "已导出 Markdown"
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    "文件写入失败，请重新选择保存位置"
                }
                toaster.show(outcome)
            }
        } else if (uri != null) {
            toaster.show("导出已中断，请重新选择预设")
        }
    }

    fun exportPreset(id: String) {
        val snapshot = draft
        scope.launch {
            try {
                val file = withContext(Dispatchers.Default) {
                    snapshot.presetDocument(id, snapshot.version)
                }
                if (vm.pendingPresetExport == null) {
                    vm.pendingPresetExport = file
                    documentPicker.launch(file.fileName)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: me.rerere.rikkahub.data.ai.PresetProblem) {
                toaster.show(if (problem.code == "CREDENTIAL_IN_PRESET")
                    "预设里可能含有密钥或凭据，已停止导出" else "预设已变化，请重新选择")
            } catch (_: Exception) {
                vm.pendingPresetExport = null
                toaster.show("未能打开文件保存窗口")
            }
        }
    }

    val displayed = remember(draft, forAssistant) { draft.previewSlots().filter {
        forAssistant == null || it.id != me.rerere.rikkahub.data.ai.PERMISSION_SLOT
    } }
    var saving by remember { mutableStateOf(false) }
    val canSave = !saving && !settings.init
    fun managePreset(id: String, name: String?) {
        if (!canSave) return
        val version = draft.version
        saving = true
        vm.updateConfirmed({ live ->
            applyContext(live, currentConfig(live).editPreset(id, version, "user", name))
        }) { ok ->
            saving = false
            val outcome = when {
                !ok -> "预设未保存，请核对最新配置"
                name == null -> "已删除预设，可恢复上一版"
                else -> "预设已重命名"
            }
            toaster.show(outcome)
        }
    }

    fun persist(reason: String, source: String = "context_workbench", undo: Boolean = false) {
        if (!canSave) return
        val snapshot = draft
        saving = true
        vm.updateConfirmed({ live ->
            val current = currentConfig(live)
            check(current.version == snapshot.version) { "上下文配置已变动" }
            val next = if (undo) current.rollbackLast() else current.changed(
                actor = "user", reason = reason, source = source, preset = snapshot.activePresetId,
            ) { snapshot.copy(history = current.history, version = current.version) }
            applyContext(live, next)
        }) { ok ->
            saving = false
            val outcome = when {
                !ok -> "未确认写入，请核对当前配置后重试"
                undo -> "已恢复上一版"
                source == "context_preset" -> "预设已保存并启用"
                else -> "已保存，下一轮生效"
            }
            toaster.show(outcome)
        }
    }

    selectedSlotId?.let { id ->
        val slot = displayed.find { it.id == id }
        if (slot != null && slot.sourceType != ContextSlotSourceType.CURRENT_USER_MESSAGE &&
            (slot.sourceType != ContextSlotSourceType.PROJECT_CONTEXT || projectRouting)) {
            androidx.activity.compose.BackHandler { selectedSlotId = null }
            ContextSlotEditor(
                original = slot,
                actualContent = slot.displayContent(settings, preview),
                preview = preview,
                settings = settings,
                onDismiss = { selectedSlotId = null },
                onSave = { edited ->
                    draft =
                        draft.updateSlot(id) {
                            edited.copy(updatedAt = System.currentTimeMillis(), version =
                                it.version + 1)
                        }
                    selectedSlotId = null
                },
                onDelete = if (slot.managedBy == ContextSlotManager.SYSTEM || slot.locked) {
                    null
                } else {
                    {
                        draft = draft.removeEditableSlot(id)
                        selectedSlotId = null
                    }
                },
            )
            return
        }
    }

    var reloadAsked by remember { mutableStateOf(false) }
    @Composable
    fun ContextControls() {
        FilterChip(selected = draft.minimalMode, enabled = canSave,
            onClick = { draft = draft.copy(minimalMode = !draft.minimalMode) },
            label = { Text(if (draft.minimalMode) "最小上下文 · 开" else "最小上下文") })
        SettingInfo("编排详情") {
            Text(if (forAssistant == null) "叙说共用编排" else "仅用于此助手，未单独保存时沿用共用编排")
            Text("第 ${draft.version} 版 · 重载 ${draft.reloadGeneration} 次")
            Text("最小上下文保留本轮消息。保存后用于下一轮。下方刷新只读取会话和请求快照。")
        }
    }
    var resetAsked by remember { mutableStateOf(false) }
    if (resetAsked) SoftwareAlertDialog(
        onDismissRequest = { resetAsked = false },
        title = { Text("恢复默认编排？") },
        text = { Text("仅替换当前草稿的插槽和顺序。已保存的预设与历史会保留，点保存后生效。") },
        confirmButton = { TextButton({
            resetAsked = false
            draft = draft.copy(slots = ContextConfiguration().slots, minimalMode = false, activePresetId = null)
        }) { Text("恢复默认") } },
        dismissButton = { TextButton({ resetAsked = false }) { Text("取消") } })
    if (reloadAsked) me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
        onDismissRequest = { reloadAsked = false },
        title = { Text("重新装配上下文？") },
        text = { Text("保存本页改动，下一轮强制重新装配上下文。") },
        confirmButton = { TextButton(enabled = canSave, onClick = {
            reloadAsked = false
            draft = draft.copy(reloadGeneration = draft.reloadGeneration + 1)
            persist("强制重新装配上下文", "force_reload")
        }) { Text("保存并重装") } },
        dismissButton = { TextButton({ reloadAsked = false }) { Text("取消") } },
    )
    Scaffold(
        modifier = if (forAssistant == null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        topBar = {
            if (forAssistant == null) LargeFlexibleTopAppBar(
                title = { Text("上下文编排", maxLines = 1) },
                navigationIcon = { BackButton() },
                actions = { ContextControls() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = .96f)) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(
                            onClick = { persist("恢复上一版", undo = true) },
                            enabled = canSave && settings.contextConfiguration.history.isNotEmpty(),
                        ) { Text("恢复上一版") }
                        Button(
                            onClick = { persist("保存 Context Slots") },
                            enabled = canSave,
                            modifier = Modifier.testTag("context.save"),
                        ) { Text(if (saving) "保存中…" else "保存并用于下一轮") }
                    }
                }
            }
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        ContextSlotList(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("context.workbench"),
            slots = displayed,
            gestureKey = draft.version to draft.activePresetId,
            canSort = canSave,
            displayContent = { it.displayContent(settings, preview) },
            report = { preview.report(it) },
            onToggle = { slot, enabled ->
                if (!slot.locked) {
                    draft = draft.updateSlot(slot.id) {
                        it.copy(enabled = enabled, updatedAt = System.currentTimeMillis())
                    }
                }
            },
            onEdit = { slot ->
                projectRouting = false
                selectedSlotId = slot.id
            },
            onDrop = { id, target ->
                val next = draft.moveSlot(id, target)
                if (next === draft) toaster.show("此处没有可用序号，已保留原顺序")
                else draft = next
            },
        ) {
            item {
                if (forAssistant != null) Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { ContextControls() }
                }
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("上下文预设", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            IconButton(onClick = { reloadAsked = true }, enabled = canSave) {
                                val ink = MaterialTheme.colorScheme.onSurface
                                androidx.compose.foundation.Canvas(Modifier.size(24.dp).semantics { contentDescription = "重新装配上下文" }) {
                                    fun line(x: Float, y: Float, u: Float, v: Float, width: Float = 1.65f) {
                                        val k = size.width / 24f
                                        drawLine(ink, androidx.compose.ui.geometry.Offset(x*k,y*k),
                                            androidx.compose.ui.geometry.Offset(u*k,v*k), width*k, androidx.compose.ui.graphics.StrokeCap.Round)
                                    }
                                    line(3f,20f,13f,8f,2.5f)
                                    line(7f,5f,11f,3f); line(11f,3f,18f,9f,3f)
                                    line(16f,11f,20f,7f,2f); line(16f,15f,22f,15f)
                                    line(19f,15f,19f,22f)
                                }
                            }
                            TextButton({ resetAsked = true }, enabled = canSave) { Text("恢复默认") }
                        TextButton(onClick = { showPreset = true }, enabled = canSave && draft.presets.size < 100) {
                            Text(if (draft.presets.size >= 100) "已满 100 项" else "另存为")
                        }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = draft.activePresetId == null,
                                enabled = canSave,
                                onClick = { draft = draft.copy(activePresetId = null) },
                                label = { Text("当前配置") },
                            )
                            draft.presets.forEach { preset ->
                                key(preset.id) {
                                    ContextPresetChip(
                                        preset = preset,
                                        active = draft.activePresetId == preset.id,
                                        enabled = canSave,
                                        version = draft.version,
                                        onSelect = { draft = draft.copy(activePresetId = preset.id) },
                                        onRename = { managePreset(preset.id, it) },
                                        onExport = { exportPreset(preset.id) },
                                        onDelete = { managePreset(preset.id, null) },
                                    )
                                }
                            }
                        }

                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("发送顺序", style = MaterialTheme.typography.titleMedium)
                        Text(preview.conversation?.let { "会话 ${it.toString().take(8)} · 上次 CHAT 为请求投影" }
                            ?: "上次 CHAT 为请求投影", style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { refresh++ }) {
                        Icon(HugeIcons.Refresh, contentDescription = "刷新会话与请求快照")
                    }
                    IconButton(onClick = { showNewSlot = true }) {
                        Icon(HugeIcons.Add01, contentDescription = "新建 Prompt Slot")
                    }
                }
            }
        }
    }

    selectedSlotId?.let { id ->
        val slot = displayed.find { it.id == id }
        if (slot?.sourceType == ContextSlotSourceType.PROJECT_CONTEXT && !projectRouting) {
            ProjectContextPanel(slot, preview, owner, close = { selectedSlotId = null },
                configure = { projectRouting = true },
                saved = {
                    selectedSlotId = null
                    refresh++
                    toaster.show("项目已保存，下次 CHAT 生效")
                })
        } else if (slot?.sourceType == ContextSlotSourceType.CURRENT_USER_MESSAGE) {
            SoftwareAlertDialog(
                onDismissRequest = { selectedSlotId = null },
                title = { Text("本轮用户消息") },
                text = { Text("每次发送时，叙说会把你刚发的消息以 user 角色放入对话。此项始终启用，最小上下文也会保留。可在回复的消息详情中查看本轮 token 估算。\n\n${preview.report(slot, details = true)}") },
                confirmButton = { TextButton(onClick = { selectedSlotId = null }) { Text("知道了") } },
            )
        }
    }

    if (showNewSlot) {
        NewContextSlotDialog(
            onDismiss = { showNewSlot = false },
            onCreate = { name, content ->
                val now = System.currentTimeMillis()
                draft = draft.copy(
                    slots = draft.slots + ContextSlot(
                        name = name.ifBlank { "自定义 Prompt" },
                        content = content,
                        order = (draft.slots.maxOfOrNull(ContextSlot::order) ?: 100) + 10,
                        createdAt = now,
                        updatedAt = now,
                    )
                )
                showNewSlot = false
            },
        )
    }

    if (showPreset) {
        SoftwareAlertDialog(
            onDismissRequest = { showPreset = false },
            title = { Text("保存并启用预设") },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it.take(80) },
                    label = { Text("名称") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (draft.presets.size >= 100 || !canSave) return@TextButton
                    val saved = settings.contextConfiguration.withMaterializedLegacySlots(settings)
                    if (saved.version != draft.version) {
                        toaster.show("配置已变化，请重新核对预设")
                        return@TextButton
                    }
                    draft = draft.saveControlsAsPreset(saved, presetName.ifBlank { "未命名预设" })
                    persist("保存并启用上下文预设", "context_preset")
                    presetName = ""
                    showPreset = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showPreset = false }) { Text("取消") } },
        )
    }
}

@Composable
internal fun ContextSlotList(
    modifier: Modifier,
    slots: List<ContextSlot>,
    gestureKey: Any?,
    canSort: Boolean,
    displayContent: (ContextSlot) -> String,
    report: (ContextSlot) -> String,
    onToggle: (ContextSlot, Boolean) -> Unit,
    onEdit: (ContextSlot) -> Unit,
    onDrop: (String, String) -> Unit,
    header: LazyListScope.() -> Unit,
) {
    LiftReorderList(
        modifier = modifier,
        rows = remember(slots) { slots.sortedBy(ContextSlot::order) },
        rowKey = ContextSlot::id,
        gestureKey = gestureKey,
        canSort = canSort,
        canLift = { !it.locked },
        inset = 18.dp,
        topSpace = 2.dp,
        gap = 12.dp,
        trailingControl = DpSize(68.dp, 48.dp), // Switch plus the card's end padding.
        onDrop = { slot, target -> onDrop(slot.id, target) },
        row = { slot, lifted ->
            ContextSlotCard(
                slot = slot,
                displayContent = displayContent(slot),
                report = report(slot),
                lifted = lifted,
                onToggle = { onToggle(slot, it) },
                onEdit = { onEdit(slot) },
            )
        },
        header = header,
    )
}

@Composable
private fun ContextSlotCard(
    slot: ContextSlot,
    displayContent: String,
    report: String,
    lifted: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
) {
    val currentMessage = slot.sourceType == ContextSlotSourceType.CURRENT_USER_MESSAGE
    val press = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val tone by animateColorAsState(
        when {
            lifted -> colors.surfaceContainerHighest
            slot.enabled || slot.locked -> colors.surfaceContainer
            else -> colors.surfaceContainerLow
        },
        label = "Context slot",
    )
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).setPressFeedback(press),
        shape = MaterialTheme.shapes.extraLarge,
        color = tone,
        border = if (lifted) liftedCardBorder() else null,
        shadowElevation = if (lifted) 13.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().testTag("context.slot.${slot.id}")
                .clickable(interactionSource = press, indication = null, enabled = !lifted, onClick = onEdit)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (slot.locked) {
                Text("◈", style = MaterialTheme.typography.titleMedium)
            } else {
                Icon(
                    HugeIcons.DragDropHorizontal,
                    contentDescription = "长按拖动排序",
                    modifier = Modifier.size(20.dp),
                    tint = if (lifted) colors.primary else colors.onSurfaceVariant,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(if (currentMessage) "本轮用户消息" else slot.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (currentMessage) {
                        "user · 发送时计入本轮 token"
                    } else {
                        val position = if (slot.chronological) "对话原序" else slot.insertionPoint.label()
                        "#${slot.order} · $position · ${slot.boundRole ?: slot.role.name.lowercase()}" +
                            if (displayContent.isBlank()) "" else " · 约 ${estimateTokens(displayContent)} token"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    if (currentMessage) {
                        "来自叙说中本轮发送的内容"
                    } else if (slot.editable || displayContent.isNotBlank()) {
                        displayContent.take(120).ifBlank { "正文为空" }
                    } else {
                        "运行时生成 · 点按查看来源与预算"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                )
                if (slot.sourceType == ContextSlotSourceType.PROJECT_CONTEXT) {
                    Text("修改项目指令", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Text(report, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (currentMessage) {
                Text("始终启用", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            } else {
                SetGlassSwitch(
                    checked = slot.enabled || slot.locked,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("context.switch.${slot.id}"),
                    enabled = !slot.locked && !lifted
                )
            }
        }
    }
}

@Composable
private fun ProjectContextPanel(
    slot: ContextSlot,
    preview: ContextPreview,
    owner: Uuid,
    close: () -> Unit,
    configure: () -> Unit,
    saved: () -> Unit,
) {
    val chat = koinInject<me.rerere.rikkahub.service.ChatService>()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val id = preview.conversation
    val original = remember(owner, id) { preview.project }
    val base = original ?: ProjectContext()
    var draft by remember(owner, id) { mutableStateOf(base) }
    var refs by remember(owner, id) { mutableStateOf(base.activeDocumentRefs.joinToString("\n")) }
    var saving by remember(owner, id) { mutableStateOf(false) }
    var error by remember(owner, id) { mutableStateOf<String?>(null) }
    val changed = original != preview.project
    val pending = draft.copy(activeDocumentRefs = if (refs == base.activeDocumentRefs.joinToString("\n"))
        base.activeDocumentRefs else refs.lineSequence().filter { it.isNotBlank() }.distinct().toList())
    SoftwareAlertDialog(
        onDismissRequest = { if (!saving) close() },
        title = { Text("Project Context") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text("当前配置", style = MaterialTheme.typography.titleMedium)
                    Text(if (id == null) "请先打开当前助手的已保存会话" else
                        "绑定会话 · ${id.toString().take(8)} · 保存后从下次 CHAT 生效",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (id != null) {
                    item { OutlinedTextField(draft.projectId, { draft = draft.copy(projectId = it, adultFiction = draft.adultFiction && it == draft.projectId) },
                        Modifier.fillMaxWidth().testTag("project.id"), label = { Text("project_id") },
                        enabled = !saving, singleLine = true) }
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("成人虚构创作项目", Modifier.weight(1f))
                            SetGlassSwitch(checked = draft.adultFiction,
                                onCheckedChange = { draft = draft.copy(adultFiction = it) }, enabled = !saving)
                        }
                        Text("更改项目 ID 会清除此标记。Adult Fiction Mode 仍可独立触发许可。",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    item { OutlinedTextField(draft.instructions, { draft = draft.copy(instructions = it) },
                        Modifier.fillMaxWidth().testTag("project.instructions"),
                        label = { Text("Project Instructions") }, enabled = !saving, minLines = 4, maxLines = 10) }
                    item { OutlinedTextField(refs, { refs = it }, Modifier.fillMaxWidth(),
                        label = { Text("项目来源引用 · 每行一条") }, enabled = !saving, maxLines = 5) }
                    item { OutlinedTextField(draft.currentState, { draft = draft.copy(currentState = it) },
                        Modifier.fillMaxWidth(), label = { Text("当前状态") }, enabled = !saving, maxLines = 5) }
                    item { OutlinedTextField(draft.currentTask, { draft = draft.copy(currentTask = it) },
                        Modifier.fillMaxWidth(), label = { Text("当前任务") }, enabled = !saving, maxLines = 5) }
                    item { OutlinedTextField(draft.retrievalScope, { draft = draft.copy(retrievalScope = it) },
                        Modifier.fillMaxWidth(), label = { Text("检索范围") }, enabled = !saving, maxLines = 5) }
                }
                item {
                    TextButton(onClick = configure, enabled = !saving && pending == base) { Text("作用域与预算") }
                    Text("当前已保存 · 只读", style = MaterialTheme.typography.titleSmall)
                    Text(preview.projectText.ifBlank { "暂无项目内容" }, style = MaterialTheme.typography.bodySmall)
                }
                item {
                    Text("上次 CHAT 实际投影 · 只读", style = MaterialTheme.typography.titleSmall)
                    Text(preview.report(slot, details = true), Modifier.testTag("project.lastChat"),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Column {
                if (changed || error != null) Text(error ?: "配置已变动，请取消后重新打开", color = MaterialTheme.colorScheme.error)
                TextButton(enabled = id != null && !changed && !saving && pending != base,
                    modifier = Modifier.testTag("project.save"), onClick = {
                        if (id != null && !saving) {
                            saving = true
                            scope.launch {
                                try {
                                    chat.replaceProjectContext(id, owner, original, pending)
                                    saved()
                                } catch (cancel: kotlinx.coroutines.CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    error = "未能保存，请核对会话与当前配置后重试"
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    }) { Text(if (saving) "保存中" else "保存项目") }
            }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = close) { Text("取消") } },
    )
}

@Composable
private fun ContextSlotEditor(
    original: ContextSlot,
    actualContent: String,
    preview: ContextPreview,
    settings: Settings,
    onDismiss: () -> Unit,
    onSave: (ContextSlot) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var slot by remember(
        original
    ) { mutableStateOf(original.copy(content = if (original.editable) actualContent else original.content)) }
    var maxTokens by remember(original) { mutableStateOf(original.maxTokens?.toString().orEmpty()) }
    var tokenBudget by remember(original) { mutableStateOf(original.tokenBudget?.toString().orEmpty()) }
    var scopeKind by remember(original) { mutableStateOf(original.scope.kind()) }
    var scopeValue by remember(original) { mutableStateOf(original.scope.target().orEmpty()) }
    var activationValue by remember(original) { mutableStateOf(original.activationCondition.value.orEmpty()) }
    Scaffold(topBar = {
        LargeFlexibleTopAppBar(title = { Text(original.name) }, navigationIcon = {
            TextButton(onClick = onDismiss) { Text("返回") }
        })
    }, bottomBar = {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
            TextButton(onClick = onDismiss) { Text("取消") }
            TextButton(
                enabled = !scopeKind.needsTarget || scopeValue.isNotBlank(),
                onClick = {
                    onSave(
                        slot.copy(
                            maxTokens = maxTokens.toIntOrNull(),
                            tokenBudget = tokenBudget.toIntOrNull(),
                            scope = scopeKind.toScope(scopeValue),
                            activationCondition = slot.activationCondition.copy(
                                value = activationValue.ifBlank { null },
                            ),
                        )
                    )
                },
            ) { Text("应用") }

        }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    OutlinedTextField(
                        value = slot.name,
                        onValueChange = { slot = slot.copy(name = it.take(120)) },
                        label = { Text("名称") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (slot.editable || actualContent.isNotBlank()) item {
                    OutlinedTextField(
                        value = if (slot.editable) slot.content else actualContent,
                        onValueChange = { if (slot.editable) slot = slot.copy(content = it) },
                        label = { Text(if (slot.editable) "正文" else "当前来源 · 发送时按作用域和预算筛选") },
                        readOnly = !slot.editable,
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    if (original.sourceType == ContextSlotSourceType.ADULT_PERMISSION) {
                        Text(
                            "CHAT 仅限已标记的项目或已激活的 Adult Fiction Mode；" +
                                "开启此槽时，记忆提取与整理另获成人原文处理许可。"
                        )
                    }
                    Text(preview.report(original, details = true), style = MaterialTheme.typography.bodySmall)
                }
                item {
                    OutlinedTextField(
                        value = maxTokens,
                        onValueChange = { maxTokens = it.filter(Char::isDigit).take(7) },
                        label = { Text("最大 token（留空跟随总预算）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    OutlinedTextField(
                        value = tokenBudget,
                        onValueChange = { tokenBudget = it.filter(Char::isDigit).take(7) },
                        label = { Text("Layer 子预算（留空跟随总预算）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (!slot.chronological) item {
                    OutlinedButton(
                        onClick = {
                            val entries = ContextInsertionPoint.entries
                            slot = slot.copy(insertionPoint = entries[(slot.insertionPoint.ordinal + 1) % entries.size])
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("注入位置 · ${slot.insertionPoint.label()}") }
                }
                if (slot.boundRole != null) item {
                    Text("实际角色 · ${slot.boundRole}", style = MaterialTheme.typography.bodySmall)
                } else item {
                    OutlinedButton(
                        onClick = {
                            val entries = ContextSlotRole.entries
                            slot = slot.copy(role = entries[(slot.role.ordinal + 1) % entries.size])
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Role · ${slot.role.name.lowercase()}") }
                }
                item {
                    OutlinedButton(
                        onClick = {
                            val entries = SlotScopeKind.entries
                            scopeKind = entries[(scopeKind.ordinal + 1) % entries.size]
                            scopeValue = when (scopeKind) {
                                SlotScopeKind.CONVERSATION -> preview.conversation?.toString()
                                SlotScopeKind.PROJECT -> preview.project?.projectId
                                else -> scopeKind.defaultTarget(settings)
                            }.orEmpty()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("作用域 · ${scopeKind.label}") }
                }
                if (scopeKind.needsTarget) {
                    item {
                        OutlinedTextField(
                            value = scopeValue,
                            onValueChange = { scopeValue = it.take(200) },
                            label = { Text("作用域 Stable ID") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                item {
                    OutlinedButton(
                        onClick = {
                            val entries = ContextActivationKind.entries
                            val current = slot.activationCondition.kind
                            slot = slot.copy(
                                activationCondition = ContextActivationCondition(
                                    entries[(current.ordinal + 1) % entries.size],
                                    activationValue.ifBlank { null },
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("启用条件 · ${slot.activationCondition.kind.name.lowercase()}") }
                }
                if (slot.activationCondition.kind != ContextActivationKind.ALWAYS &&
                    slot.activationCondition.kind != ContextActivationKind.MEMORY_RECALL_HAPPENED
                ) {
                    item {
                        OutlinedTextField(
                            value = activationValue,
                            onValueChange = {
                                activationValue = it.take(200)
                                slot = slot.copy(
                                    activationCondition = slot.activationCondition.copy(value = it.ifBlank { null })
                                )
                            },
                            label = { Text("启用条件目标；留空表示当前值") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                item {
                    OutlinedButton(
                        onClick = {
                            val entries = listOf(ContextCachePolicy.FOLLOW_PROVIDER, ContextCachePolicy.NO_CACHE,
                                ContextCachePolicy.TTL_30M, ContextCachePolicy.TTL_12H)
                            val index = entries.indexOf(slot.cachePolicy).takeIf { it >= 0 } ?: 2
                            slot = slot.copy(cachePolicy = entries[(index + 1) % entries.size])
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("缓存 · " + when (slot.cachePolicy) {
                            ContextCachePolicy.FOLLOW_PROVIDER -> "自动"
                            ContextCachePolicy.NO_CACHE -> "不主动写入"
                            ContextCachePolicy.CACHEABLE, ContextCachePolicy.TTL_30M -> "30 分钟"
                            ContextCachePolicy.TTL_12H -> "12 小时"
                        })
                    }
                    Text("仅官方 API Key 的支持模型生效。全自动时沿用服务商默认；选择分段后，自动插槽使用 30 分钟，12 小时需明确指定。临时内容停止写入，长时效断点须在短时效前，避免升级计费。TTL 不是删除期限；费用仅估算。",
                        style = MaterialTheme.typography.bodySmall)
                    Text("30 分钟缓存仅随正常请求自然续期。尚无可验证的下一次真实请求、前缀／授权／路由和费用，自动额外调用关闭。12 小时缓存不因读取重新开始计时。",
                        style = MaterialTheme.typography.bodySmall)
                }
                item {
                    Text("来源 · ${slot.sourceType.name.lowercase()} · managedBy ${slot.managedBy.name.lowercase()}")
                    Text(
                        "estimated ${estimateTokens(if (slot.editable) slot.content else actualContent)} token",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                onDelete?.let { delete -> item { TextButton(onClick = delete) { Text("删除 Slot") } } }
        }
    }
}

@Composable
private fun NewContextSlotDialog(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建自定义 Prompt Slot") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(120) }, label = { Text("名称") })
                OutlinedTextField(content, { content = it }, label = { Text("正文") }, minLines = 5)
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(name, content) }) { Text("创建") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun ContextConfiguration.updateSlot(id: String, transform: (ContextSlot) -> ContextSlot) =
    applySlotEdits(previewSlots().map { if (it.id == id) transform(it) else it })

private fun ContextConfiguration.withMaterializedLegacySlots(settings: Settings): ContextConfiguration {
    val base = withRequiredDefaults()
    val existing = base.slots.associateBy(ContextSlot::id)
    val additions = buildList {
        settings.modeInjections.forEach { injection ->
            val id = "prompt-injection:${injection.id}"
            if (id !in existing) {
                add(
                    ContextSlot(
                        id = id,
                        name = injection.name.ifBlank { "模式注入" },
                        enabled = injection.enabled,
                        content = injection.content,
                        sourceType = ContextSlotSourceType.MODE_INJECTION,
                        role = injection.role.toContextSlotRole(),
                        priority = (850 + injection.priority).coerceIn(0, 1_000),
                        dropPriority = (850 + injection.priority).coerceIn(0, 1_000),
                        order = 35 + injection.priority,
                        insertionPoint = injection.position.toContextInsertionPoint(),
                        depth = injection.injectDepth,
                        managedBy = ContextSlotManager.MIGRATION,
                    )
                )
            }
        }
        settings.lorebooks.flatMap { lorebook ->
            lorebook.entries.map { lorebook to it }
        }.forEach { (lorebook, entry) ->
            val id = "prompt-injection:${entry.id}"
            if (id !in existing) {
                add(
                    ContextSlot(
                        id = id,
                        name = "${lorebook.name} · ${entry.name}".trim(' ', '·'),
                        enabled = lorebook.enabled && entry.enabled,
                        content = entry.content,
                        sourceType = ContextSlotSourceType.WORLDBOOK,
                        role = entry.role.toContextSlotRole(),
                        priority = (820 + entry.priority).coerceIn(0, 1_000),
                        dropPriority = (820 + entry.priority).coerceIn(0, 1_000),
                        order = 36 + entry.priority,
                        insertionPoint = entry.position.toContextInsertionPoint(),
                        depth = entry.injectDepth,
                        managedBy = ContextSlotManager.MIGRATION,
                    )
                )
            }
        }
    }
    return base.copy(slots = base.slots + additions)
}

private fun ContextSlot.displayContent(settings: Settings, preview: ContextPreview): String = when {
    sourceType == ContextSlotSourceType.PROJECT_CONTEXT -> preview.projectText
    sourceType == ContextSlotSourceType.ADULT_PERMISSION -> me.rerere.rikkahub.data.ai.PERMISSION_TEXT
    content.isNotBlank() -> content
    id == "core_identity" -> settings.getCurrentAssistant().systemPrompt
    id == "core_bond" -> settings.getCurrentAssistant().currentSharedState
    else -> ""
}

private fun ContextInsertionPoint.label(): String = when (this) {
    ContextInsertionPoint.SYSTEM_START -> "system 开头"
    ContextInsertionPoint.SYSTEM_END -> "system 末尾"
    ContextInsertionPoint.DEVELOPER_EQUIVALENT -> "developer / equivalent"
    ContextInsertionPoint.BEFORE_RECENT -> "recent conversation 前"
    ContextInsertionPoint.AFTER_RECENT -> "recent conversation 后"
    ContextInsertionPoint.BEFORE_CURRENT_USER -> "current user 前"
    ContextInsertionPoint.BEFORE_MESSAGE_DEPTH -> "倒数第 N 条前"
    ContextInsertionPoint.BEFORE_TOOL_CONTRACT -> "Tool Contract 前"
    ContextInsertionPoint.AFTER_TOOL_CONTRACT -> "Tool Contract 后"
    ContextInsertionPoint.BEFORE_RUNTIME -> "Runtime 前"
    ContextInsertionPoint.AFTER_RUNTIME -> "Runtime 后"
}

private enum class SlotScopeKind(val label: String, val needsTarget: Boolean) {
    GLOBAL("全局", false),
    ASSISTANT("当前助手", true),
    CONVERSATION("当前会话", true),
    PROJECT("当前 Project", true),
    MODE("当前模式", true),
    PROVIDER("当前 Provider", true),
    MODEL("当前模型", true),
    ONCE("临时一次请求", false),
}

private fun ContextSlotScope.kind(): SlotScopeKind = when {
    once -> SlotScopeKind.ONCE
    conversationId != null -> SlotScopeKind.CONVERSATION
    projectId != null -> SlotScopeKind.PROJECT
    assistantId != null -> SlotScopeKind.ASSISTANT
    providerId != null -> SlotScopeKind.PROVIDER
    modelId != null -> SlotScopeKind.MODEL
    modeId != null -> SlotScopeKind.MODE
    else -> SlotScopeKind.GLOBAL
}

private fun ContextSlotScope.target(): String? =
    conversationId ?: projectId ?: assistantId ?: providerId ?: modelId ?: modeId

private fun SlotScopeKind.defaultTarget(settings: Settings): String? {
    val model = settings.getCurrentChatModel()
    return when (this) {
        SlotScopeKind.ASSISTANT -> settings.getCurrentAssistant().id.toString()
        SlotScopeKind.PROVIDER -> model?.findProvider(settings.providers)?.id?.toString()
        SlotScopeKind.MODEL -> model?.modelId
        else -> null
    }
}

private fun SlotScopeKind.toScope(target: String): ContextSlotScope = when (this) {
    SlotScopeKind.GLOBAL -> ContextSlotScope()
    SlotScopeKind.ASSISTANT -> ContextSlotScope(global = false, assistantId = target)
    SlotScopeKind.CONVERSATION -> ContextSlotScope(global = false, conversationId = target)
    SlotScopeKind.PROJECT -> ContextSlotScope(global = false, projectId = target)
    SlotScopeKind.MODE -> ContextSlotScope(global = false, modeId = target)
    SlotScopeKind.PROVIDER -> ContextSlotScope(global = false, providerId = target)
    SlotScopeKind.MODEL -> ContextSlotScope(global = false, modelId = target)
    SlotScopeKind.ONCE -> ContextSlotScope(global = false, once = true)
}

private val ContextSlot.chronological: Boolean get() = sourceType in setOf(
    ContextSlotSourceType.CHECKPOINT, ContextSlotSourceType.RECENT_RAW, ContextSlotSourceType.CURRENT_USER_MESSAGE
)

private val ContextSlot.boundRole: String? get() = when (sourceType) {
    ContextSlotSourceType.RECENT_RAW, ContextSlotSourceType.CURRENT_USER_MESSAGE -> "保留原角色"
    ContextSlotSourceType.PROJECT_CONTEXT -> "项目指令 developer · 资料 user"
    ContextSlotSourceType.ADULT_PERMISSION -> "developer · CHAT 条件注入 / 记忆处理开关"
    ContextSlotSourceType.TOOL_CONTRACT -> "developer / tools"
    ContextSlotSourceType.MEMORY_SUMMARY, ContextSlotSourceType.RETRIEVED_MEMORY,
    ContextSlotSourceType.RUNTIME_STATE, ContextSlotSourceType.USER_PROFILE,
    ContextSlotSourceType.CHECKPOINT -> "user"
    else -> null
}

private fun estimateTokens(content: String): Int = me.rerere.rikkahub.data.ai.ContextComposer.estimateTextTokens(content)
