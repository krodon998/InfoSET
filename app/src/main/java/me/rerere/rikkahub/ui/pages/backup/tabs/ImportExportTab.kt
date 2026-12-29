package me.rerere.rikkahub.ui.pages.backup.tabs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.FileExport
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.sync.BackupCategory
import me.rerere.rikkahub.data.sync.InfoSetBackupApp
import me.rerere.rikkahub.data.sync.importer.ChatGptImportResult
import me.rerere.rikkahub.data.sync.importer.ChatGptImportScan
import me.rerere.rikkahub.data.sync.importer.DeepSeekImportResult
import me.rerere.rikkahub.data.sync.importer.DeepSeekImportScan
import me.rerere.rikkahub.data.sync.importer.RikkaHubImportResult
import me.rerere.rikkahub.data.sync.importer.RikkaHubImportScan
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.backup.BackupVM
import me.rerere.rikkahub.ui.pages.backup.components.BackupActionIcon
import me.rerere.rikkahub.ui.pages.backup.components.ChatGptWindowSelectionDialog
import me.rerere.rikkahub.ui.pages.backup.components.DeepSeekWindowSelectionDialog
import me.rerere.rikkahub.ui.pages.backup.components.RikkaHubWindowSelectionDialog
import me.rerere.rikkahub.ui.pages.backup.components.backupContentItem
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.ui.toast.ToastType
import java.io.File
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
    var showMigrationDialog by remember { mutableStateOf(false) }
    var migrationPass by remember { mutableStateOf("") }
    var migrationRepeat by remember { mutableStateOf("") }
    var migrationExporting by remember { mutableStateOf(false) }
    var migrationLaunchPending by remember { mutableStateOf(false) }
    var migrationCancelRequested by remember { mutableStateOf(false) }
    var migrationJob by remember { mutableStateOf<Job?>(null) }
    val migrationProgress by vm.migrationPreparationProgress.collectAsStateWithLifecycle()
    val ordinaryProgress by vm.ordinaryBackupProgress.collectAsStateWithLifecycle()
    var showImportConfirmDialog by remember { mutableStateOf(false) }
    var deepSeekImportResult by remember { mutableStateOf<DeepSeekImportResult?>(null) }
    var deepSeekImportPreview by remember { mutableStateOf<DeepSeekImportScan?>(null) }
    var selectedDeepSeekWindowIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var rikkaHubImportPreview by remember { mutableStateOf<RikkaHubImportScan?>(null) }
    var selectedRikkaHubWindowIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var rikkaHubImportResult by remember { mutableStateOf<RikkaHubImportResult?>(null) }
    var chatGptImportPreview by remember { mutableStateOf<ChatGptImportScan?>(null) }
    var selectedChatGptWindowIds by remember { mutableStateOf<Set<String>>(emptySet()) }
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
                try {
                    vm.exportToDocument(context.contentResolver, targetUri)
                    toaster.show(
                        context.getString(R.string.backup_page_backup_success),
                        type = ToastType.Success
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    toaster.show(
                        "备份保存或回读校验失败。旧备份未被应用替换，请另选新文件重试。",
                        type = ToastType.Error
                    )
                } finally {
                    isExporting = false
                }

            }
        }
    }

    val migrationSave = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        migrationLaunchPending = false
        val pass = migrationPass.toCharArray()
        migrationPass = ""
        migrationRepeat = ""
        showMigrationDialog = false
        if (uri == null) pass.fill('\u0000') else {
            migrationExporting = true
            migrationCancelRequested = false
            migrationJob = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val blockers = vm.exportMigrationPreparation(context.contentResolver, uri, pass)
                    toaster.show("加密准备包已保存并校验；仍有 $blockers 类整家迁入阻断项，不能替代普通备份。",
                        type = ToastType.Success)
                } catch (cancel: CancellationException) {
                    if (migrationCancelRequested) toaster.show("已停止准备。若保存位置留下未完成的文件，请不要使用；旧家未迁动。")
                    throw cancel
                } catch (error: Exception) {
                    val detail = when ((error as? me.rerere.rikkahub.data.sync.MigrationFenceException)?.reason) {
                        "MIGRATION_WORK_STILL_ACTIVE" -> "家中仍有任务正在进行，待完成后重试。"
                        "MIGRATION_UNFLUSHED_EDITOR_DATA" -> "有未保存的编辑，请先保存。"
                        "MIGRATION_SOURCE_CHANGED" -> "清点期间资料发生变化，请重试。"
                        "MIGRATION_ARCHIVE_SPACE_INSUFFICIENT", "MIGRATION_DISK_SPACE_INSUFFICIENT", "MIGRATION_STAGING_DISK_BUDGET" -> "可用空间不足，请先腾出空间。"
                        "MIGRATION_SOURCE_ALIAS", "MIGRATION_WATCH_LIMIT" -> "发现尚未覆盖的本地资料形态，准备未完成。"
                        else -> "请核对恢复码、独立口令或剩余空间。"
                    }
                    toaster.show("搬家准备包未完成，旧家仍保留。$detail", type = ToastType.Error)
                } finally {
                    pass.fill('\u0000')
                    migrationExporting = false
                    migrationCancelRequested = false
                    migrationJob = null
                }
            }
            if (migrationJob?.start() != true) {
                pass.fill('\u0000')
                migrationExporting = false
                migrationJob = null
            }
        }
    }

    if (showMigrationDialog) {
        fun dismissMigration() {
            showMigrationDialog = false
            migrationPass = ""
            migrationRepeat = ""
        }
        SoftwareAlertDialog(
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            onDismissRequest = { if (!migrationLaunchPending) dismissMigration() },
            title = { Text("独立搬家准备包") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("使用已保存的备份恢复码加密外包；逐主体私密日记、交接和意图另用独立口令封装。" +
                        "独立口令仅在新家受权恢复时使用，不交给转换器。")
                    Text("目前是准备清点包，未解决的密封信件、外部唯一原件、历史记录与一致性会列为阻断。不能直接恢复、不能卸载旧家。")
                    OutlinedTextField(migrationPass, { migrationPass = it },
                        label = { Text("独立私密口令（至少 12 位）") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                    OutlinedTextField(migrationRepeat, { migrationRepeat = it },
                        label = { Text("再次输入口令") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(enabled = !migrationLaunchPending && migrationPass.length >= 12 && migrationPass == migrationRepeat,
                    onClick = {
                        migrationLaunchPending = true
                        try {
                            migrationSave.launch("infoset_migration_preparation_" + java.util.UUID.randomUUID() + ".zip")
                        } catch (_: Exception) {
                            migrationLaunchPending = false
                            dismissMigration()
                            toaster.show("无法打开保存位置，请重试。", type = ToastType.Error)
                        }
                    }) { Text("生成准备包") }
            },
            dismissButton = { TextButton(enabled = !migrationLaunchPending, onClick = { dismissMigration() }) { Text("取消") } },
        )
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
                            val staged = vm.scanChatGptExport(sourceUri)
                            chatGptImportPreview = staged.scan
                            selectedChatGptWindowIds =
                                staged.scan.windows.mapTo(linkedSetOf()) { it.sourceConversationId }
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
                onClick = if (!isExporting && !migrationExporting) {
                    {
                        val timestamp = LocalDateTime.now()
                            .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                        createDocumentLauncher.launch("infoset_backup_$timestamp.zip")
                    }
                } else {
                    null
                },
                headlineContent = { Text(stringResource(R.string.backup_page_local_backup_export)) },
                supportingContent = {
                    Text(
                        if (isExporting) {
                            if (ordinaryProgress.isNotBlank()) ordinaryProgress else stringResource(R.string.backup_page_exporting)
                        } else {
                            stringResource(R.string.backup_page_export_desc)
                        }
                    )
                },
                leadingContent = { BackupActionIcon(HugeIcons.FileExport, loading = isExporting) },
            )

            item(
                onClick = if (!isRestoring && !migrationExporting) {
                    {
                        showImportConfirmDialog = true
                    }
                } else {
                    null
                },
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

        CardGroup(title = { Text("搬家准备") }) {
            item(
                onClick = if (!migrationExporting && !isExporting && !isRestoring) {
                    { showMigrationDialog = true }
                } else null,
                headlineContent = { Text("加密搬家准备包") },
                supportingContent = { Text(if (migrationExporting) migrationProgress.ifBlank { "正在核验保存…" }
                    else "独立于普通备份；清点阻断，含已支持的资料和密封分区") },
                leadingContent = { BackupActionIcon(HugeIcons.FileExport, loading = migrationExporting) },
            )
            if (migrationExporting) item(
                onClick = if (!migrationCancelRequested) {
                    { migrationCancelRequested = true; migrationJob?.cancel() }
                } else null,
                headlineContent = { Text(if (migrationCancelRequested) "正在停止" else "取消准备") },
                supportingContent = { Text("当前数据库操作可能需要短暂时间结束") },
                leadingContent = { BackupActionIcon(HugeIcons.Cancel01, loading = migrationCancelRequested) },
            )
        }

        CardGroup(
            title = { Text(stringResource(R.string.backup_page_import_from_other_app)) },
        ) {
            item(
                onClick = if (!isRestoring && !migrationExporting) {
                    {
                        importType = "chatgpt"
                        openDocumentLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                    }
                } else {
                    null
                },
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_chatgpt)) },
                supportingContent = { Text(stringResource(R.string.backup_page_import_chatgpt_desc)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "chatgpt")
                },
            )

            item(
                onClick = if (!isRestoring && !migrationExporting) {
                    {
                        importType = "deepseek"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                } else {
                    null
                },
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_deepseek)) },
                supportingContent = {
                    Text(stringResource(R.string.backup_page_import_deepseek_desc))
                },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "deepseek")
                },
            )

            item(
                onClick = if (!isRestoring && !migrationExporting) {
                    {
                        importType = "rikkahub"
                        openDocumentLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                    }
                } else {
                    null
                },
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_rikkahub)) },
                supportingContent = { Text(stringResource(R.string.backup_page_import_rikkahub_desc)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "rikkahub")
                },
            )

            item(
                onClick = if (!isRestoring && !migrationExporting) {
                    {
                        importType = "chatbox"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                } else {
                    null
                },
                headlineContent = { Text(stringResource(R.string.backup_page_import_from_chatbox)) },
                supportingContent = { Text(stringResource(R.string.backup_page_import_chatbox_desc)) },
                leadingContent = {
                    BackupActionIcon(HugeIcons.FileImport, loading = isRestoring && importType == "chatbox")
                },
            )

            item(
                onClick = if (!isRestoring && !migrationExporting) {
                    {
                        importType = "cherry"
                        openDocumentLauncher.launch(arrayOf("application/zip"))
                    }
                } else {
                    null
                },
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
        SoftwareAlertDialog(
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
        SoftwareAlertDialog(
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
        ChatGptWindowSelectionDialog(
            scan = preview,
            selectedIds = selectedChatGptWindowIds,
            onSelectedIdsChange = { selectedChatGptWindowIds = it },
            onDismiss = {
                vm.discardScannedChatGptExport()
                chatGptImportPreview = null
                selectedChatGptWindowIds = emptySet()
            },
            onConfirm = {
                val selected = selectedChatGptWindowIds
                chatGptImportPreview = null
                selectedChatGptWindowIds = emptySet()
                scope.launch {
                    isRestoring = true
                    runCatching { vm.importScannedChatGptExport(selected) }
                        .onSuccess { chatGptImportResult = it }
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

    chatGptImportResult?.let { result ->
        SoftwareAlertDialog(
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
            SoftwareAlertDialog(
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
        SoftwareAlertDialog(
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
