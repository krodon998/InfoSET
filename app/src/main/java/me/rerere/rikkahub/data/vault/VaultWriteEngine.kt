package me.rerere.rikkahub.data.vault

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.VaultWriteError
import me.rerere.ai.core.validAppendArguments
import me.rerere.ai.core.vaultWriteReceipt
import java.util.UUID

internal data class WriteTicket(val id: UUID, val kind: String, val includeRecord: Boolean) {
    val operation get() = "$kind/$includeRecord"
}

internal data class StoredWrite(val operation: String, val ref: UUID? = null, val time: Long = 0)

internal interface WriteLedger {
    fun lookup(id: UUID): StoredWrite?
    fun save(id: UUID, value: StoredWrite)
}

internal class WriteDenied(val error: VaultWriteError) : Exception()

// Keep the reservation when the transport loses the response. A retry must never create a
// second ciphertext for an operation whose first outcome cannot be determined.
internal class VaultWriteEngine(
    private val ledger: WriteLedger,
    private val timeoutMs: Long = 150_000L,
) {
    private val serial = Mutex()

    suspend fun submit(
        actor: String,
        args: JsonObject?,
        capable: suspend () -> Boolean,
        routed: () -> Boolean,
        approve: suspend () -> Boolean,
        writable: suspend () -> Boolean,
        generate: suspend () -> String,
        append: suspend (WriteTicket, String) -> UUID,
    ): String {
        if (args == null || !validAppendArguments(args)) return VaultWriteError.INVALID_ARGUMENT.json()
        val key = args["requestId"]?.jsonPrimitive?.content ?: UUID.randomUUID().toString()
        val ticket = WriteTicket(
            UUID.nameUUIDFromBytes("infoset_vault_append/$actor/$key".toByteArray()),
            args.getValue("kind").jsonPrimitive.content,
            args["use_authorized_record"] == JsonPrimitive(true),
        )
        return try {
            withTimeoutOrNull(timeoutMs) {
                if (!capable()) return@withTimeoutOrNull VaultWriteError.CAPABILITY_MISSING.json()
                if (!routed()) return@withTimeoutOrNull VaultWriteError.PRIVATE_MODEL_UNAVAILABLE.json()
                serial.withLock {
                    if (!approve()) return@withLock VaultWriteError.APPROVAL_REQUIRED.json()
                    ledger.lookup(ticket.id)?.let { old ->
                        return@withLock when {
                            old.operation != ticket.operation -> VaultWriteError.REQUEST_CONFLICT.json()
                            old.ref == null -> VaultWriteError.WRITE_UNCONFIRMED.json()
                            else -> vaultWriteReceipt(old.ref, old.time)
                        }
                    }
                    if (!writable()) return@withLock VaultWriteError.VAULT_LOCKED.json()
                    currentCoroutineContext().ensureActive()
                    val draft = generate()
                    currentCoroutineContext().ensureActive()
                    if (!capable()) return@withLock VaultWriteError.CAPABILITY_MISSING.json()
                    if (!writable()) return@withLock VaultWriteError.VAULT_LOCKED.json()
                    ledger.save(ticket.id, StoredWrite(ticket.operation))
                    currentCoroutineContext().ensureActive()
                    val ref = append(ticket, draft)
                    currentCoroutineContext().ensureActive()
                    val time = System.currentTimeMillis()
                    ledger.save(ticket.id, StoredWrite(ticket.operation, ref, time))
                    vaultWriteReceipt(ref, time)
                }
            } ?: VaultWriteError.TIMEOUT.json()
        } catch (e: CancellationException) {
            throw e
        } catch (e: WriteDenied) {
            e.error.json()
        } catch (_: java.net.SocketTimeoutException) {
            VaultWriteError.TIMEOUT.json()
        } catch (_: Exception) {
            VaultWriteError.WRITE_UNCONFIRMED.json()
        }
    }
}
