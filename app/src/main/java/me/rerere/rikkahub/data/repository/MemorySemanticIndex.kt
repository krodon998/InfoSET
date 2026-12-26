package me.rerere.rikkahub.data.repository

import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

internal data class SemanticRecallHit(val similarity: Double, val evidence: String)
internal fun semanticEvidence(
    atom: MemoryAtom, sources: Set<Pair<String, String>>, scope: String?,
): String = segmentEvidenceVersion(atom, sources, scope ?: "library")

@Serializable
internal data class IndexedSemanticVector(val route: String, val atom: String, val evidence: String, val values: List<Float>)
@Serializable
internal data class SemanticSnapshot(val rows: List<IndexedSemanticVector> = emptyList())

internal fun replaceSemanticRows(old: List<IndexedSemanticVector>, entries: List<IndexedSemanticVector>): List<IndexedSemanticVector> {
    val keys = entries.mapTo(hashSetOf()) { it.route to it.atom }
    return (old.filterNot { it.route to it.atom in keys } + entries).takeLast(512)
}

/** Encrypted, per-library bounded index. No statements, queries, credentials or raw
 * sources are stored. Evidence and authorization still have to match at use time. */
internal class MemorySemanticIndex(context: Context) {
    private val disk = EncryptedSnapshotStore(File(context.noBackupFilesDir, "semantic-recall"),
        SemanticSnapshot.serializer(), compress = true)
    private val lock = Mutex()
    private val loaded = mutableMapOf<String, SemanticSnapshot>()
    private fun id(library: String) = UUID.nameUUIDFromBytes("semantic-v1/$library".toByteArray())
    private fun read(library: String) = loaded.getOrPut(library) {
        runCatching { disk.read(id(library)) }.getOrDefault(SemanticSnapshot())
    }
    suspend fun hasAny(library: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock { read(library).rows.isNotEmpty() }
    }
    suspend fun rows(library: String, route: String): Map<String, IndexedSemanticVector> = withContext(Dispatchers.IO) {
        lock.withLock { read(library).rows.filter { it.route == route }.associateBy { it.atom } }
    }
    suspend fun put(library: String, entries: List<IndexedSemanticVector>) = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) return@withContext
        require(entries.all { it.values.size in 1..4096 && it.values.all(Float::isFinite) })
        lock.withLock {
            val next = SemanticSnapshot(replaceSemanticRows(read(library).rows, entries))
            disk.write(id(library), next)
            loaded[library] = next
        }
    }
}
