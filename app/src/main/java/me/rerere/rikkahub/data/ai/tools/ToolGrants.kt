package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import me.rerere.ai.core.ExecutionApproval
import me.rerere.ai.core.Tool
import me.rerere.ai.core.ToolApprovalRequiredException
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class GrantBook(
    val keys: Set<GrantKey> = emptySet(),
    val audit: List<String> = emptyList(),
)

/**
 * Device-local authorization. Never included in exported prompts, settings or conversation backups.
 */
internal object ToolGrants {
    private val fileId = UUID.nameUUIDFromBytes("tool-grants-v1".toByteArray())
    private var instance: GrantLedger? = null

    @Synchronized
    internal fun ledger(context: Context): GrantLedger {
        instance?.let {
            return it
        }
        return open(File(context.noBackupFilesDir, "grants")).also { instance = it }
    }

    internal fun open(directory: File): GrantLedger {
        val store = EncryptedSnapshotStore(directory, GrantBook.serializer())
        return GrantLedger(
            load = {
                try {
                    store.read(fileId)
                } catch (missing: FileNotFoundException) {
                    if (File(directory, "$fileId.snapshot").exists()) throw missing
                    GrantBook()
                }
            },
            save = { store.write(fileId, it) },
        )
    }

    fun recordAll(context: Context, changes: List<Pair<GrantKey, String>>) =
        ledger(context).recordAll(changes)

    fun auditLate(context: Context, actor: String, generation: String, status: String) =
        ledger(context).auditLate(actor, generation, status)

    @Synchronized
    fun endSession(id: String) {
        instance?.endSession(id)
    }

    fun protect(
        context: Context,
        assistant: Assistant,
        project: String?,
        session: String,
        tool: Tool,
    ): Tool =
        ledger(context).protect(assistant.id.toString(), project, assistant.memoryId, session, tool)
}

/**
 * Lookups are read-only. Only the dispatch boundary consumes and audits a standing grant. The same
 * lock covers revocation, the final check and recording the dispatch.
 */
internal class GrantLedger(
    private val load: () -> GrantBook,
    private val save: (GrantBook) -> Unit,
) {
    private var current: GrantBook? = null
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()

    @Synchronized
    fun read(): GrantBook =
        current
            ?: load()
                .let { saved ->
                    saved.copy(keys = saved.keys.filterTo(linkedSetOf()) { it.session == null })
                }
                .also { current = it }

    private fun write(keys: Set<GrantKey>, audit: List<String>) {
        val next = GrantBook(keys, audit.take(100))
        save(next.copy(keys = keys.filterTo(linkedSetOf()) { it.session == null }))
        current = next
        changes.value++
    }

    @Synchronized
    fun recordAll(events: List<Pair<GrantKey, String>>) {
        if (events.isEmpty()) return
        val book = read()
        val keys = book.keys.toMutableSet()
        val stamp = java.text.DateFormat.getDateTimeInstance().format(java.util.Date())
        val entries =
            events.map { (key, event) ->
                when (event) {
                    "批准" -> {
                        if (key.session == null) keys.removeAll { it.copy(session = null) == key }
                        if (key.copy(session = null) !in keys) keys.add(key)
                    }
                    "撤销" -> {
                        // A prior, narrower session approval must not silently survive revoking
                        // the permanent grant for this exact actor, library, project and target.
                        if (key.session == null) keys.removeAll { it.copy(session = null) == key }
                        else keys.remove(key)
                    }
                }
                val lifetime = if (key.session == null) "" else " · 会话 ${key.session}"
                "${key.actor}|$stamp · ${key.project ?: "无项目"}$lifetime · $event · " +
                    "${key.target.tool} / ${key.target.action} · ${key.target.label}"
            }
        write(keys, entries.asReversed() + book.audit)
    }

    @Synchronized
    fun auditLate(actor: String, generation: String, status: String) {
        val book = read()
        val stamp = java.text.DateFormat.getDateTimeInstance().format(java.util.Date())
        val entry = "$actor|$stamp · 中断后的回执 · ${generation.take(8)} · $status"
        write(book.keys, listOf(entry) + book.audit)
    }

    @Synchronized
    fun endSession(id: String) {
        val book = current ?: return
        if (book.keys.none { it.session == id }) return
        current = book.copy(keys = book.keys.filterNotTo(linkedSetOf()) { it.session == id })
        changes.value++
    }

    @Synchronized
    private fun allowed(key: GrantKey, session: String, dispatch: Boolean): Boolean {
        return try {
            val keys = read().keys
            val matched =
                if (key in keys) key
                else key.copy(session = session).takeIf { it in keys } ?: return false
            if (dispatch) recordAll(listOf(matched to "使用"))
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A temporarily unreadable keystore must never erase the durable grant book
            // or authorize a write that hasn't received a dispatch receipt.
            false
        }
    }

    fun protect(
        actor: String,
        project: String?,
        library: String,
        session: String,
        tool: Tool,
    ): Tool {
        fun requiresDecision(raw: JsonElement, dispatch: Boolean): Boolean {
            val target = grantTarget(tool.name, raw)
            if (target != null)
                return !allowed(GrantKey(actor, project, library, target), session, dispatch)
            // Incomplete or malformed scopes must not fall through to a read tool's permissive
            // default.
            return tool.name == "github_project_files" ||
                danger(tool.name, raw) ||
                tool.needsApproval(raw)
        }
        return tool.copy(
            needsApproval = { requiresDecision(it, dispatch = false) },
            execute = { raw ->
                val decision = currentCoroutineContext()[ExecutionApproval]
                if (decision?.approved != true && requiresDecision(raw, dispatch = true)) {
                    throw ToolApprovalRequiredException()
                }
                currentCoroutineContext().ensureActive()
                tool.execute(raw)
            },
        )
    }
}
