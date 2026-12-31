package me.rerere.rikkahub.ui.components.message

import kotlinx.serialization.json.*
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.NowToolNames
import me.rerere.rikkahub.data.ai.tools.QuestionnaireToolNames
import me.rerere.rikkahub.data.ai.tools.local.ASK_USER_TOOL_NAME
import me.rerere.rikkahub.utils.JsonInstant

internal const val DIRECTORY = "infoset_tool_directory"

internal enum class ToolPhase(val label: String) {
    Preparing("准备中"),
    Running("运行中"),
    Pending("待确认"),
    Denied("已拒绝"),
    Cancelled("已取消"),
    CancelRequested("已请求取消"),
    Failed("失败"),
    Answered("已回答"),
    Returned("已返回"),
    Succeeded("完成"),
    NeedsReview("待核对"),
    Unfinished("未完成");

    val active
        get() = this == Running || this == Preparing
}

// The compact surface never interpolates arguments, exception text or output bodies.
internal data class ToolLine(
    val name: String,
    val phase: ToolPhase,
    val status: String = phase.label,
)

private fun JsonObject?.field(key: String) = (this?.get(key) as? JsonPrimitive)?.contentOrNull

internal fun UIMessagePart.Tool.resultJson(): JsonElement? {
    val texts = output.filterIsInstance<UIMessagePart.Text>()
    if (texts.isEmpty()) return null
    val raw = texts.singleOrNull()?.text ?: texts.joinToString("\n") { it.text }
    return runCatching { JsonInstant.parseToJsonElement(raw) }.getOrNull()
}

/** Exact delegated target for badges/approval display, not a replacement tool invocation. */
internal fun UIMessagePart.Tool.delegatedExecution(): Pair<String, JsonObject>? {
    if (toolName != DIRECTORY || isProtectedVaultInvocation()) return null
    val envelope = inputAsJson() as? JsonObject ?: return null
    if (envelope.field("action") != "delegate_execute") return null
    val name = envelope.field("tool_name") ?: return null
    val arguments = (envelope["arguments"] as? JsonObject) ?: if ("arguments" !in envelope) JsonObject(emptyMap()) else return null
    return name to arguments
}

/** Project only for rendering. Approvals always use the original envelope and id. */
internal fun UIMessagePart.Tool.forToolDisplay(): UIMessagePart.Tool {
    if (toolName != DIRECTORY || isProtectedVaultInvocation()) return this
    val args = inputAsJson() as? JsonObject ?: return this
    if (args.field("action") != "execute") return this
    val name = args.field("tool_name") ?: return this
    if (name == DIRECTORY) return this
    return copy(toolName = name, input = (args["arguments"] as? JsonObject)?.toString() ?: "{}")
}

