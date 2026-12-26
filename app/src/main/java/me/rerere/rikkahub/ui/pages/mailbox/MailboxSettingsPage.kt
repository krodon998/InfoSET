package me.rerere.rikkahub.ui.pages.mailbox

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.MAILBOX_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.InfoOsNotificationPreference
import me.rerere.rikkahub.data.gifts.MailboxArchiveImporter
import me.rerere.rikkahub.data.repository.HistoricalImportService
import me.rerere.rikkahub.data.repository.RecoveryReconcileReason
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupScope
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.setting.SettingVM
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

/**
 * Software-mode mailbox settings. This page only projects existing mailbox/settings/backup
 * facts; it never owns a second copy of letter or notification state.
 */
@Composable
fun MailboxSettingsPage(
    section: String = "",
    vm: SettingVM = koinViewModel(),
    shareToChat: ((String, String) -> Unit)? = null,
) {
    val nav = LocalNavController.current
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val preference = settings.infoOsSettings.notifications["mailbox"] ?: InfoOsNotificationPreference()

    val history = koinInject<HistoricalImportService>()
    val scheduler = koinInject<RecoverySchedulerRepository>()
    val importer = remember(history) { MailboxArchiveImporter(history) }
    val scope = rememberCoroutineScope()
    var isImporting by remember { mutableStateOf(false) }
    var importDialogTitle by remember { mutableStateOf<String?>(null) }
    var importDialogMessage by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val readError = context.getString(R.string.mailbox_import_read_error)
        isImporting = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri) ?: error(readError)
                    val report = input.use { importer.importZip(it) }
                    scheduler.reconcile(RecoveryReconcileReason.APP_START)
                    report
                }
            }
            result.onSuccess { report ->
                importDialogTitle = context.getString(R.string.mailbox_import_complete_title)
                importDialogMessage = context.getString(
                    R.string.mailbox_import_complete_message,
                    report.imported,
                    report.duplicates,
                    report.ignored,
                )
            }.onFailure { error ->
                importDialogTitle = context.getString(R.string.mailbox_import_failed_title)
                importDialogMessage = context.getString(
                    R.string.mailbox_import_failed_message,
                    error.message ?: readError,
                )
            }
            isImporting = false
        }
    }

    fun CardGroupScope.importLettersItem() {
        item(
            onClick = if (isImporting) {
                null
            } else {
                {
                    importLauncher.launch(
                        arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                    )
                }
            },
            headlineContent = { Text(if (isImporting) "正在导入…" else "导入历史信件") },
            supportingContent = { Text("从 ZIP 文件追加信件，自动跳过重复内容。") },
            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
        )
    }

    fun updatePreference(transform: (InfoOsNotificationPreference) -> InfoOsNotificationPreference) {
        vm.updateSettings { latest ->
            val current = latest.infoOsSettings.notifications["mailbox"] ?: InfoOsNotificationPreference()
            latest.copy(
                infoOsSettings = latest.infoOsSettings.copy(
                    notifications = latest.infoOsSettings.notifications +
                        ("mailbox" to transform(current))
                )
            )
        }
    }

    var infoOpen by remember { mutableStateOf(false) }
    if (infoOpen) me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
        onDismissRequest = { infoOpen = false },
        title = { Text("信件与隐私") },
        text = { Text("新信只保存文字和必要的寄送信息。寄出后，正文和可拆时间固定，寄信人仍可回看原文。\n\n到期后需亲手拆封才会显示正文并记下拆信时间。") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { infoOpen = false }) { Text("知道了") } },
    )
    val title = when (section) {
        "letters" -> "信件管理"
        "data" -> "信箱 · 数据管理"
        "storage" -> "信箱 · 存储维护"
        "lifecycle" -> "信箱 · 信件生命周期"
        "notifications" -> "信箱 · 通知"
        else -> "信箱设置"
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(title) },
                actions = {
                    androidx.compose.material3.IconButton(onClick = { infoOpen = true },
                        modifier = Modifier.semantics { contentDescription = "信件与隐私说明" }) {
                        val ink = androidx.compose.material3.LocalContentColor.current
                        androidx.compose.foundation.Canvas(Modifier.size(21.dp)) {
                            drawCircle(ink, size.width * .44f, style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
                            drawCircle(ink, 1.15.dp.toPx(), center.copy(y = size.height * .32f))
                            drawLine(ink, center.copy(y = size.height * .49f), center.copy(y = size.height * .70f),
                                strokeWidth = 1.8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        }
                    }
                },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { contentPadding ->
        if (section == "letters") LetterManagement(contentPadding, shareToChat)
        else LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (section) {
                "" -> item {
                    CardGroup {
                        item(
                            onClick = { nav.navigate(Screen.MailboxSettings("letters")) },
                            headlineContent = { Text("信件管理") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { nav.navigate(Screen.MailboxSettings("data")) },
                            headlineContent = { Text("数据管理") },
                            supportingContent = { Text("导入、导出与恢复") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { nav.navigate(Screen.MailboxSettings("notifications")) },
                            headlineContent = { Text("通知") },
                            supportingContent = { Text("内部到期提醒与 Android 外部通知分开管理") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                    }
                }

                "data", "storage" -> {
                    item {
                        CardGroup {
                            item(
                                onClick = { nav.navigate(Screen.Backup) },
                                headlineContent = { Text("导出 / 恢复信箱") },
                                supportingContent = {
                                    Text("使用现有选择性备份，只勾选“信箱”即可生成单 App 导出；不会夹带其他 App 正文或媒体。")
                                },
                                trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                            )
                            importLettersItem()
                        }
                    }
                }

                "lifecycle" -> item {
                    CardGroup {
                        item(
                            headlineContent = { Text("新增只写未来信") },
                            supportingContent = { Text("新信只保存纯文字正文与必要元数据，不新增普通即时信或媒体附件。") },
                        )
                        item(
                            headlineContent = { Text("寄出后冻结") },
                            supportingContent = { Text("正文与可拆时间寄出后固定；寄信人仍可回看自己的原文。") },
                        )
                        item(
                            headlineContent = { Text("到期仍需亲手拆封") },
                            supportingContent = { Text("到达可拆时间只改变可拆状态；真正拆封后才记录 openedAt 并显示正文。") },
                        )
                    }
                }

                "notifications" -> {
                    item {
                        CardGroup(title = { Text("InfoSET 内部提醒") }) {
                            switchItem(
                                checked = preference.enabled,
                                onCheckedChange = { enabled ->
                                    updatePreference { it.copy(enabled = enabled) }
                                },
                                headlineContent = { Text("允许信箱内部提醒") },
                            )
                            switchItem(
                                checked = preference.categoryEnabled("ready"),
                                enabled = preference.enabled,
                                onCheckedChange = { enabled ->
                                    updatePreference {
                                        it.copy(categories = it.categories + ("ready" to enabled))
                                    }
                                },
                                headlineContent = { Text("未来信到期") },
                                supportingContent = { Text("只显示“有一封可以拆开的信”，不暴露标题、寄件者或正文。") },
                            )
                            switchItem(
                                checked = preference.badge,
                                enabled = preference.enabled,
                                onCheckedChange = { enabled ->
                                    updatePreference { it.copy(badge = enabled) }
                                },
                                headlineContent = { Text("角标") },
                            )
                        }
                    }
                    item {
                        CardGroup(title = { Text("Android 外部通知") }) {
                            item(
                                onClick = {
                                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            putExtra(Settings.EXTRA_CHANNEL_ID, MAILBOX_NOTIFICATION_CHANNEL_ID)
                                        }
                                    } else {
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        }
                                    }
                                    context.startActivity(intent)
                                },
                                headlineContent = { Text("未来信到期 Channel") },
                                supportingContent = { Text("由 Android 系统单独控制；不跟随上面的内部提醒开关。") },
                                trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (importDialogMessage != null) {
        SoftwareAlertDialog(
            onDismissRequest = {
                importDialogTitle = null
                importDialogMessage = null
            },
            title = { Text(importDialogTitle.orEmpty()) },
            text = { Text(importDialogMessage.orEmpty()) },
            confirmButton = {
                TextButton(
                    onClick = {
                        importDialogTitle = null
                        importDialogMessage = null
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        )
    }
}
