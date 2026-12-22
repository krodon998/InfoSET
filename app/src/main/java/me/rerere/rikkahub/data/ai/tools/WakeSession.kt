package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.ai.core.Tool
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
    private val label = event.metadata.field(WAKE_ID).orEmpty().take(6)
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
        if (step) check(steps.incrementAndGet() <= 6) { "本轮轻拍已到模型步数上限" }
    }

    internal fun accepts(name: String) = wakeAllows(kinds, name, discovery = true)

    internal fun wrap(tool: Tool): Tool = tool.copy(execute = { raw ->
        checkLive()
        val action = (raw as? JsonObject).field("action")
        check(wakeAllows(kinds, tool.name, action)) { "本次轻拍未开放这项操作" }
        check(calls.incrementAndGet() <= 4) { "本次轻拍已到工具上限" }
        val result = try {
            tool.execute(raw)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            record(tool.name + " · 调用未完成", ActivityResult.FAILED)
            throw failure
        }
        val text = (result.singleOrNull() as? UIMessagePart.Text)?.text
        val receipt = text?.takeIf { it.length <= 16384 && it.trimStart().startsWith("{") }
            ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        val failed = receipt.field("success") == "false" || receipt.field("isError") == "true" ||
            receipt.field("status")?.lowercase() in setOf("failed", "error", "denied", "rejected") ||
            receipt?.get("error")?.let { it !is JsonNull } == true
        val affected = if (tool.name == "memory_dream_sweep") receipt.field("affected")?.toIntOrNull() else null
        val summary = when {
            failed -> "返回失败"
            affected != null -> "涉及 $affected 条记忆"
            result.isEmpty() -> "调用结束，未返回内容"
            else -> "收到工具返回"
        }
        record(tool.name + " · " + summary, if (failed) ActivityResult.FAILED else ActivityResult.SUCCEEDED)
        result
    })

    internal suspend fun finish(waiting: Boolean, spoke: Boolean) {
        when {
            waiting -> record("等待你确认工具操作", ActivityResult.RESTED)
            calls.get() == 0 && spoke -> record("已在叙说回复", ActivityResult.SUCCEEDED)
            calls.get() == 0 -> record("本次休息，未执行工具", ActivityResult.RESTED)
        }
    }

    private suspend fun record(summary: String, result: ActivityResult) {
        try {
            if (!home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) return
            home.recordInstantActivity(category = ActivityCategory.SYSTEM, title = "轻拍行动",
                summary = "$label · $summary", executionSource = WAKE_ACTION, result = result,
                relatedKind = "assistant", relatedRef = actor)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Receipt storage must never replay a completed write. */ }
    }
}
