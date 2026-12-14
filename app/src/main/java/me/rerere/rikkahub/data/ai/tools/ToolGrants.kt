package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import kotlinx.serialization.json.Json
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import java.io.File
import java.util.UUID

@kotlinx.serialization.Serializable
internal data class GrantBook(val keys: Set<GrantKey> = emptySet(), val audit: List<String> = emptyList())

/** Device-local authorization. Never included in exported prompts, settings or conversation backups. */
internal object ToolGrants {
    private val fileId = UUID.nameUUIDFromBytes("tool-grants-v1".toByteArray())
    private var saved: GrantBook? = null
    private val sessions = mutableSetOf<GrantKey>()
    private fun store(
        context: Context
    ) = EncryptedSnapshotStore(File(context.noBackupFilesDir, "grants"), GrantBook.serializer())

    @Synchronized
    fun read(context: Context): GrantBook {
        val book = saved ?: runCatching { store(context).read(fileId) }.getOrDefault(GrantBook()).also { saved = it }
        return book.copy(keys = book.keys + sessions)
    }

    @Synchronized
    fun record(context: Context, key: GrantKey, event: String) {
        val current = read(context)
        val keys = when (event) {
            "批准" -> current.keys + key
            "撤销" -> current.keys - key
            else -> current.keys
        }
        val entry = "${key.actor}|${java.text.DateFormat.getDateTimeInstance().format(
            java.util.Date()
        )} · ${key.project ?: "无项目"} · $event · ${key.target.tool} / ${key.target.action} · ${key.target.scope}"
        val next =
            GrantBook(keys.filterTo(mutableSetOf()) { it.session == null }, (listOf(entry) + current.audit).take(100))
        store(context).write(fileId, next)
        sessions.clear()
        sessions.addAll(keys.filter { it.session != null })
        saved = next
    }

    @Synchronized
    fun endSession(id: String) {
        sessions.removeAll { it.session == id }
    }

    @Synchronized
    private fun consume(context: Context, key: GrantKey, session: String): Boolean {
        val allowed = read(context).keys
        val matched = listOf(key.copy(session = session), key).firstOrNull { it in allowed } ?: return false
        record(context, matched, "使用")
        return true
    }

    fun protect(context: Context, assistant: Assistant, project: String?, session: String, tool: Tool): Tool =
        tool.copy(needsApproval = { raw ->
            val target = grantTarget(tool.name, raw)
            when {
                danger(tool.name, raw) -> true
                target == null -> tool.needsApproval(raw)
                else -> {
                    val key = GrantKey(assistant.id.toString(), project, assistant.memoryId, target)
                    !consume(context, key, session)
                }
            }
        })
}
