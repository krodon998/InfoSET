package me.rerere.rikkahub.data.vault

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository

internal object VaultToolAccess {
    private val consent = Mutex()

    fun disconnect(binding: VaultBrainBinding) {
        VaultActorSession.reading.value?.takeIf {
            it.binding == binding
        }?.let {
            VaultActorSession.reading.compareAndSet(
                it,
                null
            )
        }
        VaultActorSession.writing.value?.takeIf {
            it.binding == binding
        }?.let {
            VaultActorSession.writing.compareAndSet(
                it,
                null
            )
        }
        VaultOrganizer.current.value?.takeIf {
            it.lease.binding == binding
        }?.let {
            VaultOrganizer.current.compareAndSet(
                it,
                null
            )
        }
    }

    suspend fun obtain(context: Context, home: DaddyHomeRepository, binding: VaultBrainBinding, capability: DaddyCapability): Boolean =
        consent.withLock {
            val ids = activeVaultGrants(home, capability) ?: return@withLock false
            val lease = when (capability) {
                DaddyCapability.PRIVATE_VAULT_READ -> VaultActorSession.reading.value
                DaddyCapability.PRIVATE_VAULT_APPEND -> VaultActorSession.writing.value
                DaddyCapability.PRIVATE_VAULT_ORGANIZE -> VaultOrganizer.current.value?.lease
                else -> return@withLock false
            }
            if (lease != null && lease.binding == binding && lease.active(home)) return@withLock true
            val foreground = withContext(Dispatchers.Main.immediate) {
                ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
            if (!foreground && !(capability == DaddyCapability.PRIVATE_VAULT_APPEND &&
                me.rerere.rikkahub.data.ai.tools.HomeToolAccess.enabled(context, binding.actor.toString()))) return@withLock false
            try {
                // Bind only the scope the owner approves; a human reader's grant is independent.
                when (capability) {
                    DaddyCapability.PRIVATE_VAULT_READ -> {
                        val grant = DeviceJournal.reader(context.applicationContext, binding, checkNotNull(VaultObjectLink(context).resolve()))
                        if (activeVaultGrants(home, capability) != ids) return@withLock false
                        VaultActorSession.reading.value =
                            VaultActorLease(binding, grant.expiresAt, capability, ids, read = grant, readIsCurrent = { true })
                    }
                    DaddyCapability.PRIVATE_VAULT_APPEND -> {
                        val app = context.applicationContext
                        if (activeVaultGrants(home, capability) != ids) return@withLock false
                        VaultActorSession.writing.value =
                            VaultActorLease(binding, System.currentTimeMillis() + 180_000L, capability, ids, append = { kind, request, body, allowed ->
                                DeviceJournal.append(app, binding, kind, request, body, allowed)
                            })
                    }
                    DaddyCapability.PRIVATE_VAULT_ORGANIZE -> {
                        val grant = DeviceJournal.metadata(context.applicationContext, binding, checkNotNull(VaultObjectLink(context).resolve()))
                        if (activeVaultGrants(home, capability) != ids) return@withLock false
                        VaultOrganizer.current.value =
                            VaultOrganization(VaultActorLease(binding, grant.expiresAt, capability, ids), grant)
                    }
                    else -> return@withLock false
                }
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
}
