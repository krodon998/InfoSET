package me.rerere.rikkahub.data.repository

import java.security.MessageDigest
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.skills.SkillFrontmatter

/**
 * Fingerprint material evidence rather than frequently changing retrieval/activation counters.
 * Length-prefix all fields to avoid ambiguity, and order source edges deterministically.
 * This is version evidence, never a replacement for the stable atom or archive identities.
 */
internal fun segmentEvidenceVersion(atom: MemoryAtom, sources: Set<Pair<String, String>>, scope: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fun field(value: String?) {
        val bytes = value?.toByteArray(Charsets.UTF_8)
        digest.update((bytes?.size ?: -1).toString().toByteArray(Charsets.UTF_8))
        digest.update(':'.code.toByte())
        if (bytes != null) digest.update(bytes)
    }
    fun list(values: List<String>) {
        field(values.size.toString())
        values.forEach(::field)
    }
    field("segment-evidence-v1")
    field(atom.id)
    field(atom.memoryId)
    field(atom.statement)
    field(atom.occurredAt?.toString())
    list(atom.people)
    field(atom.place)
    field(atom.topic)
    field(atom.event)
    field(atom.change)
    field(atom.reflection)
    field(atom.sourceKind)
    field(atom.sourceRef)
    field(atom.sourceExcerpt)
    field(scope)
    list(sources.sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
        .flatMap { listOf(it.first, it.second) })
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal data class SegmentSourceVersion(
    val version: String,
    val scope: String,
    val sources: Set<Pair<String, String>> = emptySet(),
)

internal suspend fun AtomicMemoryRepository.segmentSourceVersion(library: String, id: String): SegmentSourceVersion? {
    val revision = try {
        revision(library, id)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (revision.atom.state == MemoryAtomState.TOMBSTONED) return null
    return SegmentSourceVersion(segmentEvidenceVersion(revision.atom, revision.sources, revision.scope), revision.scope, revision.sources)
}

/** Existing unversioned segments retain their live source/link checks until rewritten. */
internal suspend fun segmentVersionsMatch(
    meta: SkillFrontmatter,
    allowLegacy: Boolean,
    current: suspend (String) -> SegmentSourceVersion?,
): Boolean {
    val ids = meta.getList("sourceAtomIds")
    if (ids.isEmpty() || ids.distinct() != ids) return false
    val expected = meta.getList("sourceEvidenceVersions")
    val legacy = !meta.toMap().containsKey("sourceEvidenceVersions")
    if (legacy && !allowLegacy) return false
    if (!legacy && expected.size != ids.size) return false
    val segmentScope = meta["scope"] ?: "library"
    val liveSources = mutableSetOf<Pair<String, String>>()
    for ((index, id) in ids.withIndex()) {
        val evidence = current(id) ?: return false
        // A scoped atom cannot justify a more widely visible segment.
        if (evidence.scope != "library" && evidence.scope != segmentScope) return false
        if (!legacy && expected[index] != evidence.version) return false
        liveSources.addAll(evidence.sources)
    }
    if (!liveSources.map { (kind, ref) -> "$kind:$ref" }.containsAll(meta.getList("sourceRefs"))) return false
    if (!liveSources.filter { it.first == AtomicMemoryRepository.CHAT_SOURCE }.map { it.second }
            .containsAll(meta.getList("sourceArchiveRefs"))) return false
    return true
}
