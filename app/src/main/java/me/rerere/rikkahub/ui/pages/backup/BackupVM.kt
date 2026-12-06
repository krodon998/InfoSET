package me.rerere.rikkahub.ui.pages.backup

import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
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

    init {
        loadBackupFileItems()
        loadS3BackupFileItems()
    }

    fun updateSettings(fn: (Settings) -> Settings) {
        viewModelScope.launch {
            settingsStore.update(fn)
        }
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
                            config = settings.value.webDavConfig
                        ).sortedByDescending { it.lastModified }
                    )
                )
            }.onFailure {
                webDavBackupItems.emit(UiState.Error(it))
            }
        }
    }

    suspend fun testWebDav() {
        webDavSync.testConnection(settings.value.webDavConfig)
    }

    suspend fun backup() {
        webDavSync.backup(settings.value.webDavConfig)
        recordBackupTime()
    }

    suspend fun restore(item: WebDavBackupItem) {
        webDavSync.restore(config = settings.value.webDavConfig, item = item)
    }

    suspend fun deleteWebDavBackupFile(item: WebDavBackupItem) {
        webDavSync.deleteBackupFile(settings.value.webDavConfig, item)
    }

    suspend fun exportToFile(): File {
        val file = webDavSync.prepareBackupFile(
            BackupSelection(
                categories = localBackupCategories.value,
                appIds = localBackupApps.value.map(InfoSetBackupApp::appId),
            )
        )
        recordBackupTime()
        return file
    }

    suspend fun restoreFromLocalFile(file: File) {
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

    suspend fun restoreFromDeepSeek(uri: Uri): DeepSeekImportResult = deepSeekMigrator.import(uri)

    suspend fun scanDeepSeekExport(uri: Uri): StagedDeepSeekExport {
        stagedDeepSeekExport?.let(deepSeekMigrator::discard)
        return deepSeekMigrator.stage(uri).also { stagedDeepSeekExport = it }
    }

    suspend fun importScannedDeepSeekExport(selectedSessionIds: Set<String>): DeepSeekImportResult {
        val staged = checkNotNull(stagedDeepSeekExport) { "请先选择 DeepSeek 数据导出 ZIP" }
        stagedDeepSeekExport = null
        return deepSeekMigrator.import(staged, selectedSessionIds)
    }

    fun discardScannedDeepSeekExport() {
        stagedDeepSeekExport?.let(deepSeekMigrator::discard)
        stagedDeepSeekExport = null
    }

    suspend fun scanRikkaHubExport(uri: Uri): StagedRikkaHubExport {
        stagedRikkaHubExport?.let(rikkaHubBackupMigrator::discard)
        return rikkaHubBackupMigrator.stage(uri).also { stagedRikkaHubExport = it }
    }

    suspend fun importScannedRikkaHubExport(selectedConversationIds: Set<String>): RikkaHubImportResult {
        val staged = checkNotNull(stagedRikkaHubExport) { "请先选择 RikkaHub 备份 ZIP" }
        stagedRikkaHubExport = null
        return rikkaHubBackupMigrator.import(staged, selectedConversationIds)
    }

    fun discardScannedRikkaHubExport() {
        stagedRikkaHubExport?.let(rikkaHubBackupMigrator::discard)
        stagedRikkaHubExport = null
    }

    suspend fun scanChatGptExport(uri: Uri): StagedChatGptExport {
        stagedChatGptExport?.let(chatGptExportMigrator::discard)
        return chatGptExportMigrator.stage(uri).also { stagedChatGptExport = it }
    }

    suspend fun importScannedChatGptExport(selectedConversationIds: Set<String>): ChatGptImportResult {
        val staged = checkNotNull(stagedChatGptExport) { "请先选择 ChatGPT 数据导出 ZIP" }
        stagedChatGptExport = null
        return chatGptExportMigrator.import(staged, selectedConversationIds)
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
                s3BackupItems.emit(UiState.Error(it))
            }
        }
    }

    suspend fun testS3() {
        s3Sync.testS3(settings.value.s3Config)
    }

    suspend fun backupToS3() {
        s3Sync.backupToS3(settings.value.s3Config)
        recordBackupTime()
    }

    suspend fun restoreFromS3(item: S3BackupItem) {
        s3Sync.restoreFromS3(config = settings.value.s3Config, item = item)
    }

    suspend fun deleteS3BackupFile(item: S3BackupItem) {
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