private fun actionName(name: String, action: String? = null) =
    when (name) {
        "web_search",
        "web_search_call",
        "search_web" -> "搜索网页"
        "scrape_web" -> "读取网页"
        "infoset_create_skill" -> "新建技能"
        "workspace_shell" -> "运行命令"
        "phone_use" -> "操作手机"
        "text_to_speech" -> "生成语音"
        "scrape_webpage" -> "读取网页"
        "use_skill" -> "调用技能"
        "get_screen_time" -> "查看屏幕时间"
        "memory_list" -> "查看记忆目录"
        "memory_delete" -> "删除记忆"
        "memory_str_replace",
        "memory_append" -> "更新记忆"
        "memory_atom_batch" -> "批量更新记忆"
        "memory_atom_revision" -> "查看记忆版本"
        "memory_atom_commit" -> "提交记忆"
        "memory_ledger" -> "核对长期账本"
        "memory_graph_projection" -> "整理记忆图谱"
        "workspace_read_file" -> "读取文件"
        "workspace_write_file" -> "写入文件"
        "workspace_edit_file" -> "编辑文件"
        "conversation_search" -> "搜索聊天"
        "recent_chats" -> "查看近期对话"
        "infoset_source_migration" -> "迁入资料"
        "infoset_reading" ->
            when (action) {
                "list_items" -> "查看书架"
                "search" -> "搜索书架"
                "read_section" -> "阅读章节"
                "list_sections" -> "查看目录"
                "set_progress" -> "更新阅读进度"
                "add_annotation" -> "添加批注"
                "reply" -> "回复批注"
                else -> "共读"
            }
        "memory_recall",
        "memory_vector_recall" -> "召回记忆"
        "memory_atom_find" -> "查找记忆"
        "memory_atom_read",
        "memory_read" -> "读取记忆"
        "memory_atom_write",
        "memory_write" -> "写入记忆"
        "historical_import_github" ->
            when (action) {
                "discover" -> "查找迁入来源"
                "scan" -> "预检迁入内容"
                "import" -> "迁入并核验"
                "verify" -> "核验迁入记录"
                "rollback" -> "撤销本次迁入"
                else -> "迁入历史"
            }
        "github_project_files" ->
            when (action) {
                "search" -> "搜索项目文件"
                "read" -> "读取项目文件"
                "list" -> "查看项目目录"
                "history" -> "查看文件历史"
                "compare" -> "比较文件版本"
                else -> "项目文件"
            }
        "conversation_read" -> "读取对话"
        "infoset_tasks" -> "管理待办"
        "infoset_settings" -> "应用设置"
        "calendar_query" -> "查询日程"
        "calendar_create" -> "添加日程"
        "clipboard_tool" -> "剪贴板"
        "mailbox_write_letter" -> "封存信件"
        "get_time_info" -> "查询时间"
        NowToolNames.POST,
        NowToolNames.INTERACT -> "此刻动态"
        else -> name.substringAfterLast("__").take(80).ifBlank { "工具调用" }
    }

internal fun UIMessagePart.Tool.displayName(): String {
    if (isProtectedVaultInvocation())
        return if (toolName == DIRECTORY && !isExecuted && !isPending) "工具目录" else "私密操作"
    if (toolName == "use_skill") {
        val name = (inputAsJson() as? JsonObject).field("name")?.takeIf {
            it.length in 1..64 && it.none(Char::isISOControl)
        }
        return if (name == null) "读取技能" else "use_skill → $name"
    }
    if (toolName != DIRECTORY) {
        val action =
            if (toolName == "infoset_reading" || toolName == "github_project_files" || toolName == "historical_import_github")
                (inputAsJson() as? JsonObject).field("action")
            else null
        return actionName(toolName, action)
    }
    val args = inputAsJson() as? JsonObject
    return when (args.field("action")) {
        "search" -> "查找工具"
        "describe" -> "查看工具说明"
        "catalog" -> "浏览工具目录"
        "delegate_read" -> "秘书查看"
        "delegate_execute" -> "秘书 · " + actionName(
            args.field("tool_name").orEmpty().take(100),
            (args?.get("arguments") as? JsonObject).field("action"),
        )
        "execute" ->
            actionName(
                args.field("tool_name").orEmpty(),
                (args?.get("arguments") as? JsonObject).field("action"),
            )
        else -> "工具目录"
    }
}

internal fun UIMessagePart.ServerTool.toolLine(live: Boolean): ToolLine {
    val phase =
        when (status) {
            ServerToolStatus.COMPLETED -> ToolPhase.Succeeded
            ServerToolStatus.FAILED -> ToolPhase.Failed
            ServerToolStatus.IN_PROGRESS -> if (live) ToolPhase.Running else ToolPhase.Unfinished
        }
    return ToolLine(actionName(toolName), phase)
}

private fun JsonElement?.reportsError(): Boolean =
    when (this) {
        null,
        JsonNull -> false
        is JsonPrimitive -> content.isNotBlank() && content !in setOf("false", "0", "null")
        is JsonObject -> isNotEmpty()
        is JsonArray -> isNotEmpty()
    }

