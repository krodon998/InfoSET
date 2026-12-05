package me.rerere.rikkahub.data.sync.importer

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.saveUploadFromBytes
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.repository.ConversationRepository
import java.io.File

class ChatGptExportMigrator(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val conversationRepository: ConversationRepository,
    private val filesManager: FilesManager,
) {
    suspend fun stage(uri: Uri): StagedChatGptExport = withContext(Dispatchers.IO) {
        val target = File.createTempFile("chatgpt-export-", ".zip", context.cacheDir)
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)) {
                "无法读取 ChatGPT 数据导出文件"
            }.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            StagedChatGptExport(target, ChatGptExportImporter.scan(target))
        } catch (error: Throwable) {
            target.delete()
            throw error
        }
    }

    fun discard(staged: StagedChatGptExport) {
        staged.file.delete()
    }

    suspend fun import(staged: StagedChatGptExport, owner: kotlin.uuid.Uuid? = null): ChatGptImportResult = withContext(Dispatchers.IO) {
        val createdFileIds = mutableListOf<Long>()
        val resolvedThisRun = linkedSetOf<String>()
        val reusedThisRun = linkedSetOf<String>()
        try {
            val settings = settingsStore.awaitLoaded()
            val assistantId = owner ?: settings.assistantId
            val localConversationIds = staged.scan.sourceConversationIds.map(ChatGptExportImporter::localConversationId)
            val attachmentUrls = conversationRepository.archiveAttachmentUrls(localConversationIds, assistantId).toMutableMap()
            val batch = ChatGptExportImporter.parse(
                file = staged.file,
                assistantId = assistantId,
                attachmentResolver = ArchiveAttachmentResolver { descriptor, readBytes ->
                    attachmentUrls[descriptor.sourceKey]?.also {
                        reusedThisRun += descriptor.sourceKey
                    } ?: run {
                        val entity = filesManager.saveUploadFromBytes(
                            bytes = readBytes(),
                            displayName = descriptor.fileName,
                            mimeType = descriptor.mimeType,
                        )
                        createdFileIds += entity.id
                        resolvedThisRun += descriptor.sourceKey
                        filesManager.getFile(entity).toUri().toString().also {
                            attachmentUrls[descriptor.sourceKey] = it
                        }
                    }
                },
            )
            val bound = batch.conversations.map { it.bindConfig(settings) }
            val merged = conversationRepository.mergeArchiveImport(bound)
            ChatGptImportResult(
                discovered = batch.scan,
                newConversations = merged.newConversations,
                newMessages = merged.newMessages,
                newAttachments = resolvedThisRun.size,
                existingMessages = merged.existingMessages,
                existingAttachments = reusedThisRun.size,
                missingAttachments = batch.missingAttachments,
            )
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                createdFileIds.asReversed().forEach { filesManager.delete(it) }
            }
            throw error
        } finally {
            staged.file.delete()
        }
    }
}

data class StagedChatGptExport(
    internal val file: File,
    val scan: ArchiveImportScan,
)

data class ChatGptImportResult(
    val discovered: ArchiveImportScan,
    val newConversations: Int,
    val newMessages: Int,
    val newAttachments: Int,
    val existingMessages: Int,
    val existingAttachments: Int,
    val missingAttachments: Int,
)
