package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal const val MAILBOX_DRAFT_SOURCE = "mailbox_draft"
private const val MAILBOX_ENVELOPE_KEY = "mailboxEnvelope"
private const val MAILBOX_USER_ACTOR = "user:self"

@Serializable
enum class MailboxLetterLifecycle {
    DRAFT,
    SENT,
}

/**
 * Source identity is independent from the observed path. Paths/URIs are provenance only and can change
 * when the original file is moved. [externalId] and [contentHash] are the durable import identities.
 */
@Serializable
data class MailboxSourceDescriptor(
    val sourceType: String,
    val sourceRef: String? = null,
    val sourceUri: String? = null,
    val sourcePath: String? = null,
    val externalId: String? = null,
    val contentHash: String? = null,
    val sourceVersion: String? = null,
    val importedAt: Long? = null,
    val metadata: JsonObject? = null,
)

@Serializable
data class MailboxEnvelopeMetadata(
    val version: Int = 1,
    val lifecycle: MailboxLetterLifecycle,
    val authorId: String,
    val recipientId: String,
    val updatedAt: Long,
    val sentAt: Long? = null,
    val localRevision: Int = 0,
    val archivedAt: Long? = null,
    val sourceDescriptor: MailboxSourceDescriptor? = null,
)

/**
 * A canonical mailbox row. Draft and sent letters deliberately share this table and stable [id].
 *
 * Existing rows predate [MailboxEnvelopeMetadata]; they map to SENT without rewriting the row.
 * Draft rows are identified explicitly by source=mailbox_draft + lifecycle=DRAFT metadata. Their raw
 * unlock_at value is a storage placeholder only; domain code never infers lifecycle from that value.
 */
@Serializable
@Entity(
    tableName = "mailbox_letters",
    indices = [
        Index(value = ["unlock_at"]),
        Index(value = ["opened_at"]),
        Index(value = ["source", "source_ref"]),
    ]
)
data class MailboxLetterEntity(
    @PrimaryKey
    val id: String,
    val title: String,
    val summary: String?,
    val salutation: String?,
    val body: String,
    val signature: String?,
    @ColumnInfo("unlock_at")
    val unlockAt: Long,
    @ColumnInfo("written_at")
    val writtenAt: Long,
    @ColumnInfo("opened_at")
    val openedAt: Long?,
    /** ai / delayed_box / monthly_life_letters / user_sent / assistant_sent / mailbox_draft. */
    val source: String,
    @ColumnInfo("source_ref")
    val sourceRef: String?,
)

fun MailboxLetterEntity.mailboxEnvelope(): MailboxEnvelopeMetadata? {
    val root = runCatching { Json.parseToJsonElement(sourceRef.orEmpty()).jsonObject }.getOrNull() ?: return null
    val element = root[MAILBOX_ENVELOPE_KEY] ?: return null
    return runCatching { Json.decodeFromJsonElement(MailboxEnvelopeMetadata.serializer(), element) }.getOrNull()
}

fun MailboxLetterEntity.mailboxLifecycle(): MailboxLetterLifecycle =
    mailboxEnvelope()?.lifecycle ?: MailboxLetterLifecycle.SENT

fun MailboxLetterEntity.mailboxAuthorId(): String? {
    mailboxEnvelope()?.authorId?.let { return it }
    return when (source) {
        "user_sent" -> MAILBOX_USER_ACTOR
        "assistant_sent" -> runCatching {
            Json.parseToJsonElement(sourceRef.orEmpty()).jsonObject["senderId"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        else -> null
    }
}

fun MailboxLetterEntity.mailboxRecipientId(): String? {
    mailboxEnvelope()?.recipientId?.let { return it }
    return when (source) {
        "user_sent" -> runCatching {
            val obj = Json.parseToJsonElement(sourceRef.orEmpty()).jsonObject
            obj["recipientId"]?.jsonPrimitive?.contentOrNull ?: sourceRef
        }.getOrDefault(sourceRef)
        "assistant_sent", "ai", "delayed_box", "monthly_life_letters", "historical_letter", "import" ->
            MAILBOX_USER_ACTOR
        else -> null
    }
}

fun MailboxLetterEntity.mailboxUpdatedAt(): Long = mailboxEnvelope()?.updatedAt ?: writtenAt

fun MailboxLetterEntity.mailboxSentAt(): Long? =
    mailboxEnvelope()?.sentAt ?: when (source) {
        "user_sent", "assistant_sent", "ai" -> writtenAt
        else -> null
    }

fun MailboxLetterEntity.mailboxDomainUnlockAt(): Long? =
    unlockAt.takeIf { mailboxLifecycle() == MailboxLetterLifecycle.SENT }

fun mailboxSourceRef(metadata: MailboxEnvelopeMetadata): String = buildJsonObject {
    put(MAILBOX_ENVELOPE_KEY, Json.encodeToJsonElement(MailboxEnvelopeMetadata.serializer(), metadata))
    put("authorId", metadata.authorId)
    put("recipientId", metadata.recipientId)
    if (metadata.authorId != MAILBOX_USER_ACTOR) put("senderId", metadata.authorId)
    metadata.sourceDescriptor?.sourcePath?.let { put("location", it) }
    metadata.sourceDescriptor?.contentHash?.let { put("contentHash", it) }
    metadata.sourceDescriptor?.externalId?.let { put("externalId", it) }
}.toString()

fun MailboxLetterEntity.withMailboxEnvelope(
    metadata: MailboxEnvelopeMetadata,
    nextSource: String = source,
): MailboxLetterEntity = copy(source = nextSource, sourceRef = mailboxSourceRef(metadata))
