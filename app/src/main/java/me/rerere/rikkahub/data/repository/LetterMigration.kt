package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*

internal fun letterRef(id: String) =
    ObjectRef(InfoSetObjectTypes.MAILBOX_APP, InfoSetObjectTypes.MAILBOX_LETTER, id)

internal fun SourceObjectEntity.letterKey() = GitLetterKey(sourceBindingId, sourceRepo, currentPath, blobSha)

// Aliases come exclusively from confirmed moves in the registry. A reused former
// path is ambiguous even when two files happen to have identical bodies.
internal suspend fun AppDatabase.letterSourcesFor(key: GitLetterKey): List<SourceObjectEntity> {
    val dao = sourceMigrationDao()
    return (dao.letterSources(key.binding, key.path) +
        dao.movedLetterSources(key.binding, key.blob).filter {
            it.sourceRepo == key.repo && key.path in previousSourcePaths(it.previousPathsJson)
        }).distinctBy { it.objectId }
}

private fun SourceObjectEntity.matches(key: GitLetterKey) =
    key.copy(path = currentPath) == letterKey() &&
        (key.path == currentPath || key.path in previousSourcePaths(previousPathsJson)) &&
        state in setOf(SourceObjectStates.IMPORTED, SourceObjectStates.MOVED) && conflictState == null

internal suspend fun AppDatabase.manualLetterFor(letter: MailboxLetterEntity): String? {
    if (letter.source != "historical_letter") return null
    val key = GitLetterKey.parse(letter.sourceRef) ?: return null
    val sources = letterSourcesFor(key)
    check(sources.size <= 1) { "同路径来源不唯一" }
    val source = sources.singleOrNull() ?: return null
    val id = "source-mailbox:" + source.objectId
    if (source.targetRef != letterRef(id).stableKey) return null
    check(source.matches(key) && sourceSha256(letter.body.toByteArray()) == source.contentSha256 &&
        mailboxLetterDao().matchesManualLetter(id, source.objectId, source.contentSha256, source.documentVersion)) {
        "同路径的信件版本有变化，请先核对来源"
    }
    return id
}

internal suspend fun AppDatabase.historicalFor(source: SourceObjectEntity, bytes: ByteArray): String? {
    val key = source.letterKey()
    if (!key.valid()) return null
    val paths = previousSourcePaths(source.previousPathsJson).toSet() + key.path
    val candidates = mailboxLetterDao().historicalLocations("github/" + key.binding)
        .filter { GitLetterKey.parse(it.sourceRef)?.let { k -> k.path in paths && k.repo == key.repo } == true }
    if (candidates.isEmpty()) return null
    val match = checkNotNull(candidates.singleOrNull()) { "同一路径对应多封信，请核对来源" }
    val historic = requireNotNull(GitLetterKey.parse(match.sourceRef))
    check(source.matches(historic) && letterSourcesFor(historic).singleOrNull()?.objectId == source.objectId &&
        sourceSha256(bytes) == source.contentSha256 &&
        mailboxLetterDao().matchesRawLetter(match.id, bytes)) { "同路径的信件有不同版本，请核对后再迁入" }
    return match.id
}
