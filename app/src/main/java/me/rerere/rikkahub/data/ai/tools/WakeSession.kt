package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.ai.core.Tool
import me.rerere.ai.core.ToolApprovalRequiredException
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.service.AIRE_NUDGE_EXECUTION_SOURCE
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.activityPolicyFor
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.service.isAireNudgeActiveMinute

class WakeSession internal constructor(
    private val context: Context,
    private val assistant: Assistant,
    private val home: DaddyHomeRepository,
    private val store: SettingsStore,
    event: UIMessagePart.Notice,
) {
    private fun JsonObject?.field(key: String) = (this?.get(key) as? JsonPrimitive)?.contentOrNull
    private val actor = assistant.id.toString()
    private val origin = event.metadata.field(WAKE_ACTOR)
    private val kinds = event.metadata.field(WAKE_ALLOWED).orEmpty().split(",").filter { it.isNotBlank() }.toSet()
    private val activityId = event.metadata.field(WAKE_ID).orEmpty()
    private val label = activityId.take(6)
    private val completed = AtomicInteger()
    internal val target = event.metadata.field(WAKE_TARGET).orEmpty()
    private val calls = AtomicInteger()
    private val steps = AtomicInteger()

    internal suspend fun checkLive(step: Boolean = false) {
        val settings = store.awaitLoaded()
        val current = requireNotNull(settings.getAssistantById(assistant.id))
        val policy = settings.activityPolicyFor(assistant.id)
        val clock = LocalTime.now()
        check(actor == origin && settings.assistantId == assistant.id && assistant.memoryId == current.memoryId &&
            context.getSharedPreferences("narration-wake", Context.MODE_PRIVATE).getBoolean(actor, false) &&
            policy.enabled && !policy.paused && kinds.isNotEmpty() &&
            policy.allowedKinds.map { it.name }.containsAll(kinds) &&
            isAireNudgeActiveMinute(clock.hour * 60 + clock.minute, policy.activeStartMinutes, policy.activeEndMinutes)
        ) { "本轮轻拍已暂停或授权发生变化" }
        for (cap in listOf(DaddyCapability.BACKGROUND_WAKE, DaddyCapability.ACTIVITY_JOURNAL_WRITE,
            DaddyCapability.ARCHIVE_READ, DaddyCapability.TOOL_EXECUTE)) home.requireCapability(cap)
        val journal = home.observeActivity(activityId).first()
        check(journal != null && journal.executionSource == AIRE_NUDGE_EXECUTION_SOURCE &&
            journal.relatedKind == "assistant" && journal.relatedRef == actor &&
            (journal.result == ActivityResult.RUNNING.name ||
                journal.result == ActivityResult.SUCCEEDED.name && completed.get() > 0)) {
            "这次轻拍已结束或来源已变更"
        }
        if (step) check(steps.incrementAndGet() <= WAKE_STEP_LIMIT) { "本轮轻拍已到模型步数上限" }
    }

    internal fun accepts(name: String) = wakeAllows(kinds, name, discovery = true)

    internal fun wrap(tool: Tool): Tool = tool.copy(parameters = {
        wakeSchema(kinds, tool.name, tool.parameters())
    }, execute = { raw ->
        checkLive()
        val action = (raw as? JsonObject).field("action")
        check(wakeAllows(kinds, tool.name, action)) { "本次轻拍未开放这项操作" }
        val current = requireNotNull(store.awaitLoaded().getAssistantById(assistant.id))
        if (tool.name.startsWith("mailbox_")) check(LocalToolOption.Mailbox in current.localTools) { "信箱已关闭" }
        if (tool.name.startsWith("memory_")) check(current.enableMemory) { "记忆已关闭" }
        check(calls.incrementAndGet() <= WAKE_TOOL_LIMIT) { "本次轻拍已到工具上限" }
        val result = try {
            tool.execute(raw)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (pending: ToolApprovalRequiredException) {
            throw pending
        } catch (failure: Exception) {
            record(tool.name + " · 调用未完成", ActivityResult.FAILED)
            throw failure
        }
        val receipts = result.filterIsInstance<UIMessagePart.Text>().map { wakeOutcome(tool.name, action, it.text) }
        val outcome = receipts.firstOrNull { it.failed } ?: receipts.firstOrNull()
            ?: WakeOutcome(if (result.isEmpty()) "调用结束，未返回内容" else "收到工具返回", failed = result.isEmpty())
        if (!outcome.failed && completed.incrementAndGet() == 1) {
            settle(ActivityResult.SUCCEEDED, "收到行动回执 · " + tool.name)
        }
        record(tool.name + " · " + outcome.summary, if (outcome.failed) ActivityResult.FAILED else ActivityResult.SUCCEEDED)
        result
    })

    internal suspend fun finish(waiting: Boolean, spoke: Boolean) {
        val (result, message) = when {
            waiting -> return record("等待你确认工具操作", ActivityResult.RESTED)
            completed.get() > 0 -> ActivityResult.SUCCEEDED to "收到行动回执"
            calls.get() > 0 -> ActivityResult.FAILED to "本次未收到成功回执"
            spoke -> ActivityResult.SUCCEEDED to "已在叙说回复"
            else -> ActivityResult.RESTED to "本次休息，未执行工具"
        }
        if (calls.get() == 0) record(message, result)
        settle(result, message)
    }

    // Count a whole wake once, including after an approval resume or several successful calls.
    private suspend fun settle(result: ActivityResult, summary: String) {
        try {
            val row = home.observeActivity(activityId).first() ?: return
            if (row.executionSource != AIRE_NUDGE_EXECUTION_SOURCE || row.relatedRef != actor ||
                row.result != ActivityResult.RUNNING.name) return
            home.finishAssistantActivity(actor, activityId, result, summary = "$label · $summary")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { /* A journal error must never replay the action. */ }
    }

    private suspend fun record(summary: String, result: ActivityResult) {
        try {
            if (!home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) return
            val category = when {
                summary.startsWith("memory_") -> ActivityCategory.MEMORY
                summary.startsWith("mailbox_") -> ActivityCategory.MAIL
                summary.startsWith("infoset_reading ") -> ActivityCategory.READING
                summary.startsWith("infoset_favorites ") || summary.startsWith("infoset_habitat_") -> ActivityCategory.ROOM
                summary.startsWith("infoset_add_prize ") ||
                    summary.startsWith("mcp__") && isWakeGame(summary.removePrefix("mcp__").substringBefore("__")) ->
                    ActivityCategory.GAME
                summary.startsWith("github_") || summary.startsWith("infoset_tasks ") ||
                    summary.startsWith("infoset_agenda ") -> ActivityCategory.WORK
                else -> ActivityCategory.SYSTEM
            }
            home.recordInstantActivity(category = category, title = "轻拍行动",
                summary = "$label · $summary", executionSource = WAKE_ACTION, result = result,
                relatedKind = "assistant", relatedRef = actor)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Receipt storage must never replay a completed write. */ }
    }
}
