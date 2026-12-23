package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import java.time.LocalTime
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.datastore.AutonomousActivityKind
import me.rerere.rikkahub.service.heartbeatAgenda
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
    private val conversationId: Uuid,
) {
    private fun JsonObject?.field(key: String) = (this?.get(key) as? JsonPrimitive)?.contentOrNull
    private val actor = assistant.id.toString()
    private val origin = event.metadata.field(WAKE_ACTOR)
    private val kinds = event.metadata.field(WAKE_ALLOWED).orEmpty().split(",").filter { it.isNotBlank() }.toSet()
    private val activityId = event.metadata.field(WAKE_ID).orEmpty()
    private val label = activityId.take(6)
    private val completed = AtomicInteger()
    private val failures = AtomicInteger()
    private val metadata = event.metadata
    private val window = metadata.field(WAKE_WINDOW)
    internal fun agenda(names: Set<String>) = heartbeatAgenda(
        allowed = AutonomousActivityKind.entries.filterTo(mutableSetOf()) { it.name in kinds },
        tools = names,
        diaryInbox = metadata.field(WAKE_DIARY) == "true",
        pendingInbox = metadata.field(WAKE_INBOX) == "true",
        turn = metadata.field(WAKE_ROTATION)?.toIntOrNull() ?: 0,
        roomCount = metadata.field(WAKE_ROOMS)?.toIntOrNull() ?: 0,
        taskCount = metadata.field(WAKE_TASKS)?.toIntOrNull() ?: 0,
    )

    private val calls = AtomicInteger()
    private val steps = AtomicInteger()

    internal val remainingSteps get() = (WAKE_STEP_LIMIT - steps.get()).coerceAtLeast(1)

    internal suspend fun checkLive(step: Boolean = false) {
        val settings = store.awaitLoaded()
        val current = requireNotNull(settings.getAssistantById(assistant.id))
        val policy = settings.activityPolicyFor(assistant.id)
        val clock = LocalTime.now()
        check((window == null || window == conversationId.toString()) && actor == origin && settings.assistantId == assistant.id && assistant.memoryId == current.memoryId &&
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
        val title = wakeActionTitle(tool.name, action)
        if (calls.incrementAndGet() > WAKE_TOOL_LIMIT) {
            calls.decrementAndGet()
            record("本轮已用完 $WAKE_TOOL_LIMIT 次调用", ActivityResult.RESTED)
            error("本次轻拍已到工具上限")
        }
        val result = try {
            tool.execute(raw)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (pending: ToolApprovalRequiredException) {
            calls.decrementAndGet() // Approval was revoked before dispatch.
            throw pending
        } catch (failure: Exception) {
            failures.incrementAndGet()
            record("调用未完成", ActivityResult.FAILED, tool.name, title)
            throw failure
        }
        val receipts = result.filterIsInstance<UIMessagePart.Text>().map { wakeOutcome(tool.name, action, it.text) }
        val outcome = receipts.firstOrNull { it.failed } ?: receipts.firstOrNull()
            ?: WakeOutcome(if (result.isEmpty()) "调用结束，未返回内容" else "收到工具返回", failed = result.isEmpty())
        if (outcome.failed) failures.incrementAndGet()
        else if (completed.incrementAndGet() == 1) {
            // Reserve one daily activity on the first receipt, even across approval or a process exit.
            settle(ActivityResult.SUCCEEDED, "首个回执 · $title")
        }
        record(outcome.summary, if (outcome.failed) ActivityResult.FAILED else ActivityResult.SUCCEEDED,
            tool.name, title)
        result
    })

    internal suspend fun finish(waiting: Boolean, spoke: Boolean, stepLimit: Boolean) {
        val (result, message) = when {
            waiting -> return record("等待你确认工具操作", ActivityResult.RESTED)
            stepLimit -> ActivityResult.FAILED to "已到步数上限 · 收到 ${completed.get()} 次回执，后续未核对"
            completed.get() > 0 && failures.get() > 0 ->
                ActivityResult.FAILED to "收到 ${completed.get()} 次回执 · ${failures.get()} 次未完成"
            completed.get() > 0 -> ActivityResult.SUCCEEDED to "收到 ${completed.get()} 次行动回执"
            calls.get() > 0 -> ActivityResult.FAILED to "本次未收到成功回执"
            spoke -> ActivityResult.SUCCEEDED to "已在叙说回复"
            else -> ActivityResult.RESTED to "本次休息，未执行工具"
        }
        if (calls.get() == 0 || stepLimit || failures.get() > 0 && completed.get() > 0) record(message, result)
        settle(result, message)
    }

    internal suspend fun interrupted(cancelled: Boolean) {
        val result = if (cancelled) ActivityResult.CANCELLED else ActivityResult.FAILED
        val detail = if (cancelled) "本轮已打断" else "本轮运行中断"
        if (completed.get() > 0) record("$detail · 已有回执请先核对", result)
        else settle(result, detail)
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

    private suspend fun record(
        summary: String, result: ActivityResult, tool: String = "", title: String = "轻拍行动",
    ) {
        try {
            if (!home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) return
            val category = when {
                tool.startsWith("memory_") -> ActivityCategory.MEMORY
                tool.startsWith("mailbox_") -> ActivityCategory.MAIL
                tool == "infoset_reading" -> ActivityCategory.READING
                tool == "infoset_favorites" || tool.startsWith("infoset_habitat_") -> ActivityCategory.ROOM
                tool == "infoset_add_prize" ||
                    tool.startsWith("mcp__") && isWakeGame(tool.removePrefix("mcp__").substringBefore("__")) ->
                    ActivityCategory.GAME
                tool.startsWith("github_") || tool == "infoset_tasks" ||
                    tool == "infoset_agenda" -> ActivityCategory.WORK
                else -> ActivityCategory.SYSTEM
            }
            home.recordInstantActivity(category = category, title = title,
                summary = "$label · $title · $summary", executionSource = WAKE_ACTION, result = result,
                relatedKind = "assistant", relatedRef = actor)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Receipt storage must never replay a completed write. */ }
    }
}