/** A migration result may contain private provenance. Only show aggregate counters and decisions. */
private fun JsonObject.importLine(name: String, status: String?): ToolLine? {
    fun count(key: String) = field(key)?.toIntOrNull()?.takeIf { it >= 0 }
    val verified = count("verified")
    val total = count("total")
    val known = count("existing")
    return when (status) {
        "rescan_required" -> ToolLine(name, ToolPhase.NeedsReview, "需重新预检")
        "select_binding", "select_manifest", "incomplete" -> ToolLine(name, ToolPhase.NeedsReview, "需确认来源")
        "not_found", "binding_not_found" -> ToolLine(name, ToolPhase.Failed, "未找到来源")
        "rollback_unavailable" -> ToolLine(name, ToolPhase.NeedsReview, "无法撤销")
        "validation_failed" -> ToolLine(name, ToolPhase.Failed, "预检未通过")
        "verification_failed" -> ToolLine(name, ToolPhase.Failed, "核验未通过")
        "committed", "verified", "validated", "rolled_back" -> {
            if (get("error").reportsError() || count("failed") != 0) return null
            val summary = when (status) {
                "rolled_back" -> "已撤销"
                "validated" -> count("wouldInsert")?.let { "预计新增 $it" } ?: return null
                else -> {
                    if (total == null || total != verified) return ToolLine(name, ToolPhase.NeedsReview)
                    if (status == "verified") "已核验 $total"
                    else {
                        val added = count("inserted") ?: return null
                        if (known == null || added.toLong() + known != total.toLong()) return ToolLine(name, ToolPhase.NeedsReview)
                        "新增 $added · 已有 $known"
                    }
                }
            }
            ToolLine(name, ToolPhase.Succeeded, summary)
        }
        else -> null
    }
}

