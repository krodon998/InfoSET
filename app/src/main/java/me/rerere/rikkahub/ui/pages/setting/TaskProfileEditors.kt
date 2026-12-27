package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.providers.openai.OfficialOpenAITier
import me.rerere.ai.provider.providers.openai.isOfficialOpenAI
import me.rerere.ai.provider.providers.openai.supportsOfficialFlex
import me.rerere.rikkahub.data.datastore.*
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.runtime.OutputCapTransport
import me.rerere.rikkahub.data.runtime.outputCapTransport

internal fun TaskModelKey.taskLabel(): String = when(this) {
    TaskModelKey.CHAT -> "叙说"
    TaskModelKey.SECRETARY -> "秘书工作"
    TaskModelKey.FAST_DEFAULT -> "快速模型"
    TaskModelKey.PRIVATE_VAULT -> "私库专用模型"
    TaskModelKey.TITLE -> "标题"
    TaskModelKey.SUGGESTION -> "建议回复"
    TaskModelKey.OCR -> "图片识别"
    TaskModelKey.TRANSLATION -> "翻译"
    TaskModelKey.COMPRESSION -> "上下文压缩"
    TaskModelKey.TOOL_REASONING -> "工具推理"
    TaskModelKey.BACKGROUND -> "自主活动"
    TaskModelKey.MEMORY_DEFAULT -> "记忆默认模型"
    TaskModelKey.ATOM_EXTRACT -> "原子提取"
    TaskModelKey.MEMORY_BATCH_EXTRACT -> "对话批量提取"
    TaskModelKey.MEMORY_ORGANIZE -> "记忆整理"
    TaskModelKey.GALAXY_ASSIGN -> "漂流归类"
    TaskModelKey.GALAXY_NAME -> "星系命名"
    TaskModelKey.GALAXY_REVIEW -> "星系复核"
    TaskModelKey.GALAXY_LEDGER -> "星系账本"
    TaskModelKey.MEMORY_DECISION -> "总决策"
    TaskModelKey.DREAM -> "做梦"
    TaskModelKey.SEGMENT_REWRITE -> "记忆片段重写"
    TaskModelKey.MEMORY_EMBED -> "向量召回"
}

