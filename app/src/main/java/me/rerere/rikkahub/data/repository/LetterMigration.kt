package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*

internal fun letterRef(id: String) =
    ObjectRef(InfoSetObjectTypes.MAILBOX_APP, InfoSetObjectTypes.MAILBOX_LETTER, id)

internal fun SourceObjectEntity.letterKey() = GitLetterKey(sourceBindingId, sourceRepo, currentPath, blobSha)

internal suspend fun AppDatabase.manualLetterFor(letter: MailboxLetterEntity): String? {
    if (letter.source != "historical_letter") return null
    val key = GitLetterKey.parse(letter.sourceRef) ?: return null
    val sources = sourceMigrationDao().letterSources(key.binding, key.path)
    check(sources.size <= 1) { "同路径来源不唯一" }
    val source = sources.singleOrNull() ?: return null
    val id = "source-mailbox:" + source.objectId
    if (source.targetRef != letterRef(id).stableKey) return null
    check(source.letterKey() == key && source.state == SourceObjectStates.IMPORTED &&
        source.conflictState == null && sourceSha256(letter.body.toByteArray()) == source.contentSha256 &&
        mailboxLetterDao().matchesManualLetter(id, source.objectId, source.contentSha256, source.documentVersion)) {
        "同路径的信件版本有变化，请先核对来源"
    }
    return id
}

internal suspend fun AppDatabase.historicalFor(source: SourceObjectEntity, bytes: ByteArray): String? {
    val key = source.letterKey()
    if (!key.valid()) return null
    val candidates = mailboxLetterDao().historicalLocations("github/" + key.binding)
        .filter { GitLetterKey.parse(it.sourceRef)?.let { k -> k.path == key.path && k.repo == key.repo } == true }
    if (candidates.isEmpty()) return null
    val match = checkNotNull(candidates.singleOrNull()) { "同一路径对应多封信，请核对来源" }
    check(GitLetterKey.parse(match.sourceRef) == key && source.conflictState == null &&
        source.state == SourceObjectStates.IMPORTED && sourceSha256(bytes) == source.contentSha256 &&
        mailboxLetterDao().matchesRawLetter(match.id, bytes)) { "同路径的信件有不同版本，请核对后再迁入" }
    return match.id
}
