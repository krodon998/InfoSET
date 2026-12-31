package me.rerere.rikkahub.data.sync.importer

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.saveUploadFromBytes
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.repository.ConversationRepository

class RikkaHubBackupMigrator(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val conversationRepository: ConversationRepository,
    private val filesManager: FilesManager,
) {
    suspend fun stage(uri: Uri): StagedRikkaHubExport = withContext(Dispatchers.IO) {
        val archive = File.createTempFile("rikkahub-backup-", ".zip", context.cacheDir)
        val database = File.createTempFile("rikkahub-chat-", ".db", context.cacheDir)
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)) {
                "无法读取 RikkaHub 备份 ZIP"
            }.use { input ->
                archive.outputStream().use { output -> input.copyTo(output) }
            }
            RikkaHubBackupImporter.extractDatabase(archive, database)
            StagedRikkaHubExport(
                archiveFile = archive,
                databaseFile = database,
                scan = RikkaHubBackupImporter.scan(context, database),
            )
        } catch (error: Throwable) {
            archive.delete()
            database.delete()
            throw error
        }
    }

    fun discard(staged: StagedRikkaHubExport) {
        staged.archiveFile.delete()
        staged.databaseFile.delete()
    }

    suspend fun import(
        staged: StagedRikkaHubExport,
        selectedConversationIds: Set<String>,
    ): RikkaHubImportResult = withContext(Dispatchers.IO) {
        require(selectedConversationIds.isNotEmpty()) { "请至少选择一个 RikkaHub 窗口" }
        val createdFileIds = mutableListOf<Long>()
        val resolvedThisRun = linkedSetOf<String>()
        val reusedThisRun = linkedSetOf<String>()
        try {
            val settings = settingsStore.awaitLoaded()
            val assistantId = settings.assistantId
            val selectedWindows = staged.scan.windows.filter { it.sourceConversationId in selectedConversationIds }
            val localConversationIds = selectedWindows.map {
                archiveConversationId(assistantId, "rikkahub", it.archiveWindowId)
            }
            val attachmentUrls =
                conversationRepository.archiveAttachmentUrls(localConversationIds, assistantId).toMutableMap()
            val batch = RikkaHubBackupImporter.parse(
                context = context,
                archiveFile = staged.archiveFile,
                databaseFile = staged.databaseFile,
                assistantId = assistantId,
                selectedConversationIds = selectedConversationIds,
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
            val merged = conversationRepository.mergeArchiveImport(
                batch.conversations.map { it.bindConfig(settings) },
            )
            RikkaHubImportResult(
                discovered = batch.scan,
                newConversations = merged.newConversations,
                newMessages = merged.newMessages,
                existingMessages = merged.existingMessages,
                newAttachments = resolvedThisRun.size,
                existingAttachments = reusedThisRun.size,
                missingAttachments = batch.missingAttachments,
            )
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                createdFileIds.asReversed().forEach { filesManager.delete(it) }
            }
            throw error
        } finally {
            discard(staged)
        }
    }
}

data class StagedRikkaHubExport(
    internal val archiveFile: File,
    internal val databaseFile: File,
    val scan: RikkaHubImportScan,
)

data class RikkaHubImportResult(
    val discovered: RikkaHubImportScan,
    val newConversations: Int,
    val newMessages: Int,
    val existingMessages: Int,
    val newAttachments: Int,
    val existingAttachments: Int,
    val missingAttachments: Int,
)
