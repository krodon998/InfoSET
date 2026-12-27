package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.ExecutionApproval
import me.rerere.ai.core.Tool
import me.rerere.ai.core.ToolApprovalRequiredException
import me.rerere.rikkahub.data.repository.ConnectedToolCall
import me.rerere.rikkahub.data.ai.tools.local.ASK_USER_TOOL_NAME

/** The selected partner can use connected tools. Never manufacture answers to interactive questions. */
internal object HomeToolAccess {
    private fun preferences(context: Context) =
        context.getSharedPreferences("paired-tool-access-v1", Context.MODE_PRIVATE)

    fun enabled(context: Context, actor: String): Boolean =
        preferences(context).getBoolean(actor, false)

    fun set(context: Context, actor: String, value: Boolean) =
        preferences(context).edit().putBoolean(actor, value).apply()

    @Synchronized
    fun initialize(context: Context, actor: String) {
        if (actor.isBlank()) return
        val prefs = preferences(context)
        if (!prefs.contains("initialPartner")) {
            val edit = prefs.edit().putString("initialPartner", actor)
            if (!prefs.contains(actor)) edit.putBoolean(actor, true)
            edit.apply()
        }
    }

    fun bind(original: Tool, scoped: Tool, authorized: () -> Boolean): Tool {
        if (original.name == ASK_USER_TOOL_NAME) return scoped
        fun isFixedReadSchedule(input: kotlinx.serialization.json.JsonElement) =
            original.name == "infoset_tasks" &&
                ((input as? JsonObject)?.get("action") as? JsonPrimitive)?.content in
                    setOf("schedule_fixed_task_review", "schedule_fixed_mcp_read")
        return scoped.copy(
            // An approved operation now is not permission to read another record later.
            // Even a connected partner must obtain a real one-shot decision for this schedule.
            needsApproval = { input -> isFixedReadSchedule(input) || !authorized() && scoped.needsApproval(input) },
            // Removing a prompt must not make a write eligible for automatic replay.
            executionPolicy = { input -> original.executionPolicyFor(input) },
            execute = { input ->
                currentCoroutineContext().ensureActive()
                if (isFixedReadSchedule(input)) {
                    if (currentCoroutineContext()[ExecutionApproval]?.approved != true)
                        throw ToolApprovalRequiredException()
                    check(authorized()) { "工具直连已关闭" }
                    // Keep only explicit persisted capabilities: no ephemeral ConnectedToolCall
                    // and no manufactured approval for a background plan.
                    scoped.execute(input)
                } else if (authorized()) {
                    // Retain only this operation's permission, never private arguments or a global grant.
                    val handoffWork = original.name == "infoset_vault_intent" &&
                        (input as? JsonObject)?.get("action") == JsonPrimitive("handoff_work")
                    val call = ConnectedToolCall(original.name, handoffWork, authorized)
                    withContext(ExecutionApproval(true) + call) {
                        check(authorized()) { "工具直连已关闭" }
                        scoped.execute(input)
                    }
                } else scoped.execute(input)
            },
        )
    }
}
