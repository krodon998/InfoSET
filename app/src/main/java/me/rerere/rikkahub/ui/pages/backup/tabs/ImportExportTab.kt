package me.rerere.rikkahub.ui.pages.backup.tabs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ui.toast.ToastType
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.FileExport
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.sync.BackupCategory
import me.rerere.rikkahub.data.sync.InfoSetBackupApp
import me.rerere.rikkahub.data.sync.importer.DeepSeekImportResult
import me.rerere.rikkahub.data.sync.importer.DeepSeekImportScan
import me.rerere.rikkahub.data.sync.importer.RikkaHubImportResult
import me.rerere.rikkahub.data.sync.importer.RikkaHubImportScan
import me.rerere.rikkahub.data.sync.importer.ArchiveImportScan
import me.rerere.rikkahub.data.sync.importer.ChatGptImportResult
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.backup.BackupVM
import me.rerere.rikkahub.ui.pages.backup.components.BackupActionIcon
import me.rerere.rikkahub.ui.pages.backup.components.DeepSeekWindowSelectionDialog
import me.rerere.rikkahub.ui.pages.backup.components.RikkaHubWindowSelectionDialog
import me.rerere.rikkahub.ui.pages.backup.components.backupContentItem
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
fun ImportExportTab(
    vm: BackupVM,
    onShowRestartDialog: () -> Unit
) {
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val selectedCategories by vm.localBackupCategories.collectAsStateWithLifecycle()
    val selectedApps by vm.localBackupApps.collectAsStateWithLifecycle()
    var isExporting by remember { mutableStateOf(false) }
    var isRestoring by remember { mutableStateOf(false) }
    var showImportConfirmDialog by remember { mutableStateOf(false) }
    var deepSeekImportResult by remember { mutableStateOf<DeepSeekImportResult?>(null) }
    var deepSeekImportPreview by remember { mutableStateOf<DeepSeekImportScan?>(null) }
    var selectedDeepSeekWindowIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var rikkaHubImportPreview by remember { mutableStateOf<RikkaHubImportScan?>(null) }
    var selectedRikkaHubWindowIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var rikkaHubImportResult by remember { mutableStateOf<RikkaHubImportResult?>(null) }
    var chatGptImportPreview by remember { mutableStateOf<ArchiveImportScan?>(null) }
    var chatGptImportResult by remember { mutableStateOf<ChatGptImportResult?>(null) }
    var showChatGptDetails by remember { mutableStateOf(false) }

    // 导入类型：local、chatbox、cherry、deepseek
    var importType by remember { mutableStateOf("local") }

    // 创建文件保存的launcher
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let { targetUri ->
            scope.launch {
                isExporting = true
                runCatching {
                    // 导出文件
                    val exportFile = vm.exportToFile()

                    // 复制到用户选择的位置
                    context.contentResolver.openOutputStream(targetUri)?.use { outputStream ->
                        FileInputStream(exportFile).use { inputStream ->
                            inputStream.copyTo(outputStream)
                        }
                    }

                    // 清理临时文件
                    exportFile.delete()

                    toaster.show(
                        context.getString(R.string.backup_page_backup_success),
                        type = ToastType.Success
                    )
                }.onFailure { e ->
                    e.printStackTrace()
                    toaster.show(
                        context.getString(R.string.backup_page_restore_failed, e.message ?: ""),
                        type = ToastType.Error
                    )
                }
                isExporting = false
            }
        }
    }

    // 创建文件选择的launcher
    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { sourceUri ->
            scope.launch {
                isRestoring = true
                runCatching {
                    when (importType) {
                        "local" -> {
                            // 本地备份导入：处理zip文件
                            val tempFile =
                                File(context.cacheDir, "temp_restore_${System.currentTimeMillis()}.zip")

                            context.contentResolver.openInputStream(sourceUri)?.use { inputStream ->
                                FileOutputStream(tempFile).use { outputStream ->
                                    inputStream.copyTo(outputStream)
                                }
                            }

                            // 从临时文件恢复
                            vm.restoreFromLocalFile(tempFile)

                            // 清理临时文件
                            tempFile.delete()
                        }

                        "chatbox" -> {
                            // Chatbox Backup v2：处理 ZIP 文件
                            val tempFile =
                                File(context.cacheDir, "temp_chatbox_${System.currentTimeMillis()}.zip")

                            try {
                                context.contentResolver.openInputStream(sourceUri)?.use { inputStream ->
                                    FileOutputStream(tempFile).use { outputStream ->
                                        inputStream.copyTo(outputStream)
                                    }
                                }

                                vm.restoreFromChatBox(tempFile)
                            } finally {
                                tempFile.delete()
                            }
                        }

                        "deepseek" -> {
                            val staged = vm.scanDeepSeekExport(sourceUri)
                            deepSeekImportPreview = staged.scan
                            selectedDeepSeekWindowIds =
                                staged.scan.windows.mapTo(linkedSetOf()) { it.sourceConversationId }
                        }

                        "rikkahub" -> {
                            val staged = vm.scanRikkaHubExport(sourceUri)
                            rikkaHubImportPreview = staged.scan
                            selectedRikkaHubWindowIds =
                                staged.scan.windows.mapTo(linkedSetOf()) { it.sourceConversationId }
                        }

                        "chatgpt" -> {
                            chatGptImportPreview = vm.scanChatGptExport(sourceUri).scan
                        }

                        "cherry" -> {
                            // Cherry Studio导入：处理zip文件
                            val tempFile =
                                File(context.cacheDir, "temp_cherry_${System.currentTimeMillis()}.zip")

                            context.contentResolver.openInputStream(sourceUri)?.use { inputStream ->
                                FileOutputStream(tempFile).use { outputStream ->
                                    inputStream.copyTo(outputStream)
                                }
                            }

                            // 从Cherry Studio备份恢复
                            vm.restoreFromCherryStudio(tempFile)

                            // 清理临时文件
                            tempFile.delete()
                        }
                    }

                    if (importType != "deepseek" && importType != "rikkahub" && importType != "chatgpt") {
                        toaster.show(
                            context.getString(R.string.backup_page_restore_success),
                            type = ToastType.Success
                        )
                        onShowRestartDialog()
                    }
                }.onFailure { e ->
                    e.printStackTrace()
                    toaster.show(
                        context.getString(R.string.backup_page_restore_failed, e.message ?: ""),
                        type = ToastType.Error
                    )
                }
                isRestoring = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CardGroup(
            title = { Text(stringResource(R.string.backup_page_local_backup_export)) },
        ) {
            backupContentItem(
                options = BackupCategory.entries,
                selected = selectedCategories,
                onChange = vm::updateLocalBackupCategories,
            ) { category ->
                when (category) {
                    BackupCategory.SETTINGS -> stringResource(R.string.backup_scope_settings)
                    BackupCategory.APP_DATA -> stringResource(R.string.backup_scope_app_data)
                    BackupCategory.FILES -> stringResource(R.string.backup_page_files)
                }
            }
            backupContentItem(
                title = R.string.backup_app_types,
                options = InfoSetBackupApp.entries,
                selected = selectedApps,
                onChange = vm::updateLocalBackupApps,
            ) { app -> app.displayName }
            item(
                onClick = if (!isExporting) {
                    {
                        val timestamp = LocalDateTime.now()
                            .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                        createDocumentLauncher.launch("infoset_backup_$timestamp.zip")
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_local_backup_export)) },
                supportingContent = {
                    Text(
                        if (isExporting) {
                            stringResource(R.string.backup_page_exporting)
                        } else {
                            stringResource(R.string.backup_page_export_desc)
                        }
                    )
                },
                leadingContent = { BackupActionIcon(HugeIcons.FileExport, loading = isExporting) },
            )

            item(
                onClick = if (!isRestoring) {
                    {
                        showImportConfirmDialog = true
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_local_backup_import)) },
                supportingContent = {
                    Text(
                        if (isRestoring && importType == "local") {
                            stringResource(R.string.backup_page_importing)
                        } else {
                            stringResource(R.string.backup_page_import_desc)
                        }
                    )
                },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "local")
                },
            )
        }

        CardGroup(
            title = { Text(stringResource(R.string.backup_page_import_from_other_app)) },
        ) {
            item(
                onClick = if (!isRestoring) {
                    {
                        importType = "chatgpt"
                        openDocumentLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_chatgpt)) },
                supportingContent = { Text(stringResource(R.string.backup_page_import_chatgpt_desc)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "chatgpt")
                },
            )

            item(
                onClick = if (!isRestoring) {
                    {
                        importType = "deepseek"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_deepseek)) },
                supportingContent = {
                    Text(stringResource(R.string.backup_page_import_deepseek_desc))
                },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "deepseek")
                },
            )

            item(
                onClick = if (!isRestoring) {
                    {
                        importType = "rikkahub"
                        openDocumentLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_rikkahub)) },
                supportingContent = { Text(stringResource(R.string.backup_page_import_rikkahub_desc)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "rikkahub")
                },
            )

            item(
                onClick = if (!isRestoring) {
                    {
                        importType = "chatbox"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_chatbox)) },
                supportingContent = { Text(stringResource(R.string.backup_page_import_chatbox_desc)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "chatbox")
                },
            )

            item(
                onClick = if (!isRestoring) {
                    {
                        importType = "cherry"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                } else null,
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_cherry_studio)) },
                supportingContent = { Text(stringResource(R.string.backup_page_import_cherry_studio_desc)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "cherry")
                },
            )
        }
    }

    rikkaHubImportPreview?.let { preview ->
        RikkaHubWindowSelectionDialog(
            scan = preview,
            selectedIds = selectedRikkaHubWindowIds,
            onSelectedIdsChange = { selectedRikkaHubWindowIds = it },
            onDismiss = {
                vm.discardScannedRikkaHubExport()
                rikkaHubImportPreview = null
                selectedRikkaHubWindowIds = emptySet()
            },
            onConfirm = {
                val selected = selectedRikkaHubWindowIds
                rikkaHubImportPreview = null
                selectedRikkaHubWindowIds = emptySet()
                scope.launch {
                    isRestoring = true
                    runCatching { vm.importScannedRikkaHubExport(selected) }
                        .onSuccess { rikkaHubImportResult = it }
                        .onFailure { error ->
                            toaster.show(
                                context.getString(R.string.backup_page_restore_failed, error.message ?: ""),
                                type = ToastType.Error,
                            )
                        }
                    isRestoring = false
                }
            },
        )
    }

    rikkaHubImportResult?.let { result ->
        AlertDialog(
            onDismissRequest = { rikkaHubImportResult = null },
            title = { Text(stringResource(R.string.backup_page_import_rikkahub_complete)) },
            text = {
                Text(
                    stringResource(
                        R.string.backup_page_import_rikkahub_result_summary,
                        result.discovered.conversations,
                        result.discovered.messages,
                        result.newConversations,
                        result.newMessages,
                        result.existingMessages,
                        result.newAttachments,
                        result.existingAttachments,
                        result.missingAttachments,
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { rikkaHubImportResult = null }) {
                    Text(stringResource(R.string.confirm))
                }
            },
        )
    }

    deepSeekImportPreview?.let { preview ->
        DeepSeekWindowSelectionDialog(
            scan = preview,
            selectedIds = selectedDeepSeekWindowIds,
            onSelectedIdsChange = { selectedDeepSeekWindowIds = it },
            onDismiss = {
                vm.discardScannedDeepSeekExport()
                deepSeekImportPreview = null
                selectedDeepSeekWindowIds = emptySet()
            },
            onConfirm = {
                val selected = selectedDeepSeekWindowIds
                deepSeekImportPreview = null
                selectedDeepSeekWindowIds = emptySet()
                scope.launch {
                    isRestoring = true
                    runCatching { vm.importScannedDeepSeekExport(selected) }
                        .onSuccess { deepSeekImportResult = it }
                        .onFailure { error ->
                            toaster.show(
                                context.getString(R.string.backup_page_restore_failed, error.message ?: ""),
                                type = ToastType.Error,
                            )
                        }
                    isRestoring = false
                }
            },
        )
    }

    deepSeekImportResult?.let { result ->
        AlertDialog(
            onDismissRequest = { deepSeekImportResult = null },
            title = { Text(stringResource(R.string.backup_page_import_deepseek_complete)) },
            text = {
                Text(
                    stringResource(
                        R.string.backup_page_import_deepseek_summary,
                        result.importedConversations,
                        result.skippedExistingConversations,
                        result.skippedEmptyConversations,
                        result.missingAttachments,
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { deepSeekImportResult = null }) {
                    Text(stringResource(R.string.confirm))
                }
            },
        )
    }

    chatGptImportPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = {
                vm.discardScannedChatGptExport()
                chatGptImportPreview = null
            },
            title = { Text(stringResource(R.string.backup_page_import_chatgpt_preview_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.backup_page_import_chatgpt_preview_summary,
                        preview.conversations,
                        preview.messages,
                        preview.attachments,
                        preview.messagesWithoutExactTimestamp,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        chatGptImportPreview = null
                        scope.launch {
                            isRestoring = true
                            runCatching { vm.importScannedChatGptExport() }
                                .onSuccess { chatGptImportResult = it }
                                .onFailure { error ->
                                    toaster.show(
                                        context.getString(R.string.backup_page_restore_failed, error.message ?: ""),
                                        type = ToastType.Error,
                                    )
                                }
                            isRestoring = false
                        }
                    }
                ) {
                    Text(stringResource(R.string.backup_page_import_chatgpt_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        vm.discardScannedChatGptExport()
                        chatGptImportPreview = null
                    }
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    chatGptImportResult?.let { result ->
        AlertDialog(
            onDismissRequest = { chatGptImportResult = null },
            title = { Text(stringResource(R.string.backup_page_import_chatgpt_complete)) },
            text = {
                Text(
                    stringResource(
                        R.string.backup_page_import_chatgpt_result_summary,
                        result.discovered.conversations,
                        result.discovered.messages,
                        result.discovered.attachments,
                        result.newConversations,
                        result.newMessages,
                        result.newAttachments,
                        result.existingMessages,
                        result.missingAttachments,
                        result.discovered.messagesWithoutExactTimestamp,
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { chatGptImportResult = null }) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showChatGptDetails = true }) {
                    Text(stringResource(R.string.backup_page_import_chatgpt_details))
                }
            },
        )
        if (showChatGptDetails) {
            AlertDialog(
                onDismissRequest = { showChatGptDetails = false },
                title = { Text(stringResource(R.string.backup_page_import_chatgpt_details)) },
                text = {
                    Text(
                        stringResource(
                            R.string.backup_page_import_chatgpt_details_summary,
                            result.existingMessages,
                            result.existingAttachments,
                            result.missingAttachments,
                            result.discovered.messagesWithoutExactTimestamp,
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = { showChatGptDetails = false }) {
                        Text(stringResource(R.string.confirm))
                    }
                },
            )
        }
    }

    if (showImportConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showImportConfirmDialog = false },
            title = { Text(stringResource(R.string.backup_page_local_backup_import)) },
            text = { Text(stringResource(R.string.backup_page_import_overwrite_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showImportConfirmDialog = false
                        importType = "local"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportConfirmDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