@Composable
internal fun TaskProfileBudgetEditor(settings: Settings, owner: Uuid?, task: TaskModelKey,
                                     update: ((Settings) -> Settings) -> Unit, close: () -> Unit,
                                     chatAdvanced: (() -> Unit)? = null, allowOutputBudget: Boolean = true) {
    val local = settings.localTaskModelProfile(owner, task)
    val effective = settings.taskModelProfile(owner, task)
    var output by remember(owner, task, local.revision) { mutableStateOf(if (task == TaskModelKey.COMPRESSION) settings.compressionOutputTokens.toString()
            else local.maxOutputTokens?.toString().orEmpty()) }
    var context by remember(owner, task, local.revision) { mutableStateOf(local.contextTokens?.toString().orEmpty()) }
    var tier by remember(owner, task, local.revision) { mutableStateOf(local.serviceTier) }
    val routes = settings.routingForTaskProfile(owner, task.operation, task.name, "")
    val candidates = routes.resolveModelCandidates(task.operation)
    val official = candidates.isNotEmpty() && candidates.all { candidate ->
        val provider = routes.providers.firstOrNull { it.id == candidate.ref.providerId }
        (candidate.model.providerOverwrite ?: provider).isOfficialOpenAI()
    }
    val flex = official && candidates.all { it.model.supportsOfficialFlex() }
    val textTask = task != TaskModelKey.MEMORY_EMBED
    val transports = candidates.map { candidate ->
        routes.providers.firstOrNull { it.id == candidate.ref.providerId }.outputCapTransport()
    }
    val outputSupported = allowOutputBudget && (task == TaskModelKey.PRIVATE_VAULT ||
        transports.none { it == OutputCapTransport.OMITTED })
    val unverified = task != TaskModelKey.PRIVATE_VAULT &&
        (transports.isEmpty() || transports.any { it == OutputCapTransport.UNVERIFIED_GATEWAY })
    fun valid(value: String) = value.isBlank() || (value.toIntOrNull()?.let { it > 0 } == true)
    val outputValid = valid(output) && (outputSupported || output.isBlank()) &&
        (task != TaskModelKey.COMPRESSION || output.toIntOrNull()?.let { it > 0 } == true)
    SoftwareAlertDialog(onDismissRequest = close, title = { Text(task.taskLabel() + " · 请求设置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (textTask) OutlinedTextField(output, { output = it.filter(Char::isDigit).take(9) },
                    label = { Text("最大输出 tokens") },
                    placeholder = { Text(effective?.maxOutputTokens?.let { "继承 $it" } ?: "跟随模型和任务") },
                    supportingText = { Text(when {
                        !outputSupported -> "当前候选接口不发送最大输出上限；请更换模型或清除本任务及继承上限。"
                        unverified -> "请求会编码输出上限，当前接口执行情况尚未核验；记忆硬费用预算不使用未核验中转。"
                        else -> "实际请求字段仅限制此任务，与摘要长度目标独立。"
                    }) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true, isError = !outputValid, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(context, { context = it.filter(Char::isDigit).take(9) },
                    label = { Text("输入上下文 tokens") },
                    placeholder = { Text(effective?.contextTokens?.let { "继承 $it" } ?: "跟随原配置") },
                    supportingText = { Text("超预算不丢原文；任务会按已有机制分批或提示调整。") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true, isError = !valid(context), modifier = Modifier.fillMaxWidth())
                if (textTask && task != TaskModelKey.PRIVATE_VAULT && (official || tier != null)) {
                    Text("官方 OpenAI API · 处理档位", style = MaterialTheme.typography.titleSmall)
                    listOf(null, OfficialOpenAITier.AUTO, OfficialOpenAITier.STANDARD, OfficialOpenAITier.FLEX).forEach { option ->
                        val supported = option == null || official && (option != OfficialOpenAITier.FLEX || flex)
                        FilterChip(selected = tier == option, enabled = supported, onClick = { tier = option },
                            label = { Text(when(option) {
                                null -> "跟随模型"
                                OfficialOpenAITier.AUTO -> "自动"
                                OfficialOpenAITier.STANDARD -> "标准"
                                OfficialOpenAITier.FLEX -> "Flex · 省费"
                            }) })
                    }
                    Text("此任务的实际候选都须支持所选档位。Flex 不自动转更贵标准价；后台 2h/8h 仅用于手动待办分析，不改变本任务。",
                        style = MaterialTheme.typography.bodySmall)
                }
                chatAdvanced?.let { action -> TextButton({ close(); action() }) { Text("叙说其他请求参数") } }
            }
        },
        confirmButton = { TextButton(enabled = outputValid && valid(context) &&
            (task == TaskModelKey.PRIVATE_VAULT || tier == null || official && (tier != OfficialOpenAITier.FLEX || flex)), onClick = {
                update { current ->
                    val existing = if (task == TaskModelKey.COMPRESSION) current.copy(compressionOutputTokens = output.toInt())
                        else current
                    existing.withTaskModelProfile(owner, task, existing.localTaskModelProfile(owner, task).copy(
                        maxOutputTokens = output.toIntOrNull().takeIf { textTask && task != TaskModelKey.COMPRESSION },
                        contextTokens = context.toIntOrNull(), serviceTier = tier.takeIf { textTask && task != TaskModelKey.PRIVATE_VAULT }))
                }
                close()
            }) { Text("保存") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}

@Composable
internal fun TaskProfileContextEditor(settings: Settings, owner: Uuid?, task: TaskModelKey,
                                      update: ((Settings) -> Settings) -> Unit, close: () -> Unit) {
    val roles = task.allowedInstructionRoles()
    val local = settings.localTaskModelProfile(owner, task)
    var rows by remember(owner, task, local.revision) {
        mutableStateOf(settings.taskModelProfile(owner, task)?.instructions.orEmpty())
    }
    val valid = rows.all { it.text.isNotBlank() && it.text.length <= 64000 && it.role in roles &&
        (it.tokenBudget == null || it.tokenBudget > 0) }
    SoftwareAlertDialog(onDismissRequest = close, title = { Text(task.taskLabel() + " · 上下文编排") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("这些说明只附加到本任务获准输入；不会读取其他 Agent 的对话、私库或未授权来源。",
                    style = MaterialTheme.typography.bodySmall)
                if (roles.isEmpty()) Text("本任务使用既有完整编排或非文本协议。")
                rows.forEachIndexed { index, row -> key(row.id) {
                    fun rewrite(next: TaskContextInstruction) { rows = rows.toMutableList().also { it[index] = next } }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("说明 ${index + 1}", style = MaterialTheme.typography.titleSmall)
                        Switch(row.enabled, { rewrite(row.copy(enabled = it)) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        roles.forEach { role -> FilterChip(selected = row.role == role,
                            onClick = { rewrite(row.copy(role = role)) },
                            label = { Text(if (role == TaskInstructionRole.SYSTEM) "系统" else "用户") }) }
                    }
                    OutlinedTextField(row.text, { rewrite(row.copy(text = it.take(64000))) },
                        label = { Text("正文") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    var modelIdsInput by remember(row.id) { mutableStateOf(row.modelIds.joinToString(",")) }
                    OutlinedTextField(modelIdsInput, {
                        modelIdsInput = it
                        rewrite(row.copy(modelIds = it.split(",").map(String::trim).filter(String::isNotBlank).toSet()))
                    }, label = { Text("仅指定模型 ID（可选，逗号分隔）") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(row.tokenBudget?.toString().orEmpty(), {
                        rewrite(row.copy(tokenBudget = it.filter(Char::isDigit).take(9).toIntOrNull()))
                    }, label = { Text("本说明 token 预算（可选）") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled = index > 0, onClick = { rows = rows.toMutableList().also { it.removeAt(index); it.add(index - 1, row) } }) { Text("上移") }
                        TextButton(enabled = index < rows.lastIndex, onClick = { rows = rows.toMutableList().also { it.removeAt(index); it.add(index + 1, row) } }) { Text("下移") }
                        TextButton({ rows = rows.filterNot { it.id == row.id } }) { Text("删除") }
                    }
                } }
                TextButton(enabled = roles.isNotEmpty() && rows.size < 32, onClick = {
                    rows = rows + TaskContextInstruction(Uuid.random().toString(), "", roles.first())
                }) { Text("添加说明") }
                TextButton({
                    update { current -> current.withTaskModelProfile(owner, task,
                        current.localTaskModelProfile(owner, task).copy(instructions = null)) }
                    close()
                }) { Text(if (task == TaskModelKey.SECRETARY) "恢复空" else "取消本任务覆盖") }
            }
        },
        confirmButton = { TextButton(enabled = valid && roles.isNotEmpty(), onClick = {
            update { current -> current.withTaskModelProfile(owner, task,
                current.localTaskModelProfile(owner, task).copy(instructions = rows)) }
            close()
        }) { Text("保存") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}
