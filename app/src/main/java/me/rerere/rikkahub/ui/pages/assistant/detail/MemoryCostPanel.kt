package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.runtime.*
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.components.ui.NumberValue
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.routingForTaskProfile
import me.rerere.rikkahub.data.datastore.effectiveModelPool
import kotlin.uuid.Uuid
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import org.koin.compose.koinInject

private fun Long.yuan() = BigDecimal.valueOf(this, 6).stripTrailingZeros().toPlainString()
private fun String.micros() = toBigDecimalOrNull()?.takeIf {
    it.scale() in 0..6 && it >= BigDecimal.ZERO && it <= BigDecimal(1_000_000)
}?.movePointRight(6)?.longValueExact()

@Composable
internal fun MemoryCostPanel(settings: Settings, owner: Uuid) {
    val meter = koinInject<MemoryMeter>()
    val snapshot by meter.state.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var error by remember { mutableStateOf("") }
    suspend fun applyEdit(action: suspend () -> Unit) {
        try { action(); error = "" }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "账单暂不可用或请求仍在执行，未覆盖原记录" }
    }
    LaunchedEffect(meter) { applyEdit { meter.load() } }
    val state = snapshot
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    if (state == null) return
    val policy = state.limits
    val today = LocalDate.now().toString()
    val rows = state.dailyBudgetRows(today)
    val historicalUnknown = state.charges.count { it.unresolved && it.acknowledgedBeforeRound != null }
    val candidates = state.charges.filter { it.eligibleHistoricalUnknown }
    val candidateIds = candidates.mapTo(linkedSetOf()) { it.id }
    var reviewUnknown by remember { mutableStateOf(false) }
    var selectedUnknown by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showUnknownCount by remember { mutableIntStateOf(30) }
    val carried = rows.count { it.day != today }
    val unpriced = rows.count { it.counted == null }
    val subtotal = rows.sumOf { it.counted ?: 0L }.yuan()
    val p = Infoset.palette
    val t = Infoset.type
    // Show the actual configured task candidates, without a second model selector.
    val models = listOf(TaskModelKey.MEMORY_DEFAULT, TaskModelKey.ATOM_EXTRACT,
        TaskModelKey.MEMORY_BATCH_EXTRACT, TaskModelKey.GALAXY_ASSIGN, TaskModelKey.GALAXY_NAME,
        TaskModelKey.GALAXY_REVIEW, TaskModelKey.MEMORY_ORGANIZE, TaskModelKey.GALAXY_LEDGER,
        TaskModelKey.MEMORY_DECISION, TaskModelKey.DREAM, TaskModelKey.MEMORY_EMBED, TaskModelKey.SEGMENT_REWRITE)
        .flatMap { stage ->
            val route = settings.routingForTaskProfile(owner, stage.operation, stage.name, "")
            val pool = route.effectiveModelPool(stage.operation)
            route.resolveModelCandidates(stage.operation).filter { it.providerEnabled }.sortedBy { c ->
                pool?.priority?.indexOf(c.ref)?.takeIf { it >= 0 } ?: Int.MAX_VALUE
            }
        }.associate { c ->
            val name = settings.providers.firstOrNull { it.id == c.ref.providerId }?.name.orEmpty()
            "${c.ref.providerId}/${c.model.id}/${c.model.modelId}" to "$name · ${c.model.modelId}"
        }
    CardGroup(title = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("记忆费用", style = MaterialTheme.typography.titleSmall)
            Text(if (unpriced > 0) "约 ¥$subtotal + $unpriced 笔未定价" else "约 ¥$subtotal",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }) {
        switchItem(checked = !policy.paused, onCheckedChange = { value -> scope.launch { applyEdit {
            meter.configure { it.copy(paused = !value) }
        } } }, headlineContent = { Text("本机记忆模型请求") })
        switchItem(checked = policy.enabled, onCheckedChange = { value -> scope.launch { applyEdit {
            meter.configure { it.copy(enabled = value) }
        } } }, headlineContent = { Text("请求前预留预算") })
        switchItem(checked = policy.roundId != null, onCheckedChange = { value -> scope.launch { applyEdit {
            meter.configure { old -> old.copy(roundId = if (value) old.roundId ?: java.util.UUID.randomUUID().toString() else null) }
        } } }, headlineContent = { Text("本轮总额（跨日）") }, supportingContent = {
            val active = policy.roundId
            val counted = if (active == null) emptyList() else state.roundBudgetRows(active)
            val available = if (active == null) "" else if (counted.any { it.counted == null }) "尚有未定价请求。" else
                "本轮尚余 ¥" + counted.fold(policy.roundCeiling) { left,row -> left - minOf(left,requireNotNull(row.counted).coerceAtLeast(0)) }.yuan() + "。"
            Text(available + "从开启到关闭，所有记忆任务共用一个上限；午夜不重置。关闭结束本轮。")
        })
        if (policy.roundId != null) item(headlineContent = { Text("本轮停发上限 ¥") }, trailingContent = {
            BudgetNumber("本轮停发上限", policy.roundCeiling, 0L..1_000_000_000_000L) { next ->
                scope.launch { applyEdit { meter.configure { it.copy(roundCeiling = next) } } }
            }
        })
        item(headlineContent = { Text("停发上限 ¥") }, trailingContent = {
            BudgetNumber("停发上限", policy.daily, policy.dailyGoal..1_000_000_000_000L) { next ->
                scope.launch { applyEdit { meter.configure { it.copy(daily = next) } } }
            }
        })
        item(headlineContent = { Text("每日目标 ¥") }, trailingContent = {
            BudgetNumber("每日目标", policy.dailyGoal, 0L..policy.daily) { next ->
                scope.launch { applyEdit { meter.configure { it.copy(task = next) } } }
            }
        })
        item(headlineContent = { Text("当前模型") }, supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (models.isEmpty()) Text("未配置", color = MaterialTheme.colorScheme.onSurfaceVariant)
                models.forEach { (id, name) ->
                    Text(name + if (policy.prices[id]?.valid() == true) "" else " · 未定价",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        })
    }
    if (historicalUnknown > 0)
        IText("此前已核知 $historicalUnknown 笔 · 实际金额仍未知，不计作零元", t.bodySmall, color = p.ink2)
    if (candidates.isNotEmpty() && policy.roundId == null) TextButton(onClick = {
        selectedUnknown = emptySet(); showUnknownCount = 30; reviewUnknown = true
    }) { Text("核对 ${candidates.size} 笔历史未定价，另起预算轮") }
    if (reviewUnknown) SoftwareAlertDialog(
        onDismissRequest = { reviewUnknown = false },
        title = { Text("核知历史未定价") },
        text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            Text("仅选择已成功返回且有有效用量的历史请求。仍不知道实收金额，原记录保留；另起总预算 ¥${policy.roundCeiling.yuan()}。今日上限与现有预留不变，任何在途、失败、中断或无用量请求均不移出护栏。不会自动发送或重派请求。")
            TextButton(onClick = { selectedUnknown = candidateIds }) {
                Text("选择全部 ${candidates.size} 笔符合条件的旧记录")
            }
            candidates.asReversed().take(showUnknownCount).forEach { row ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = row.id in selectedUnknown, onCheckedChange = { checked ->
                        selectedUnknown = if (checked) selectedUnknown + row.id else selectedUnknown - row.id
                    })
                    Column(Modifier.weight(1f)) {
                        Text("${row.day} · ${row.stage} · 金额未知")
                        Text("输入 ${row.input} · 输出 ${row.output}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (candidates.size > showUnknownCount) TextButton(onClick = { showUnknownCount += 30 }) { Text("显示更多") }
            val sameDay = candidates.count { it.id in selectedUnknown && it.day == today }
            if (policy.enabled && sameDay > 0) Text("其中 $sameDay 笔属今日，今日上限仍会阻止未核实金额的请求。")
        } },
        confirmButton = { TextButton(enabled = selectedUnknown.isNotEmpty() && policy.roundId == null &&
            candidateIds.containsAll(selectedUnknown), onClick = {
            val ids = selectedUnknown.toSet(); reviewUnknown = false
            scope.launch { applyEdit { meter.startRoundAcknowledgingUnknown(ids) } }
        }) { Text("核知 ${selectedUnknown.size} 笔并开启新轮") } },
        dismissButton = { TextButton(onClick = { reviewUnknown = false }) { Text("取消") } })
    if (policy.anyCeiling && models.keys.any { policy.prices[it]?.valid() != true }) {
        Text("未定价的模型会停发；在供应商模型高级设置填写人民币单价。",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (rows.isNotEmpty()) {
        IText("今日与未结预留 ¥$subtotal · 待核 ${rows.count { it.unresolved }} 笔", t.title)
        if (carried > 0) IText("含此前日期未结 $carried 笔", t.bodySmall, color = p.ink2)
        rows.groupBy { it.stage }.forEach { (stage, group) ->
            IText("$stage · ${group.size} 次 · ¥${group.sumOf { it.counted ?: 0L }.yuan()}" +
                (if (group.any { it.counted == null }) " + 未定价" else ""), t.bodySmall)
        }
    }
    var count by remember { mutableIntStateOf(8) }
    var inspect by remember { mutableStateOf("") }
    var actual by remember(inspect) { mutableStateOf("") }
    state.charges.asReversed().sortedByDescending { it.unresolved }.take(count).forEach { item ->
        val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.ROOT).format(java.util.Date(item.created))
        val amount = item.counted?.let { "¥" + it.yuan() } ?: "未定价"
        Column(Modifier.fillMaxWidth().clickable { inspect = if (inspect == item.id) "" else item.id }.padding(vertical = 6.dp)) {
            IText("$time · ${item.stage} · $amount · ${item.status}" +
                (if (item.unresolved && item.acknowledgedBeforeRound != null) " · 新轮前已核知" else ""), t.bodySmall)
            if (inspect == item.id) {
                IText(models[item.model] ?: item.model.substringAfter('/').substringAfter('/'), t.bodySmall)
                IText("输入 ${item.input ?: "—"} · 输出 ${item.output ?: "—"} · 命中 ${item.hits ?: "—"} · 思考 ${item.reasoning ?: "—"}", t.bodySmall)
                TextButton(modifier = Modifier.testTag("memory.cost.copy-diagnostic"), onClick = {
                    val live = meter.state.value?.charges?.singleOrNull { it.id == item.id }
                    if (live != null) memoryRequestDiagnostics(listOf(live))?.let {
                        clipboard.setText(AnnotatedString(it))
                    }
                }) { Text("复制请求诊断") }
                OutlinedTextField(actual, { actual = it.take(14) }, singleLine = true, label = { Text("服务商实收 ¥") })
                TextButton(enabled = actual.micros() != null, onClick = {
                    val charge = actual.micros() ?: return@TextButton
                    scope.launch { applyEdit { meter.reconcile(item.id, charge); inspect = "" } }
                }) { Text("用实收金额核对") }
            }
        }
    }
    if (state.charges.size > count) TextButton({ count += 16 }) { Text("更早的记录") }
}

@Composable
private fun BudgetNumber(label: String, value: Long, range: LongRange, save: (Long) -> Unit) {
    var text by remember(value) { mutableStateOf(value.yuan()) }
    val parsed = text.micros()
    val problem = if (parsed != null && parsed in range) null else "${range.first.yuan()}–${range.last.yuan()}"
    NumberValue(label, text, { if (it.length <= 14 && it.all { c -> c.isDigit() || c == '.' }) text = it },
        problem, decimal = true) {
        val next = parsed?.takeIf { it in range } ?: value
        text = next.yuan()
        if (next != value) save(next)
    }
}

/** The CNY upper-bound price is configured only at its exact provider model.
 * It remains separate from USD usage estimates; no invented exchange rate. */
@Composable
internal fun MemoryModelPriceEditor(modelKey: String) {
    val meter = koinInject<MemoryMeter>()
    val state by meter.state.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember(modelKey) { mutableStateOf(false) }
    LaunchedEffect(meter, modelKey) {
        try { meter.load() } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    val policy = state?.limits ?: return
    val price = policy.prices[modelKey]
    var input by remember(modelKey, price) { mutableStateOf(price?.input.orEmpty()) }
    var output by remember(modelKey, price) { mutableStateOf(price?.output.orEmpty()) }
    var cached by remember(modelKey, price) { mutableStateOf(price?.cached.orEmpty()) }
    fun commit() {
        val draft = MemoryPrice(input, output, cached)
        val blank = input.isBlank() && output.isBlank() && cached.isBlank()
        if (!blank && !draft.valid()) return
        if ((blank && price == null) || draft == price) return
        scope.launch {
            try {
                meter.configure { old -> old.copy(prices = if (blank) old.prices - modelKey else old.prices + (modelKey to draft)) }
                error = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    val draft = MemoryPrice(input, output, cached)
    val blank = input.isBlank() && output.isBlank() && cached.isBlank()
    CardGroup(title = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("记忆预算单价（¥ / 1M tokens）")
            me.rerere.rikkahub.ui.components.ui.SettingInfo("记忆预算单价说明") {
                Text("人民币预算上界。缓存留空按输入价，全部留空为未定价。")
            }
        }
    }) {
        item(headlineContent = { Text("输入") }, trailingContent = {
            NumberValue("记忆输入单价", input, { if (it.length <= 16 && it.all { c -> c.isDigit() || c == '.' }) input = it },
                null, decimal = true, commit = ::commit)
        })
        item(headlineContent = { Text("输出") }, trailingContent = {
            NumberValue("记忆输出单价", output, { if (it.length <= 16 && it.all { c -> c.isDigit() || c == '.' }) output = it },
                null, decimal = true, commit = ::commit)
        })
        item(headlineContent = { Text("缓存读取") }, trailingContent = {
            NumberValue("记忆缓存单价", cached, { if (it.length <= 16 && it.all { c -> c.isDigit() || c == '.' }) cached = it },
                null, decimal = true, commit = ::commit)
        })
    }
    if ((!blank && !draft.valid()) || error) Text(
        if (error) "单价未保存" else "请输入有效输入、输出单价，缓存价不能高于输入价。",
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)

}
