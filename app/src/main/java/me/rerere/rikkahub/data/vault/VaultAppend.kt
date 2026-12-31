package me.rerere.rikkahub.data.vault

import me.rerere.rikkahub.data.ai.prompts.TaskPrompt

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.VaultWriteError
import me.rerere.ai.core.isJournalOnly
import me.rerere.ai.core.validAppendArguments
import me.rerere.rikkahub.data.repository.ActivityCategory
import me.rerere.rikkahub.data.repository.ActivityResult
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import java.util.UUID

// Hosts without Android UI can use only an already-authorized, binding-specific lease.
internal fun ephemeralWriteEngine() = VaultWriteEngine(object : WriteLedger {
    private val writes = mutableMapOf<UUID, StoredWrite>()
    override fun lookup(id: UUID) = writes[id]
    override fun save(id: UUID, value: StoredWrite) {
        writes[id] = value
    }
})

internal suspend fun executeVaultAppend(
    args: JsonObject?,
    home: DaddyHomeRepository,
    brain: VaultBrain?,
    android: Context?,
    engine: VaultWriteEngine,
    context: suspend () -> String,
    written: (PrivateVaultRef) -> Unit,
): String {
    if (args == null || !validAppendArguments(args)) return VaultWriteError.INVALID_ARGUMENT.json()
    val kind = VaultRecordKind.valueOf(args.getValue("kind").jsonPrimitive.content.uppercase())
    val include = args["use_authorized_record"] == JsonPrimitive(true)
    val ownJournal = isJournalOnly(args)
    // PRIVATE_VAULT_WRITE is the product name of the existing append-only capability.
    val capability = DaddyCapability.PRIVATE_VAULT_APPEND
    val binding = brain?.binding
    var approvalId: String? = null
    var grants: Set<String>? = null
    var lease: VaultActorLease? = null
    var source: VaultActorLease? = null

    suspend fun checkApproval() {
        currentCoroutineContext().ensureActive()
        if (approvalId != null && home.journalGrant(checkNotNull(binding).actor) != approvalId) {
            throw WriteDenied(VaultWriteError.APPROVAL_REQUIRED)
        }
        if (include) {
            val reader = source
            if (reader == null || reader.binding != binding || reader.read == null ||
                reader !== VaultActorSession.reading.value || !reader.active(home)) {
                throw WriteDenied(VaultWriteError.SOURCE_NOT_AUTHORIZED)
            }
        }
    }

    suspend fun writable(): Boolean {
        checkApproval()
        val active = lease ?: return false
        return active === VaultActorSession.writing.value && active.binding == binding &&
            active.capability == capability && active.append != null && active.active(home)
    }

    var posted = false
    val status = engine.submit(
        actor = binding?.actor.toString(),
        args = args,
        capable = {
            val current = activeVaultGrants(home, capability)
            if (grants == null) grants = current
            current != null && current == grants
        },
        routed = { brain != null },
        approve = {
            val who = checkNotNull(binding)
            source = if (include) VaultActorSession.reading.value else null
            if (ownJournal) approvalId = home.journalGrant(who.actor)
            if (android == null) {
                VaultActorSession.writing.value?.binding == who
            } else if (approvalId != null || (currentCoroutineContext()[me.rerere.ai.core.ExecutionApproval]?.approved == true &&
                me.rerere.rikkahub.data.ai.tools.HomeToolAccess.enabled(android, who.actor.toString()))) {
                true
            } else {
                when (VaultWriteConsent.ask(WritePrompt(who.actor, who.chat, kind, ownJournal))) {
                    WriteChoice.DENY -> false
                    WriteChoice.ONCE -> true
                    WriteChoice.ALWAYS -> if (ownJournal) {
                        home.grant(capability, JOURNAL_SCOPE, who.actor.toString())
                        approvalId = home.journalGrant(who.actor)
                        approvalId != null
                    } else {
                        false
                    }
                }
            }
        },
        writable = {
            checkApproval()
            if (lease == null) {
                if (android != null && !VaultToolAccess.obtain(android, home, checkNotNull(binding), capability)) {
                    throw WriteDenied(VaultWriteError.VAULT_LOCKED)
                }
                lease = VaultActorSession.writing.value
            }
            writable()
        },
        generate = {
            val recent = context()
            val input = if (include) {
                val reader = checkNotNull(source?.read)
                val record = reader.read(reader.ref)
                check(record.ref == reader.ref)
                recent + "\n\n获准参考的私密记录：\n" + record.plaintext
            } else {
                recent
            }
            if (!writable()) throw WriteDenied(VaultWriteError.VAULT_LOCKED)
            try {
                checkNotNull(brain).run(
                    brain.instruction(TaskPrompt.valueOf("PRIVATE_" + kind.name), "你是 Aire。根据本次对话片段，以第一人称写自己的私密 ${kind.name.lowercase()}。只输出记录正文，使用对话的语言。"),
                    input,
                ).also { check(it.isNotBlank() && it.length <= 80_000) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: java.net.SocketTimeoutException) {
                throw e
            } catch (_: Exception) {
                throw WriteDenied(VaultWriteError.PRIVATE_MODEL_UNAVAILABLE)
            }
        },
        append = { ticket, draft ->
            val ref = checkNotNull(lease?.append).invoke(kind, ticket.id, draft, ::writable)
            currentCoroutineContext().ensureActive()
            if (!writable()) throw WriteDenied(VaultWriteError.WRITE_UNCONFIRMED)
            written(ref)
            posted = true
            ref.id
        },
    )
    val result = if (posted) ActivityResult.SUCCEEDED else ActivityResult.FAILED
    if (!posted && status.startsWith("{\"status\":\"written\"")) return status
    try {
        home.recordAudit(capability.name, capability, result = result.name, executionSource = "VAULT_ACTOR")
        if (home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) {
            home.recordInstantActivity(
                ActivityCategory.WORK,
                capability.label,
                executionSource = "VAULT_ACTOR",
                result = result
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // A receipt is authoritative even when recording the secondary activity fails.
    }
    return status
}
