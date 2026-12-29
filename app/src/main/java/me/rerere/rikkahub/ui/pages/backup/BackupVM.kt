package me.rerere.rikkahub.ui.pages.backup

import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.WebDavConfig
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.saveUploadFromBytes
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.sync.S3BackupItem
import me.rerere.rikkahub.data.sync.S3Sync
import me.rerere.rikkahub.data.sync.BackupCategory
import me.rerere.rikkahub.data.sync.BackupSelection
import me.rerere.rikkahub.data.sync.InfoSetBackupApp
import me.rerere.rikkahub.data.sync.importer.ChatboxImporter
import me.rerere.rikkahub.data.sync.importer.CherryStudioProviderImporter
import me.rerere.rikkahub.data.sync.importer.DeepSeekImportResult
import me.rerere.rikkahub.data.sync.importer.DeepSeekMigrator
import me.rerere.rikkahub.data.sync.importer.StagedDeepSeekExport
import me.rerere.rikkahub.data.sync.importer.RikkaHubBackupMigrator
import me.rerere.rikkahub.data.sync.importer.RikkaHubImportResult
import me.rerere.rikkahub.data.sync.importer.StagedRikkaHubExport
import me.rerere.rikkahub.data.sync.importer.ChatGptExportMigrator
import me.rerere.rikkahub.data.sync.importer.ChatGptImportResult
import me.rerere.rikkahub.data.sync.importer.StagedChatGptExport
import me.rerere.rikkahub.data.sync.webdav.WebDavBackupItem
import me.rerere.rikkahub.data.sync.webdav.WebDavSync
import me.rerere.rikkahub.utils.UiState
import me.rerere.rikkahub.service.AppDiagnosticCenter
import java.io.File

private const val TAG = "BackupVM"

