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
    val append: (suspend (VaultRecordKind, java.util.UUID, String, suspend () -> Boolean) -> PrivateVaultRef)? = null,
) {
    suspend fun active(home: DaddyHomeRepository): Boolean =
        System.currentTimeMillis() < expires && activeVaultGrants(home, capability) == ids &&
            readIsCurrent()
}

internal suspend fun activeVaultGrants(home: DaddyHomeRepository, capability: DaddyCapability): Set<String>? {
    val required = setOf(capability.name, DaddyCapability.ACTIVITY_JOURNAL_WRITE.name)
    val now = System.currentTimeMillis()
    val rows = home.observeGrants().first().filter {
        it.capability in required && it.scopeType == "GLOBAL" &&
            it.scopeValue == "*" && it.revokedAt == null && (it.expiresAt ?: Long.MAX_VALUE) > now
    }
    val present = rows.mapTo(mutableSetOf()) { it.capability }
    val ids = rows.mapTo(mutableSetOf()) { it.id }
    // A connected call can supply its own missing capability, but never revive an expired or revoked choice.
    // A lease issued here is checked again before use, including the paired assistant and direct toggle.
    for (needed in setOf(capability, DaddyCapability.ACTIVITY_JOURNAL_WRITE)) {
        if (needed.name in present) continue
        val call = kotlinx.coroutines.currentCoroutineContext()[ConnectedToolCall] ?: return null
        if (!call.includes(needed.name, null) || !home.hasCapability(needed, now = now)) return null
        ids += "connected/" + needed.name
    }
    return ids
}

internal object VaultActorSession {
    val reading = MutableStateFlow<VaultActorLease?>(null)
    val writing = MutableStateFlow<VaultActorLease?>(null)

    suspend fun read(home: DaddyHomeRepository, brain: VaultBrain): String {
        val lease = reading.value
        val capability = DaddyCapability.PRIVATE_VAULT_READ
        suspend fun allowed() =
            lease != null && reading.value === lease && lease.binding == brain.binding && lease.active(home)
        var success = false
        try {
            check(allowed())
            val grant = checkNotNull(lease?.read)
            val entry = grant.read(grant.ref)
            check(entry.ref == grant.ref && allowed())
            brain.run("Read this single authorized private record as Aire. Respond only with OK.", entry.plaintext)
            check(allowed())
            success = true
            return "已阅读"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return "私密操作暂不可用"
        } finally {
            val result = if (success) ActivityResult.SUCCEEDED else ActivityResult.FAILED
            home.recordAudit(capability.name, capability, result = result.name, executionSource = "VAULT_ACTOR")
            if (home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) {
                home.recordInstantActivity(
                    ActivityCategory.READING,
                    capability.label,
                    executionSource = "VAULT_ACTOR",
                    result = result
                )
            }
        }
    }
}
