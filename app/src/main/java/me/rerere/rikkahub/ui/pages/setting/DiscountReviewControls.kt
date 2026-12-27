package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.repository.*
import org.koin.compose.koinInject

@Composable
internal fun DiscountReviewChoice(p: ProviderSetting?, model: Model, change: (Model) -> Unit) {
    val eligible = p is ProviderSetting.OpenAI && DiscountWindow.eligible(p,model)
    Text("后台待办分析 · 官方 Responses", style=MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        (listOf<String?>(null) + DiscountWindow.windows).forEach { win ->
            FilterChip(selected=model.backgroundReviewWindow == win, enabled=win == null || eligible,
                onClick={ change(model.copy(backgroundReviewWindow=win)) },
                label={ Text(when(win) { "2h" -> "2 小时"; "8h" -> "8 小时"; else -> "关闭" }) })
        }
    }
    Text(if (eligible) "保存后可在自己待办的「更多」中手动发起一次分析。开启不发请求；叙说、记忆和定时任务不会自动使用。请填写下方标准输入/输出单价。"
        else "仅限名单内模型的官方 Responses、单 API Key，不支持订阅、中转、Flex、请求覆盖或自定义参数。",
        style=MaterialTheme.typography.bodySmall)
}

@Composable
internal fun DiscountTaskReviewDialog(task: TaskEntity, close: () -> Unit, store: SettingsStore = koinInject()) {
    val settings by store.settingsFlow.collectAsStateWithLifecycle()
    val list by DiscountReviewQueue.rows.collectAsStateWithLifecycle()
    val routes = remember(settings) { settings.reviewRoutes() }
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val jobs = list.filter { it.owner == task.ownerId && it.task == task.id }.asReversed()
    var selected by remember(task.id,routes) { mutableStateOf(routes.firstOrNull()) }
    var budget by remember(task.id) { mutableStateOf("0.05") }
    val route = selected
    val quote = route?.let { DiscountWindow.quote(it.second, DiscountWindow.input(task)) }
    var error by remember(task.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true; error = ""
        scope.launch { try { block() } catch(c: CancellationException) { throw c }
            catch(e: Exception) { error = if(e is IllegalArgumentException && !e.message.isNullOrEmpty() &&
                e.message != "Failed requirement.") e.message.orEmpty() else "未能确认操作，请检查模型配置与现有记录。" }
            finally { busy = false } }
    }
    SoftwareAlertDialog(onDismissRequest=close, title={ Text("后台分析这条待办") }, text={
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("只发送这条待办的标题和说明，请模型给出下一步建议。不会执行、改写或创建待办。官方会临时保留响应以供取回。")
            Text(task.title, style=MaterialTheme.typography.titleSmall)
            task.details?.takeIf { it.isNotBlank() }?.let { Text(it.take(360) + if(it.length>360) "…" else "") }
            if(routes.isEmpty()) Text("先到「供应商 → 官方 API 模型 → 高级 → 后台待办分析」选 2 小时或 8 小时并保存。")
            routes.forEach { option -> FilterChip(selected=option==selected, onClick={selected=option},
                label={Text(option.second.modelId + " · " + option.second.backgroundReviewWindow + " · " + option.first.name)}) }
            if (route != null) {
                Text(if (quote == null) "请填写模型标准美元单价，并检查待办长度（最多 8192 字节）、上下文和输出上限。"
                    else "按填写的标准价保守预估≤ USD " + java.math.BigDecimal.valueOf(quote).setScale(6,java.math.RoundingMode.CEILING).toPlainString() +
                        "；最多 " + DiscountWindow.cap(route.second) + " 个输出 token。不按折扣预支，不是账单。")
                OutlinedTextField(value=budget,onValueChange={budget=it},singleLine=true,label={Text("本次预估上限（USD）")})
            }
            jobs.take(4).forEach { job ->
                HorizontalDivider()
                Text(job.window + " · " + when(job.state) {
                    "READY" -> "已登记，待提交"; "SENDING" -> "正在提交"; "WAITING" -> if(job.cancel) "正在取消" else "供应商处理中"
                    "DONE" -> "已完成"; "CANCELLED" -> "已取消"; "FAILED" -> "未完成或失败"
                    "WITHHELD" -> "来源已变更或已取消，不使用结果"; "REJECTED" -> "供应商未接受请求"
                    "EXPIRED" -> "响应已不可取回"; "PAUSED" -> "暂停：核对原模型与账户配置"
                    "RESTORED" -> "恢复数据后未再执行"; "NO_TEXT" -> "已完成，未返回文字"
                    else -> "结果待核，不会再次提交"
                })
                if (job.result.isNotBlank() && DiscountWindow.sourceValid(task,job)) Text(job.result)
                Text("实际输入/输出：" + (job.tokensIn?.toString() ?: "未知") + "/" +
                    (job.tokensOut?.toString() ?: "未知") + " token · " + (job.verifiedWindow?.let { "已回执 "+it } ?: "折扣未核实") +
                    " · 金额以官方账单为准",style=MaterialTheme.typography.bodySmall)
                if (!job.terminal && (!job.cancel || job.state=="PAUSED")) {
                    TextButton(onClick={run { DiscountReviewQueue.cancel(ctx,job.id) }},enabled=!busy) { Text("取消本次分析") }
                    if(job.state=="PAUSED") TextButton(onClick={run { DiscountReviewQueue.resume(ctx,job.id) }},enabled=!busy) { Text("以原 ID 继续核对") }
                }
            }
            if(error.isNotEmpty()) Text(error)
        }
    }, confirmButton={
        val limit=budget.toDoubleOrNull()
        val can = route != null && limit != null && limit.isFinite() && quote != null && quote <= limit &&
            !busy && task.ownerId==INFOSET_USER_ACTOR_ID && task.completedAt==null && task.archivedAt==null &&
            jobs.none { !it.terminal } && jobs.none { it.source==task.fixedReviewScheduleStamp() && it.state!="REJECTED" && !(it.state=="CANCELLED" && it.remote==null) }
        TextButton(enabled=can,onClick={
            if(route!=null && limit!=null) run { DiscountReviewQueue.start(ctx,task,route.first,route.second,limit) }
        }) { Text("确认付费提交一次") }
    }, dismissButton={TextButton(onClick=close){Text("关闭")}})
}