internal fun UIMessagePart.Tool.toolLine(live: Boolean, receipt: JsonElement? = null): ToolLine {
    val name = displayName()
    if (isPending) return ToolLine(name, ToolPhase.Pending)
    if (approvalState is ToolApprovalState.Denied) return ToolLine(name, ToolPhase.Denied)
    if (approvalState is ToolApprovalState.Answered) return ToolLine(name, ToolPhase.Answered)
    if (!isExecuted)
        return ToolLine(
            name,
            when {
                !live || finishedAt != null -> ToolPhase.Unfinished
                startedAt != null -> ToolPhase.Running
                else -> ToolPhase.Preparing
            },
        )
    if (isProtectedVaultInvocation()) return ToolLine(name, ToolPhase.Returned)
    val obj = (receipt ?: resultJson()) as? JsonObject
    val status = obj.field("status")?.lowercase()
    val directoryAction = if (toolName == DIRECTORY) (inputAsJson() as? JsonObject).field("action") else null
    if (directoryAction in setOf("delegate_read", "delegate_execute")) {
        if (obj.field("actor") != "secretary") return ToolLine(name, ToolPhase.NeedsReview, "委托回执未核实")
        val child = (obj?.get("results") as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonObject).field("status")?.lowercase()
        }
        val values = listOfNotNull(status) + child
        val denied = setOf("not_permitted", "permission_withdrawn", "secretary_not_selected")
        val failed = setOf("tool_error", "unavailable", "schema_invalid")
        val uncertain = setOf("permission_withdrawn_after_dispatch", "unavailable_verify_before_retry",
            "task_limit_or_expired", "empty_result", "use_direct_approval")
        val phase = when {
            values.isEmpty() -> ToolPhase.NeedsReview
            obj.field("summary_status") == "not_available" -> ToolPhase.NeedsReview
            values.all { it == "returned" } -> ToolPhase.Returned
            values.all { it in denied } -> ToolPhase.Denied
            values.all { it in failed } -> ToolPhase.Failed
            values.any { it in uncertain || it in denied || it in failed } -> ToolPhase.NeedsReview
            else -> ToolPhase.NeedsReview
        }
        return ToolLine(name, phase, if (phase == ToolPhase.Returned) "实际委托回执" else phase.label)
    }
    if (obj != null && obj.field("outcome") != "unknown" && forToolDisplay().toolName == "historical_import_github") {
        obj.importLine(name, status)?.let { return it }
    }
    val error = obj.field("error") ?: obj.field("code")
    val phase =
        when {
            obj.field("outcome") == "unknown" -> ToolPhase.NeedsReview
            status == "cancel_requested" -> ToolPhase.CancelRequested
            status == "interrupted" || status == "interrupted_before_dispatch" -> ToolPhase.Unfinished
            status == "cancelled" || status == "canceled" -> ToolPhase.Cancelled
            status == "denied" -> ToolPhase.Denied
            status in setOf("needs_user", "review_requires_user", "stale", "conflict") ->
                ToolPhase.NeedsReview
            status in
                setOf(
                    "failed",
                    "failure",
                    "error",
                    "timeout",
                    "actor_not_allowed",
                    "locked_by_user",
                ) ||
                obj?.get("error").reportsError() ||
                obj.field("success") == "false" ||
                obj.field("ok") == "false" ||
                obj.field("isError") == "true" ||
                obj.field("timedOut") == "true" ||
                (obj.field("exitCode")?.toIntOrNull() ?: 0) != 0 -> ToolPhase.Failed
            status in setOf("success", "ok", "completed", "done") ||
                obj.field("ok") == "true" ||
                obj.field("success") == "true" ||
                obj.field("exitCode") == "0" -> ToolPhase.Succeeded
            else -> ToolPhase.Returned
        }
    val caption =
        when (phase) {
            ToolPhase.NeedsReview -> if (obj.field("outcome") == "unknown") "结果待核对" else phase.label
            ToolPhase.Failed ->
                when {
                    error == "NO_PERMISSION" || status == "actor_not_allowed" -> "权限不足"
                    error in setOf("INVALID_ARGUMENT", "MISSING_REQUIRED", "INVALID_RANGE") ->
                        "参数有误"
                    status == "timeout" || obj.field("timedOut") == "true" -> "已超时"
                    else -> phase.label
                }
            ToolPhase.Returned,
            ToolPhase.Succeeded -> {
                val count =
                    listOf("items", "matches", "results", "hits", "sections").firstNotNullOfOrNull {
                        (obj?.get(it) as? JsonArray)?.size
                    }
                if (count == null) phase.label else "$count 条结果"
            }
            else -> phase.label
        }
    return ToolLine(name, phase, caption)
}

internal fun ThinkingStep.canFoldTool(): Boolean =
    when (this) {
        is ThinkingStep.ToolStep ->
            !tool.isPending &&
                !tool.isProtectedVaultInvocation() &&
                tool.forToolDisplay().toolName !in
                    setOf(
                        ASK_USER_TOOL_NAME,
                        QuestionnaireToolNames.PRESENT,
                        NowToolNames.POST,
                        NowToolNames.INTERACT,
                    )
        is ThinkingStep.ServerToolStep -> true
        is ThinkingStep.ReasoningStep -> true
        is ThinkingStep.NoticeStep -> false
    }

internal data class ToolGroup(val focus: Int, val count: Int, val failures: Int)

internal fun toolGroup(lines: List<ToolLine>): ToolGroup? {
    if (lines.size < 2 || lines.any { it.phase == ToolPhase.Pending }) return null
    val focus =
        listOf(
                ToolPhase.Running,
                ToolPhase.Preparing,
                ToolPhase.Failed,
                ToolPhase.NeedsReview,
                ToolPhase.CancelRequested,
                ToolPhase.Denied,
                ToolPhase.Unfinished,
            )
            .firstNotNullOfOrNull { phase ->
                lines.indexOfLast { it.phase == phase }.takeIf { it >= 0 }
            } ?: lines.lastIndex
    return ToolGroup(focus, lines.size, lines.count { it.phase == ToolPhase.Failed })
}
