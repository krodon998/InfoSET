package me.rerere.rikkahub.data.vault

import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import kotlin.uuid.Uuid
import java.util.UUID

@Serializable
internal data class PrivateSourceRefs(val refs: Set<String> = emptySet())

internal class VaultSourceRelations(root: File) {
    private val store = EncryptedSnapshotStore(root, PrivateSourceRefs.serializer())

    suspend fun change(actor: Uuid, record: PrivateVaultRef, add: String?, remove: String?, allowed: suspend () -> Boolean): Set<String> =
        lock.withLock {
            check(allowed())
            val key = UUID.nameUUIDFromBytes(("$actor/" + record.id).toByteArray(Charsets.UTF_8))
            val existing = try { store.read(key).refs } catch (_: java.io.FileNotFoundException) { emptySet() }
            val next = (existing + listOfNotNull(add)) - listOfNotNull(remove).toSet()
            check(allowed())
            if (next != existing) store.write(key, PrivateSourceRefs(next))
            next
        }

    private companion object { val lock = Mutex() }
}
