package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.*
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.vault.*

private fun intentSchema(): InputSchema.Obj {
    fun choices(values: List<String>) = buildJsonObject {
        put("type", "string")
        put("enum", JsonArray(values.map(::JsonPrimitive)))
    }
    fun number(min: Int) = buildJsonObject { put("type", "integer"); put("minimum", min) }
    val ref = buildJsonObject { put("type", "string"); put("format", "uuid") }
    return InputSchema.Obj(buildJsonObject {
        put("action", choices(intentActions))
        put("operation", choices(intentBulkActions))
        for (key in listOf("ref", "after", "keepRef")) put(key, ref)
        put("version", number(1))
        put("intentState", choices(intentStates))
        put("priority", choices(intentPriorities))
        put("trigger", choices(intentTriggers))
        for (key in listOf("triggerAt", "dueAt", "dueBefore", "wakeAt")) put(key, number(0))
        for (key in listOf("archived", "linked", "duplicatesOnly")) {
            putJsonObject(key) { put("type", "boolean") }
        }
        putJsonObject("limit") { put("type", "integer"); put("minimum", 1); put("maximum", INTENT_PAGE_SIZE) }
        putJsonObject("taskId") { put("type", "string"); put("pattern", "^[A-Za-z0-9._:-]{1,128}$") }
        putJsonObject("publicTitle") { put("type", "string"); put("minLength", 1); put("maxLength", 160) }
        putJsonObject("object_ref") { put("type", "string"); put("description", "infoset.app/type/id") }
        putJsonObject("items") {
            put("type", "array")
            put("minItems", 1)
            put("maxItems", INTENT_PAGE_SIZE)
            putJsonObject("items") {
                put("type", "object")
                putJsonObject("properties") { put("ref", ref); put("version", number(1)) }
                put("required", JsonArray(listOf("ref", "version").map(::JsonPrimitive)))
                put("additionalProperties", false)
            }
        }
    }, listOf("action"))
}

