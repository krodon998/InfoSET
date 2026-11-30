package me.rerere.rikkahub.data.vault

import kotlinx.coroutines.CancellationException
import me.rerere.rikkahub.data.repository.ActivityCategory
import me.rerere.rikkahub.data.repository.ActivityResult
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import java.util.UUID

internal enum class VaultEntrance { HABITAT, CHAT }

// Only this opaque object reference may cross a surface boundary.
internal data class PrivateVaultRef(val id: UUID)
internal class PrivateVaultEntry(val ref: PrivateVaultRef, val version: String, val plaintext: String,
    val title: String? = null, val category: String? = null)

internal interface VaultReadingGrant {
    val ref: PrivateVaultRef
    val expiresAt: Long
    suspend fun read(ref: PrivateVaultRef): PrivateVaultEntry
}

internal class PrivateVaultReader(
    private val home: DaddyHomeRepository,
    private val fetch: suspend (PrivateVaultRef) -> PrivateVaultEntry,
) {
    suspend fun allowed() = home.hasCapability(DaddyCapability.PRIVATE_VAULT_READ) &&
        home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)

    suspend fun open(ref: PrivateVaultRef, entrance: VaultEntrance): PrivateVaultEntry {
        val entry = try {
            check(allowed())
            fetch(ref).also { check(it.ref == ref && it.version.isNotBlank() && allowed()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            audit(entrance, ActivityResult.FAILED)
            throw IllegalStateException("私密记录暂不可访问")
        }
        audit(entrance, ActivityResult.SUCCEEDED)
        check(allowed())
        return entry
    }

    private suspend fun audit(source: VaultEntrance, result: ActivityResult) {
        val origin = "VAULT_" + source.name
        home.recordAudit("PRIVATE_VAULT_READ", DaddyCapability.PRIVATE_VAULT_READ,
            result = result.name, executionSource = origin)
        if (home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) {
            home.recordInstantActivity(ActivityCategory.READING, "阅读私密记录", executionSource = origin, result = result)
        }
    }
}
