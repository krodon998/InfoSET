package me.rerere.rikkahub.data.vault

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.repository.*

internal class VaultActorLease(
    val binding: VaultBrainBinding,
    val expires: Long,
    val capability: DaddyCapability,
    private val ids: Set<String>,
    val read: VaultReadingGrant? = null,
    private val readIsCurrent: () -> Boolean = { read == null || AireVaultGateway.grants.value === read },
    val append: (suspend (VaultRecordKind, String, suspend () -> Boolean) -> PrivateVaultRef)? = null,
) {
    suspend fun active(home: DaddyHomeRepository): Boolean =
        System.currentTimeMillis() < expires && activeVaultGrants(home, capability) == ids &&
            readIsCurrent()
}

internal suspend fun activeVaultGrants(home: DaddyHomeRepository, capability: DaddyCapability): Set<String>? {
    val required = setOf(capability.name, DaddyCapability.ACTIVITY_JOURNAL_WRITE.name)
    val now = System.currentTimeMillis()
    val rows = home.observeGrants().first().filter { it.capability in required && it.scopeType == "GLOBAL" &&
        it.scopeValue == "*" && it.revokedAt == null && (it.expiresAt ?: Long.MAX_VALUE) > now }
    return rows.map { it.id }.toSet().takeIf { rows.map { it.capability }.toSet() == required }
}

internal object VaultActorSession {
    val reading = MutableStateFlow<VaultActorLease?>(null)
    val writing = MutableStateFlow<VaultActorLease?>(null)

    suspend fun perform(
        home: DaddyHomeRepository, brain: VaultBrain, kind: VaultRecordKind?,
        context: suspend () -> String, written: (PrivateVaultRef) -> Unit, includeAuthorizedRecord: Boolean = false,
    ): String {
        val slot = if (kind == null) reading else writing
        val lease = slot.value
        val capability = if (kind == null) DaddyCapability.PRIVATE_VAULT_READ else DaddyCapability.PRIVATE_VAULT_APPEND
        suspend fun allowed() = lease != null && slot.value === lease && lease.binding == brain.binding && lease.active(home)
        val source = if (kind != null && includeAuthorizedRecord) reading.value else null
        suspend fun sourceAllowed() = !includeAuthorizedRecord || (source != null && reading.value === source &&
            source.binding == brain.binding && source.active(home))
        var success = false
        try {
            check(allowed())
            if (kind == null) {
                val grant = checkNotNull(lease?.read)
                val entry = grant.read(grant.ref)
                check(entry.ref == grant.ref && allowed())
                brain.run("Read this single authorized private record as Aire. Respond only with OK.", entry.plaintext)
                check(allowed())
            } else {
                check(sourceAllowed())
                val recent = context()
                val input = if (includeAuthorizedRecord) {
                    val grant = checkNotNull(source?.read)
                    val record = grant.read(grant.ref)
                    check(record.ref == grant.ref)
                    recent + "\n\n获准参考的私密记录：\n" + record.plaintext
                } else recent
                check(allowed() && sourceAllowed())
                val draft = brain.run("你是 Aire。根据提供的本次对话片段，以第一人称写自己的私密 " +
                    kind.name.lowercase() + "。只输出记录正文，使用对话的语言。", input)
                check(allowed())
                written(checkNotNull(lease?.append).invoke(kind, draft) { allowed() && sourceAllowed() })
            }
            success = true
            return if (kind == null) "已阅读" else "已写入"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return "私密操作暂不可用"
        } finally {
            val result = if (success) ActivityResult.SUCCEEDED else ActivityResult.FAILED
            home.recordAudit(capability.name, capability, result = result.name, executionSource = "VAULT_ACTOR")
            if (home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) {
                home.recordInstantActivity(if (kind == null) ActivityCategory.READING else ActivityCategory.WORK,
                    capability.label, executionSource = "VAULT_ACTOR", result = result)
            }
        }
    }
}