class BackupVM(
    private val settingsStore: SettingsStore,
    private val webDavSync: WebDavSync,
    private val s3Sync: S3Sync,
    private val conversationRepository: ConversationRepository,
    private val filesManager: FilesManager,
    private val deepSeekMigrator: DeepSeekMigrator,
    private val chatGptExportMigrator: ChatGptExportMigrator,
    private val rikkaHubBackupMigrator: RikkaHubBackupMigrator,
    private val diagnosticCenter: AppDiagnosticCenter,
) : ViewModel() {
    private var stagedChatGptExport: StagedChatGptExport? = null
    private var stagedDeepSeekExport: StagedDeepSeekExport? = null
    private var stagedRikkaHubExport: StagedRikkaHubExport? = null
    val settings = settingsStore.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = Settings.dummy()
    )

    val webDavBackupItems = MutableStateFlow<UiState<List<WebDavBackupItem>>>(UiState.Idle)
    val s3BackupItems = MutableStateFlow<UiState<List<S3BackupItem>>>(UiState.Idle)
    val localBackupCategories = MutableStateFlow(BackupCategory.entries.toList())
    val localBackupApps = MutableStateFlow(InfoSetBackupApp.entries.toList())

    fun updateSettings(fn: (Settings) -> Settings) {
        viewModelScope.launch {
            runCatching { settingsStore.update(fn) }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    diagnosticCenter.report(error, title = "备份设置保存失败")
                }
        }
    }

    private suspend fun <T> diagnose(title: String, block: suspend () -> T): T = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        diagnosticCenter.report(error, title = title)
        throw error
    }

    fun updateLocalBackupCategories(items: List<BackupCategory>) {
        localBackupCategories.value = items
    }

    fun updateLocalBackupApps(items: List<InfoSetBackupApp>) {
        localBackupApps.value = items
    }

    fun loadBackupFileItems() {
        viewModelScope.launch {
            runCatching {
                webDavBackupItems.emit(UiState.Loading)
                webDavBackupItems.emit(
                    value = UiState.Success(
                        data = webDavSync.listBackupFiles(
                            config = settingsStore.awaitLoaded().webDavConfig
                        ).sortedByDescending { it.lastModified }
                    )
                )
            }.onFailure {
                if (it is CancellationException) throw it
                webDavBackupItems.emit(UiState.Error(it))
                diagnosticCenter.report(it, title = "WebDAV 备份列表读取失败")
            }
        }
    }

    suspend fun testWebDav() = diagnose("WebDAV 连接测试失败") {
        webDavSync.testConnection(settings.value.webDavConfig)
    }

    suspend fun backup() = diagnose("WebDAV 备份失败") {
        webDavSync.backup(settings.value.webDavConfig)
        recordBackupTime()
    }

    suspend fun restore(item: WebDavBackupItem) = diagnose("WebDAV 恢复失败") {
        webDavSync.restore(config = settings.value.webDavConfig, item = item)
    }

    suspend fun deleteWebDavBackupFile(item: WebDavBackupItem) = diagnose("WebDAV 备份删除失败") {
        webDavSync.deleteBackupFile(settings.value.webDavConfig, item)
    }

    val ordinaryBackupProgress = MutableStateFlow("")

    suspend fun exportToFile(): File = diagnose("本地备份导出失败") {
        val file = webDavSync.prepareBackupFile(
            BackupSelection(
                categories = localBackupCategories.value,
                appIds = localBackupApps.value.map(InfoSetBackupApp::appId),
            )
        ) { ordinaryBackupProgress.value = it }
        file
    }

    /** Commit the reminder only after the selected external document is verified. */
    suspend fun exportToDocument(resolver: android.content.ContentResolver, destination: Uri) =
        diagnose("本地备份保存校验失败") {
            var file: File? = null
            try {
                val exported = exportToFile()
                file = exported
                me.rerere.rikkahub.data.sync.BackupDocumentWriter.writeVerified(exported, resolver, destination) {
                    phase, bytes, total ->
                    ordinaryBackupProgress.value = "$phase · ${bytes / 1024}/${total / 1024} KiB"
                }
                recordBackupTime()
            } finally {
                file?.delete()
                ordinaryBackupProgress.value = ""
            }
        }

    val migrationPreparationProgress = MutableStateFlow("")

    internal suspend fun exportMigrationPreparation(
        resolver: android.content.ContentResolver, destination: Uri, privatePass: CharArray,
    ): Int {
        try {
            val result = webDavSync.prepareMigration(privatePass) { migrationPreparationProgress.value = it }
            try {
                migrationPreparationProgress.value = "校验保存位置"
                me.rerere.rikkahub.data.sync.BackupDocumentWriter.writeVerified(result.archive, resolver, destination) {
                    phase, bytes, total ->
                    migrationPreparationProgress.value = "$phase · ${bytes / (1024 * 1024)}/${total / (1024 * 1024)} MiB"
                }
                // Never advance the ordinary backup success reminder for a preparation package.
                return result.blockers
            } finally {
                result.archive.delete()
            }
        } finally {
            privatePass.fill('\u0000')
            migrationPreparationProgress.value = ""
        }
    }

    suspend fun restoreFromLocalFile(file: File) = diagnose("本地备份恢复失败") {
        webDavSync.restoreFromLocalFile(
            file,
            BackupSelection(
                categories = localBackupCategories.value,
                appIds = localBackupApps.value.map(InfoSetBackupApp::appId),
            ),
        )
    }

    suspend fun restoreFromChatBox(file: File): ChatboxRestoreResult = withContext(Dispatchers.IO) {
        val currentSettings = settings.value
        var importedConversations = 0
        var skippedExistingConversations = 0
        val result = ChatboxImporter.importStreaming(
            file = file,
            assistantId = currentSettings.assistantId,
            providers = currentSettings.providers,
            shouldImportConversation = { conversationId ->
                val exists = conversationRepository.existsConversationById(conversationId)
                if (exists) skippedExistingConversations++
                !exists
            },
            saveImage = { resource ->
                val entity = filesManager.saveUploadFromBytes(
                    bytes = resource.bytes,
                    displayName = resource.fileName,
                    mimeType = resource.mimeType,
                )
                filesManager.getFile(entity).toUri().toString()
            },
            onConversation = { conversation ->
                conversationRepository.insertConversation(conversation)
                importedConversations++
            }
        )

        val targetAssistantId = currentSettings.assistantId
        settingsStore.update { latestSettings ->
            latestSettings.copy(
                providers = result.providers + latestSettings.providers.filterNot { existing ->
                    result.providers.any { imported -> imported.id == existing.id }
                },
                assistants = latestSettings.assistants.map { assistant ->
                    if (result.hasConversationSystemPrompt && assistant.id == targetAssistantId) {
                        assistant.copy(allowConversationSystemPrompt = true)
                    } else {
                        assistant
                    }
                }
            )
        }

        Log.i(
            TAG,
            "restoreFromChatBox: import ${result.providers.size} providers, " +
                "$importedConversations conversations, skip $skippedExistingConversations existing, " +
                "import ${result.importedImageParts} images, drop ${result.skippedImageParts} images, " +
                "skip ${result.skippedForkMessages} fork messages and ${result.skippedSessions} sessions"
        )
        ChatboxRestoreResult(
            importedProviders = result.providers.size,
            importedConversations = importedConversations,
            skippedExistingConversations = skippedExistingConversations,
            importedImageParts = result.importedImageParts,
            skippedImageParts = result.skippedImageParts,
            skippedEmptyMessages = result.skippedEmptyMessages,
            skippedForkMessages = result.skippedForkMessages,
            skippedSessions = result.skippedSessions,
        )
    }

    suspend fun restoreFromDeepSeek(uri: Uri): DeepSeekImportResult =
        diagnose("DeepSeek 历史导入失败") { deepSeekMigrator.import(uri) }

    suspend fun scanDeepSeekExport(uri: Uri): StagedDeepSeekExport = diagnose("DeepSeek 导出扫描失败") {
        stagedDeepSeekExport?.let(deepSeekMigrator::discard)
        deepSeekMigrator.stage(uri).also { stagedDeepSeekExport = it }
    }

    suspend fun importScannedDeepSeekExport(selectedSessionIds: Set<String>): DeepSeekImportResult =
        diagnose("DeepSeek 历史导入失败") {
            val staged = checkNotNull(stagedDeepSeekExport) { "请先选择 DeepSeek 数据导出 ZIP" }
            stagedDeepSeekExport = null
            deepSeekMigrator.import(staged, selectedSessionIds)
        }

    fun discardScannedDeepSeekExport() {
        stagedDeepSeekExport?.let(deepSeekMigrator::discard)
        stagedDeepSeekExport = null
    }

    suspend fun scanRikkaHubExport(uri: Uri): StagedRikkaHubExport = diagnose("RikkaHub 备份扫描失败") {
        stagedRikkaHubExport?.let(rikkaHubBackupMigrator::discard)
        rikkaHubBackupMigrator.stage(uri).also { stagedRikkaHubExport = it }
    }

    suspend fun importScannedRikkaHubExport(selectedConversationIds: Set<String>): RikkaHubImportResult =
        diagnose("RikkaHub 历史导入失败") {
            val staged = checkNotNull(stagedRikkaHubExport) { "请先选择 RikkaHub 备份 ZIP" }
            stagedRikkaHubExport = null
            rikkaHubBackupMigrator.import(staged, selectedConversationIds)
        }

    fun discardScannedRikkaHubExport() {
        stagedRikkaHubExport?.let(rikkaHubBackupMigrator::discard)
        stagedRikkaHubExport = null
    }

    suspend fun scanChatGptExport(uri: Uri): StagedChatGptExport = diagnose("ChatGPT 导出扫描失败") {
        stagedChatGptExport?.let(chatGptExportMigrator::discard)
        chatGptExportMigrator.stage(uri).also { stagedChatGptExport = it }
    }

    suspend fun importScannedChatGptExport(selectedConversationIds: Set<String>): ChatGptImportResult =
        diagnose("ChatGPT 历史导入失败") {
            val staged = checkNotNull(stagedChatGptExport) { "请先选择 ChatGPT 数据导出 ZIP" }
            stagedChatGptExport = null
            chatGptExportMigrator.import(staged, selectedConversationIds)
        }

    fun discardScannedChatGptExport() {
        stagedChatGptExport?.let(chatGptExportMigrator::discard)
        stagedChatGptExport = null
    }

    override fun onCleared() {
        discardScannedDeepSeekExport()
        discardScannedRikkaHubExport()
        discardScannedChatGptExport()
        super.onCleared()
    }

    fun restoreFromCherryStudio(file: File) {
        val importProviders = CherryStudioProviderImporter.importProviders(file)

        if (importProviders.isEmpty()) {
            throw IllegalArgumentException("No importable providers found in Cherry Studio backup")
        }

        Log.i(TAG, "restoreFromCherryStudio: import ${importProviders.size} providers: $importProviders")

        updateSettings {
            it.copy(
                providers = importProviders + it.providers,
            )
        }
    }

    // S3 Backup methods
    fun loadS3BackupFileItems() {
        viewModelScope.launch {
            runCatching {
                s3BackupItems.emit(UiState.Loading)
                s3BackupItems.emit(
                    value = UiState.Success(
                        data = s3Sync.listBackupFiles(
                            config = settings.value.s3Config
                        )
                    )
                )
            }.onFailure {
                if (it is CancellationException) throw it
                s3BackupItems.emit(UiState.Error(it))
                diagnosticCenter.report(it, title = "S3 备份列表读取失败")
            }
        }
    }

    suspend fun testS3() = diagnose("S3 连接测试失败") {
        s3Sync.testS3(settings.value.s3Config)
    }

    suspend fun backupToS3() = diagnose("S3 备份失败") {
        s3Sync.backupToS3(settings.value.s3Config)
        recordBackupTime()
    }

    suspend fun restoreFromS3(item: S3BackupItem) = diagnose("S3 恢复失败") {
        s3Sync.restoreFromS3(config = settings.value.s3Config, item = item)
    }

    suspend fun deleteS3BackupFile(item: S3BackupItem) = diagnose("S3 备份删除失败") {
        s3Sync.deleteS3BackupFile(settings.value.s3Config, item)
    }

    private suspend fun recordBackupTime() {
        settingsStore.update { settings ->
            settings.copy(
                backupReminderConfig = settings.backupReminderConfig.copy(
                    lastBackupTime = System.currentTimeMillis()
                )
            )
        }
    }
}

data class ChatboxRestoreResult(
    val importedProviders: Int,
    val importedConversations: Int,
    val skippedExistingConversations: Int,
    val importedImageParts: Int,
    val skippedImageParts: Int,
    val skippedEmptyMessages: Int,
    val skippedForkMessages: Int,
    val skippedSessions: Int,
)
