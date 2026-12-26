package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.ai.tools.memoryStages
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.runtime.*
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import org.koin.compose.koinInject

private fun Long.yuan() = BigDecimal.valueOf(this, 6).stripTrailingZeros().toPlainString()
private fun String.micros() = toBigDecimalOrNull()?.takeIf {
    it.scale() in 0..6 && it >= BigDecimal.ZERO && it <= BigDecimal(1_000_000)
}?.movePointRight(6)?.longValueExact()

@Composable
internal fun MemoryCostPanel(settings: Settings) {
    val meter = koinInject<MemoryMeter>()
    val snapshot by meter.state.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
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
    val rows = state.charges.filter { it.day == today || it.unresolved }
    val carried = rows.count { it.day != today }
    val unpriced = rows.count { it.counted == null }
    val subtotal = rows.sumOf { it.counted ?: 0L }.yuan()
    val p = Infoset.palette
    val t = Infoset.type
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IText("记忆费用", t.title, Modifier.weight(1f))
        IText(when {
            policy.paused -> "已暂停"
            unpriced > 0 -> "$unpriced 笔未定价"
            policy.enabled -> "¥$subtotal / ${policy.daily.yuan()}" +
                if (rows.sumOf { it.counted ?: 0L } >= policy.dailyGoal) " · 达今日目标" else ""
            else -> "估算与预留 ¥$subtotal"
        }, t.label)
    }
    if (!expanded) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IText("暂停本机记忆模型请求", t.bodySmall, Modifier.weight(1f))
        SetGlassSwitch(policy.paused, { value -> scope.launch { applyEdit {
            meter.configure { it.copy(paused = value) }
        } } })
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IText("请求前预留预算", t.bodySmall, Modifier.weight(1f))
        SetGlassSwitch(policy.enabled, { value -> scope.launch { applyEdit {
            meter.configure { it.copy(enabled = value) }
        } } })
    }
    IText("目标仅提醒，停发上限是每日共享硬上限。仅本机，按人民币估算。开启后未定价会停发。未结请求跨天保留预留额，已发出的请求继续执行。非服务商实际账单，不跨设备合并。", t.bodySmall, color = p.ink2)
    var day by remember(policy.daily) { mutableStateOf(policy.daily.yuan()) }
    var task by remember(policy.dailyGoal) { mutableStateOf(policy.dailyGoal.yuan()) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(day, { day = it.take(14) }, Modifier.weight(1f), singleLine = true, label = { Text("停发上限 ¥") })
        OutlinedTextField(task, { task = it.take(14) }, Modifier.weight(1f), singleLine = true, label = { Text("每日目标 ¥") })
    }
    val models = memoryStages.flatMap { settings.resolveModelCandidates(it) }
        .associate { c ->
            val name = settings.providers.firstOrNull { it.id == c.ref.providerId }?.name.orEmpty()
            "${c.ref.providerId}/${c.model.id}/${c.model.modelId}" to "$name · ${c.model.modelId}"
        }
    var selection by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val selected = selection?.takeIf { it in models } ?: models.keys.firstOrNull()
    val price = policy.prices[selected]
    var input by remember(selected, price) { mutableStateOf(price?.input.orEmpty()) }
    var output by remember(selected, price) { mutableStateOf(price?.output.orEmpty()) }
    var cached by remember(selected, price) { mutableStateOf(price?.cached.orEmpty()) }
    if (selected != null) {
        Box {
            TextButton({ menu = true }) { Text(models.getValue(selected)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                models.forEach { (id, name) ->
                    DropdownMenuItem(text = { Text(name) }, onClick = { selection = id; menu = false })
                }
            }
        }
        IText("每百万 token 的最高单价（¥），缓存留空按输入价", t.bodySmall, color = p.ink2)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(input, { input = it.take(14) }, Modifier.weight(1f), singleLine = true, label = { Text("输入") })
            OutlinedTextField(output, { output = it.take(14) }, Modifier.weight(1f), singleLine = true, label = { Text("输出") })
            OutlinedTextField(cached, { cached = it.take(14) }, Modifier.weight(1f), singleLine = true, label = { Text("缓存") })
        }
    }
    val draft = MemoryPrice(input, output, cached)
    val blank = input.isBlank() && output.isBlank() && cached.isBlank()
    TextButton(enabled = day.micros() != null && task.micros() != null && (task.micros() ?: Long.MAX_VALUE) <= (day.micros() ?: -1L) && (draft.valid() || blank), onClick = {
        val daily = day.micros() ?: return@TextButton
        val goal = task.micros() ?: return@TextButton
        scope.launch { applyEdit {
            meter.configure { old -> old.copy(daily = daily, task = goal, prices = when {
                selected == null -> old.prices
                blank -> old.prices - selected
                else -> old.prices + (selected to draft)
            }) }
        } }
    }) { Text("保存每日预算和当前单价") }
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
            IText("$time · ${item.stage} · $amount · ${item.status}", t.bodySmall)
            if (inspect == item.id) {
                IText(models[item.model] ?: item.model.substringAfter('/').substringAfter('/'), t.bodySmall)
                IText("输入 ${item.input ?: "—"} · 输出 ${item.output ?: "—"} · 命中 ${item.hits ?: "—"} · 思考 ${item.reasoning ?: "—"}", t.bodySmall)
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
