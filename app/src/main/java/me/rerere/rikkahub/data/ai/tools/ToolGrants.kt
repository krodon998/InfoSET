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

    fun record(context: Context, key: GrantKey, event: String) = recordAll(context, listOf(key to event))

    @Synchronized
    fun recordAll(context: Context, changes: List<Pair<GrantKey, String>>) {
        val current = read(context)
        val keys = current.keys.toMutableSet()
        val stamp = java.text.DateFormat.getDateTimeInstance().format(java.util.Date())
        val entries = changes.map { (key, event) ->
            when (event) {
                "批准" -> keys.add(key)
                "撤销" -> keys.remove(key)
            }
            "${key.actor}|$stamp · ${key.project ?: "无项目"} · $event · ${key.target.tool} / ${key.target.action} · ${key.target.scope}"
        }
        val next = GrantBook(keys.filterTo(mutableSetOf()) { it.session == null },
            (entries.asReversed() + current.audit).take(100))
        store(context).write(fileId, next)
        sessions.clear()
        sessions.addAll(keys.filter { it.session != null })
        saved = next
    }

    @Synchronized
    fun auditLate(context: Context, actor: String, generation: String, status: String) {
        val book = read(context)
        val stamp = java.text.DateFormat.getDateTimeInstance().format(java.util.Date())
        val entry = "$actor|$stamp · 中断后的回执 · ${generation.take(8)} · $status"
        val next = GrantBook(book.keys.filterTo(mutableSetOf()) { it.session == null }, (listOf(entry) + book.audit).take(100))
        store(context).write(fileId, next)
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
