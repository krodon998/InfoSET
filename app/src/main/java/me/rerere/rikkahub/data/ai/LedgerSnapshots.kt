package me.rerere.rikkahub.data.ai

import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

/** Only opaque selection keys and a page offset are saved. Never sync in-flight work. */
internal class LedgerSnapshots(dir: File) : LedgerResume {
    private val cache = EncryptedSnapshotStore(dir, LedgerCursor.serializer())
    private val dispatch = EncryptedSnapshotStore(File(dir, "dispatch"), LedgerDispatchReceipt.serializer())
    private fun id(key: String) = UUID.nameUUIDFromBytes(key.toByteArray())
    override fun load(key: String) = try {
        cache.read(id(key))
    } catch (_: FileNotFoundException) {
        null
    }
    override fun save(key: String, cursor: LedgerCursor) = cache.write(id(key), cursor)
    override fun clear(key: String) = cache.discard(id(key))
    override fun loadDispatch(key: String) = try { dispatch.read(id(key)) } catch (_: FileNotFoundException) { null }
    override fun saveDispatch(key: String, receipt: LedgerDispatchReceipt) = dispatch.write(id(key), receipt)
    override fun clearDispatch(key: String) = dispatch.discard(id(key))
}
