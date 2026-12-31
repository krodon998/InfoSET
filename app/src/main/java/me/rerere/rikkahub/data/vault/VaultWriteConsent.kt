package me.rerere.rikkahub.data.vault

import android.content.Context
import android.util.AtomicFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.utils.SecretCipher
import java.io.File
import java.util.UUID
import kotlin.uuid.Uuid

internal const val JOURNAL_SCOPE = "infoset_vault_append:journal"

// No text, key, or bearer token is retained. A cold start sees unresolved POSTs as uncertain.
internal class DeviceWriteLedger(context: Context) : WriteLedger {
    private val root = File(context.noBackupFilesDir, "local-vault-write-receipts-v1")

    override fun lookup(id: UUID): StoredWrite? {
        val file = AtomicFile(File(root, id.toString()))
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        val values = SecretCipher.decrypt(file.readFully().decodeToString()).split('|')
        check(values.size == 4 && values[0] == id.toString())
        return StoredWrite(values[1], values[2].takeIf { it.isNotEmpty() }?.let(UUID::fromString), values[3].toLong())
    }

    override fun save(id: UUID, value: StoredWrite) {
        check(root.isDirectory || root.mkdirs())
        val bytes = SecretCipher.encrypt("$id|${value.operation}|${value.ref ?: ""}|${value.time}").toByteArray()
        val file = AtomicFile(File(root, id.toString()))
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        check(lookup(id) == value)
    }
}

internal enum class WriteChoice { DENY, ONCE, ALWAYS }

internal class WritePrompt(val actor: Uuid, val chat: Uuid, val kind: VaultRecordKind, val ownJournal: Boolean) {
    val answer = CompletableDeferred<WriteChoice>()
}

internal suspend fun DaddyHomeRepository.journalGrant(actor: Uuid): String? {
    val now = System.currentTimeMillis()
    return observeGrants().first().firstOrNull {
        it.capability == DaddyCapability.PRIVATE_VAULT_APPEND.name && it.scopeType == JOURNAL_SCOPE &&
            it.scopeValue == actor.toString() && it.revokedAt == null && (it.expiresAt ?: Long.MAX_VALUE) > now
    }?.id
}

internal object VaultWriteConsent {
    val pending = MutableStateFlow<WritePrompt?>(null)
    private var engine: VaultWriteEngine? = null

    @Synchronized
    fun engine(context: Context): VaultWriteEngine =
        engine ?: VaultWriteEngine(DeviceWriteLedger(context)).also { engine = it }

    suspend fun ask(prompt: WritePrompt): WriteChoice {
        val foreground = withContext(Dispatchers.Main.immediate) {
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        if (!foreground || !pending.compareAndSet(null, prompt)) return WriteChoice.DENY
        return try {
            withTimeoutOrNull(45_000L) { prompt.answer.await() } ?: WriteChoice.DENY
        } finally {
            pending.compareAndSet(prompt, null)
        }
    }
}