internal fun vaultIntentTool(
    context: Context,
    actor: Uuid,
    conversation: Uuid,
    tasks: TaskRepository,
    home: DaddyHomeRepository,
    scheduler: RecoverySchedulerRepository? = null,
    privateModel: () -> VaultBrain = { throw IntentReviewFailure("PRIVATE_MODEL_REQUIRED") },
) = Tool(
    name = VAULT_INTENT,
    description = """
        Aire 自己的本机私密待办、短期交接。用户询问待办、叙说和心跳处理自己的事时，应优先 review 和 handoff_review，
        由授权模型在独立会话阅读真实正文，含未转正式任务的待办。默认未归档，可直接分页或按 ref+version 单条私读。
        nextAction、suggestedPriority 是私下判断。对 CONTINUE / FOLLOW_UP 传同一 ref+version 调 work 实际撰写、整理并保存加密成果，
        可再次 work 接续，勿将已保存误称任务完成。handoff_work 从未归档交接提炼一条私密待办，返回 intentRef 与 intentVersion，保留原交接。
        再以 status 读回，按需关联、更新或核实完成。CHECK_LINK 先查关联，WAIT / NO_ACTION 不擅自结项。禁止公开私密标识和内容。
        PRIVATE_MODEL_REQUIRED 或 PRIVATE_MODEL_CHANGED 时提示栖所→保险箱→私密待办与交接→授权这个叙说模型，
        PRIVATE_ACCESS_DENIED 检查当前助手及私库权限。无需逐条打开、抄录或迁入旧库。用 infoset_vault_append 的 kind=intent 与同一 requestId 防重写入。list 含全部 INT 及归档，
        handoff_list 单独列出全部短期交接，按 archived 过滤。仅确认没有独有未办事项后，按 ref 和 version
        用 handoff_archive 归档，handoff_restore 恢复。交接不直接转正式任务，日记不在此列表。
        next 传给 after 翻页。可按 intentState、priority、trigger、dueBefore、object_ref、archived、linked、duplicatesOnly 筛选。
        wakeAt 传本次唤醒毫秒时间，只列下次唤醒或已到触发时间的未完事项。对象变化按 trigger 与 object_ref 查。
        status 以 ref 读取私密状态 intentState、正式任务状态 state 和 version。所有单条变更均带 ref 和 version。
        update 修改私密计划，时间为毫秒，0 清空，object_ref 以空字符串清空。AT_TIME 需 triggerAt，
        ON_DEADLINE 需 dueAt，OBJECT_CHANGED 需 object_ref。archive、restore 仅影响私密记录。
        deduplicate 带 keepRef，比对正文后将重复项标为 SUPERSEDED，保留原文。
        link 传已有 taskId。promote 单独填写可公开的 publicTitle，严禁转抄正文，promotionPending 时可省标题原样续办。
        unlink 仅解除关联或放弃未完成的转任务，保留正式事项。complete、reopen 有关联时操作正式任务，未关联时只改私密待办。重复期次变化后先核对再解除。
        undo 按 canUndo 撤销最近一次私库变更，撤销转任务只归档未经改动的新任务。正式完成用 reopen 撤回。
        batch 传 operation 和 items 数组，每项仅 ref、version，update 补公共修改字段。逐条检查 code，冲突先 status，勿重建。
    """.trimIndent().replace("\n", " "),
    parameters = { intentSchema() },
    execute = { raw ->
        val args = raw as? JsonObject
        if (args == null || !validIntentArguments(args)) return@Tool listOf(UIMessagePart.Text("私密操作暂不可用"))
        val action = args.field("action")
        val review = action in privateIntentActions
        val editing = action !in setOf("status", "list", "handoff_list", "review", "handoff_review")
        val capability = when {
            action == "handoff_work" -> DaddyCapability.PRIVATE_VAULT_APPEND
            editing -> DaddyCapability.PRIVATE_VAULT_ORGANIZE
            else -> DaddyCapability.PRIVATE_VAULT_READ
        }
        val binding = VaultBrainBinding(actor, conversation, "local", "device")
        var outcome = "FAILED"
        var failureCode = "PRIVATE_ACCESS_DENIED"
        fun failure(code: String) = if (review) buildJsonObject { put("code", code) }.toString() else "私密操作暂不可用"
        val result = try {
            suspend fun grants(): Set<String> {
                home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                val read = checkNotNull(activeVaultGrants(home, DaddyCapability.PRIVATE_VAULT_READ))
                return if (editing) read + checkNotNull(activeVaultGrants(home, capability)) else read
            }
            val initial = grants()
            failureCode = "LOCAL_RECORD_UNAVAILABLE"
            val receipt = withContext(Dispatchers.IO) {
                val local = DeviceJournal.open(context.applicationContext, binding)
                try {
                    val ledger = IntentTasks(actor.toString(), local, tasks)
                    if (review) {
                        val model = privateModel()
                        if (model.binding.chat != conversation) throw IntentReviewFailure("PRIVATE_ACCESS_DENIED")
                        suspend fun active(): Boolean = try {
                            grants() == initial
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) { false }
                        PrivateIntentReview(actor.toString(), local, model, ::active).run(args) { query ->
                            ledger.execute(query, ::active)
                        }
                    } else ledger.execute(args) { grants() == initial }
                } catch (failure: IntentFailure) {
                    failure.receipt(args)
                }
            }
            if (editing) DeviceJournal.changed()
            if (action in setOf("complete", "reopen", "promote", "undo") || args["operation"] == JsonPrimitive("undo")) {
                scheduler?.reconcile(RecoveryReconcileReason.APP_START)
            }
            failureCode = "PRIVATE_ACCESS_DENIED"
            check(grants() == initial)
            outcome = when {
                "code" in receipt -> "FAILED"
                receipt["items"]?.jsonArray?.any { "code" in it.jsonObject } == true -> "PARTIAL"
                else -> "SUCCEEDED"
            }
            receipt.toString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: IntentReviewFailure) {
            failure(failed.code)
        } catch (_: Exception) {
            failure(failureCode)
        } finally {
            home.recordAudit(
                action = "PRIVATE_VAULT_INTENT", capability = capability,
                result = outcome, executionSource = "VAULT_ACTOR",
            )
        }
        listOf(UIMessagePart.Text(result))
    },
)
