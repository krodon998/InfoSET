package me.rerere.rikkahub.data.sync.importer

import me.rerere.rikkahub.data.model.Conversation
import java.io.File
import kotlin.uuid.Uuid

/** Shared boundary for source exports that project into the canonical Conversation Archive. */
interface ConversationArchiveImporter {
    val sourceId: String

    fun scan(file: File): ArchiveImportScan

    suspend fun parse(
        file: File,
        assistantId: Uuid,
        attachmentResolver: ArchiveAttachmentResolver,
    ): ArchiveImportBatch
}

data class ArchiveImportScan(
    val sourceId: String,
    val conversations: Int,
    val messages: Int,
    val attachments: Int,
    val messagesWithoutExactTimestamp: Int,
    val sourceConversationIds: List<String> = emptyList(),
)

data class ArchiveImportBatch(
    val scan: ArchiveImportScan,
    val conversations: List<Conversation>,
    val missingAttachments: Int,
)

data class ArchiveAttachmentDescriptor(
    val sourceKey: String,
    val archivePath: String?,
    val fileName: String,
    val mimeType: String,
    val isImage: Boolean,
)

fun interface ArchiveAttachmentResolver {
    suspend fun resolve(
        descriptor: ArchiveAttachmentDescriptor,
        readBytes: () -> ByteArray,
    ): String?
}
