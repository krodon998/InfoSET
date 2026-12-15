package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.MailboxSourceDescriptor

internal fun MailboxSourceDescriptor.sourceMetadata(key: String): String? =
    (metadata?.get(key) as? JsonPrimitive)?.contentOrNull

internal fun githubDraftOriginKey(repository: String, branch: String, originalPath: String, originRevision: String): String =
    mailboxContentHash(listOf("github-draft", repository.lowercase(), branch, originalPath, originRevision)
        .joinToString("") { "${it.length}:$it" })

/**
 * Exact current locator or a unique Git tree rename candidate may carry the original external identity.
 * Equal contents alone cannot identify a document: a copy is a separate object.
 * Legacy descriptors are accepted only under the same binding and its default branch.
 */
internal suspend fun resolveGithubDraftExternalId(
    bindings: List<MailboxSourceDescriptor>,
    repository: String,
    bindingId: String,
    branch: String,
    defaultBranch: String,
    path: String,
    canonicalPath: String,
    blob: String,
    revision: String,
    currentTree: suspend () -> Map<String, String>,
    previousTree: suspend (String) -> Map<String, String>,
): String {
    val scoped = bindings.filter {
        it.sourceType == "github" && it.sourceRef == bindingId &&
            it.sourceMetadata("repository")?.equals(repository, ignoreCase = true) != false &&
            (it.sourceMetadata("branch") ?: defaultBranch) == branch && !it.externalId.isNullOrBlank()
    }
    val atPath = scoped.filter { it.sourcePath == path }
    require(atPath.size <= 1) { "Multiple existing source identities at this path; resolve the conflict before importing" }
    atPath.singleOrNull()?.externalId?.let { return it }

    val sameBlob = scoped.filter { it.sourceMetadata("blob") == blob && it.sourcePath != null &&
        !it.sourceVersion.isNullOrBlank() }
    if (sameBlob.isNotEmpty()) {
        val now = currentTree()
        val moved = sameBlob.filter { requireNotNull(it.sourcePath) !in now }
        if (moved.isNotEmpty()) {
            require(moved.size == 1 && now.values.count { it == blob } == 1) {
                "Ambiguous moved source: multiple identical files; inspect their identities before importing"
            }
            val candidate = moved.single()
            val old = previousTree(requireNotNull(candidate.sourceVersion))
            require(old[requireNotNull(candidate.sourcePath)] == blob && old.values.count { it == blob } == 1) {
                "Ambiguous historical source: identical copies cannot be rebound automatically"
            }
            return requireNotNull(candidate.externalId)
        }
    }
    return githubDraftOriginKey(repository, branch, canonicalPath, revision)
}

/** Preserve the first import time and append prior locations/revisions to the existing durable envelope. */
internal fun mergeMailboxSourceProvenance(
    before: MailboxSourceDescriptor?,
    incoming: MailboxSourceDescriptor,
    now: Long,
): MailboxSourceDescriptor {
    val changed = before == null || before.sourceRef != incoming.sourceRef ||
        before.sourcePath != incoming.sourcePath || before.sourceUri != incoming.sourceUri ||
        before.sourceVersion != incoming.sourceVersion || before.contentHash != incoming.contentHash ||
        before.metadata?.get("branch") != incoming.metadata?.get("branch")
    if (!changed && before != null) return before
    val previous = before?.metadata?.get("sourceHistory") as? JsonArray ?: JsonArray(emptyList())
    val history = buildJsonArray {
        previous.forEach { add(it) }
        if (before != null) add(buildJsonObject {
            before.sourceRef?.let { put("sourceRef", it) }
            before.sourcePath?.let { put("path", it) }
            before.sourceUri?.let { put("uri", it) }
            before.sourceVersion?.let { put("revision", it) }
            before.contentHash?.let { put("contentHash", it) }
            before.sourceMetadata("blob")?.let { put("blob", it) }
            before.sourceMetadata("branch")?.let { put("branch", it) }
            put("replacedAt", now)
        })
    }
    return incoming.copy(
        importedAt = before?.importedAt ?: incoming.importedAt ?: now,
        metadata = buildJsonObject {
            before?.metadata?.forEach { (key, value) -> if (key !in setOf("sourceHistory", "lastSyncedAt")) put(key, value) }
            incoming.metadata?.forEach { (key, value) -> if (key !in setOf("sourceHistory", "lastSyncedAt")) put(key, value) }
            put("sourceHistory", history)
            put("lastSyncedAt", now)
        },
    )
}
