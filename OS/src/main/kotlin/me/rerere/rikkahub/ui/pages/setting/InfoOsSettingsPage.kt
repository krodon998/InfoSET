package me.rerere.rikkahub.ui.pages.setting

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.AutomaticUpdates
import me.rerere.rikkahub.data.datastore.DockMaterial
import me.rerere.rikkahub.data.datastore.FolderCoverSize
import me.rerere.rikkahub.data.datastore.FolderGrid
import me.rerere.rikkahub.data.datastore.HomeGrid
import me.rerere.rikkahub.data.datastore.InfoOsDesktopFolder
import me.rerere.rikkahub.data.datastore.InfoOsNotificationPreference
import me.rerere.rikkahub.data.datastore.InfoOsWallpaper
import me.rerere.rikkahub.data.datastore.InfoSetMode
import me.rerere.rikkahub.data.datastore.NewAppPlacement
import me.rerere.rikkahub.data.datastore.RequirePasscode
import me.rerere.rikkahub.data.datastore.effectiveModes
import me.rerere.rikkahub.data.datastore.withModeEnabled
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.nav.SingleTitleBar
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.SetGlassSlider
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.rememberColorMode
import me.rerere.rikkahub.ui.pages.desktop.deleteDesktopFolder
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.theme.ColorMode
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.UiState
import me.rerere.rikkahub.utils.UpdateChecker
import me.rerere.rikkahub.utils.Version
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import kotlin.math.roundToInt

enum class InfoOsSettingSection {
    ACCOUNT,
    PERSONAL_INFO,
    LOGIN_SECURITY,
    GENERAL,
    DATA_MANAGEMENT,
    SOFTWARE_UPDATE,
    AIRE_INTELLIGENCE,
    APPS_SERVICES,
    DISPLAY_BRIGHTNESS,
    OPENING_SCENE,
    FONT,
    HOME_DOCK,
    DESKTOP_FOLDERS,
    WALLPAPER,
    NOTIFICATIONS,
    APP_NOTIFICATION,
}

private enum class WallpaperTarget { LOCK, HOME, BOTH }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoOsSettingsPage(
    sectionName: String,
    detail: String = "",
    vm: SettingVM = koinViewModel(),
) {
    val section = remember(sectionName) {
        runCatching { InfoOsSettingSection.valueOf(sectionName) }.getOrDefault(InfoOsSettingSection.GENERAL)
    }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val info = settings.infoOsSettings
    val navController = LocalNavController.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val updateChecker: UpdateChecker = koinInject()
    val filesManager: FilesManager = koinInject()
    val scope = rememberCoroutineScope()
    val usedAvatarFiles by filesManager.observe(FileFolders.AVATARS)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val fingerprintAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.USE_BIOMETRIC) ==
        PackageManager.PERMISSION_GRANTED

    fun navigate(target: InfoOsSettingSection, targetDetail: String = "") {
        navController.navigate(Screen.InfoOsSetting(target.name, targetDetail))
    }

    fun updateInfo(transform: (me.rerere.rikkahub.data.datastore.InfoOsSettings) -> me.rerere.rikkahub.data.datastore.InfoOsSettings) {
        vm.updateSettings { latest -> latest.copy(infoOsSettings = transform(latest.infoOsSettings)) }
    }

    var wallpaperTarget by remember { mutableStateOf<WallpaperTarget?>(null) }
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = wallpaperTarget
        wallpaperTarget = null
        if (uri != null && target != null) {
            scope.launch {
                val saved = filesManager.saveManagedFromUri(FileFolders.WALLPAPERS, uri)
                val current = info.wallpapers.find { it.id == info.activeWallpaperId }
                val id = UUID.randomUUID().toString()
                val value = filesManager.getFile(saved).toUri().toString()
                val wallpaper = when (target) {
                    WallpaperTarget.LOCK -> InfoOsWallpaper(
                        id = id,
                        lockUri = value,
                        homeUri = current?.homeUri.orEmpty()
                    )
                    WallpaperTarget.HOME -> InfoOsWallpaper(
                        id = id,
                        lockUri = current?.lockUri.orEmpty(),
                        homeUri = value
                    )
                    WallpaperTarget.BOTH -> InfoOsWallpaper(id = id, lockUri = value, homeUri = value)
                }
                updateInfo { it.copy(wallpapers = it.wallpapers + wallpaper) }
            }
        }
    }

    var showPasscodeDialog by remember { mutableStateOf(false) }
    var passcode by remember { mutableStateOf("") }
    var passcodeError by remember { mutableStateOf(false) }
    var showGridDialog by remember { mutableStateOf(false) }
    var showPlacementDialog by remember { mutableStateOf(false) }
    var showMaterialDialog by remember { mutableStateOf(false) }
    var showUpdateModeDialog by remember { mutableStateOf(false) }
    var showRequireDialog by remember { mutableStateOf(false) }
    var showFolderCoverDialog by remember { mutableStateOf(false) }
    var showFolderGridDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }
    var editingFolderId by remember { mutableStateOf<String?>(null) }
    var showAppearanceScheduleDialog by remember { mutableStateOf(false) }
    var showDisplayNameDialog by remember { mutableStateOf(false) }
    var displayNameDraft by remember(settings.displaySetting.userNickname) {
        mutableStateOf(settings.displaySetting.userNickname)
    }
    var customMinutes by remember(info.requirePasscodeAfterMinutes) {
        mutableStateOf(info.requirePasscodeAfterMinutes.toString())
    }
    var customizingWallpaperId by remember { mutableStateOf<String?>(null) }
    var lightTime by remember(info.lightAppearanceMinutes) {
        mutableStateOf(formatMinutes(info.lightAppearanceMinutes))
    }
    var darkTime by remember(info.darkAppearanceMinutes) {
        mutableStateOf(formatMinutes(info.darkAppearanceMinutes))
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            SingleTitleBar(
                title = {
                    OsSettingText(
                        stringResource(section.titleRes(detail)),
                        osOnly =
                        section == InfoOsSettingSection.HOME_DOCK || section == InfoOsSettingSection.DESKTOP_FOLDERS ||
                            section == InfoOsSettingSection.WALLPAPER
                    )
                },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { contentPadding ->
        FadingColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(contentPadding).imePadding(),
            contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (section) {
                InfoOsSettingSection.ACCOUNT -> item {
                    CardGroup {
                        item(
                            onClick = { navigate(InfoOsSettingSection.PERSONAL_INFO) },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_personal_info)) },
                            supportingContent = { Text(stringResource(R.string.infoos_settings_local_profile)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navigate(InfoOsSettingSection.LOGIN_SECURITY) },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_login_security)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.Backup) },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_backup)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.infoos_settings_sign_out)) },
                            supportingContent = { Text(stringResource(R.string.infoos_settings_no_cloud_account)) },
                        )
                    }
                }

                InfoOsSettingSection.PERSONAL_INFO -> item {
                    val displayName = settings.displaySetting.userNickname.takeIf(String::isNotBlank)
                        ?: stringResource(R.string.infoos_settings_local_profile)
                    LaunchedEffect(settings.displaySetting.userAvatar) {
                        filesManager.reclassifyLegacyAvatars(
                            (settings.displaySetting.userAvatar as? Avatar.Image)?.url
                        )
                    }
                    CardGroup {
                        item(
                            onClick = {
                                displayNameDraft = settings.displaySetting.userNickname
                                showDisplayNameDialog = true
                            },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_display_name)) },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CardGroupValue(displayName)
                                    Icon(HugeIcons.ArrowRight01, null)
                                }
                            },
                        )
                        formItem(
                            headlineContent = { Text(stringResource(R.string.infoos_settings_decorative_avatar)) },
                            trailingContent = if (settings.displaySetting.userAvatar !is Avatar.Dummy) {
                                {
                                    TextButton(onClick = {
                                        vm.updateSettings { latest ->
                                            latest.copy(
                                                displaySetting = latest.displaySetting.copy(userAvatar = Avatar.Dummy)
                                            )
                                        }
                                    }) {
                                        Text(stringResource(R.string.infoos_settings_restore_initial))
                                    }
                                }
                            } else {
                                null
                            },
                        ) {
                            val currentAvatar = settings.displaySetting.userAvatar
                            val currentUrl = (currentAvatar as? Avatar.Image)?.url
                            val pastAvatars = orderPastAvatars(
                                files = usedAvatarFiles.filter { it.relativePath.startsWith(FileFolders.AVATARS + "/") },
                                currentUrl = currentUrl,
                                resolveUrl = { filesManager.getFile(it).toUri().toString() },
                            )
                            val avatarEntries = listOf<ManagedFileEntity?>(null) + pastAvatars
                            avatarEntries.chunked(2).forEach { rowEntries ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                                ) {
                                    rowEntries.forEach { file ->
                                        val isCurrent = file == null
                                        val avatar = if (isCurrent) {
                                            currentAvatar
                                        } else {
                                            Avatar.Image(filesManager.getFile(file).toUri().toString())
                                        }
                                        UIAvatar(
                                            name = displayName,
                                            value = avatar,
                                            modifier = Modifier.weight(1f).aspectRatio(1f),
                                            shape = androidx.compose.foundation.shape.CircleShape,
                                            onUpdate = { updated ->
                                                vm.updateSettings { latest ->
                                                    latest.copy(
                                                        displaySetting = latest.displaySetting.copy(
                                                            userAvatar = updated
                                                        )
                                                    )
                                                }
                                            },
                                            additionalActionLabel = if (isCurrent) {
                                                null
                                            } else {
                                                stringResource(R.string.infoos_settings_use_this_avatar)
                                            },
                                            onAdditionalAction = if (isCurrent) {
                                                null
                                            } else {
                                                {
                                                    val selected = requireNotNull(file)
                                                    val value = Avatar.Image(
                                                        filesManager.getFile(selected).toUri().toString()
                                                    )
                                                    vm.updateSettings { latest ->
                                                        latest.copy(
                                                            displaySetting = latest.displaySetting.copy(
                                                                userAvatar = value
                                                            )
                                                        )
                                                    }
                                                    scope.launch { filesManager.markAvatarUsed(selected.id) }
                                                }
                                            },
                                            showEditBadge = isCurrent,
                                            onForget = if (avatar is Avatar.Dummy) null else ({
                                                val target = file ?: usedAvatarFiles.firstOrNull {
                                                    filesManager.getFile(it).toUri().toString() == currentUrl
                                                }
                                                if (isCurrent) vm.updateSettings { latest ->
                                                    if (latest.displaySetting.userAvatar != avatar) latest
                                                    else latest.copy(displaySetting=latest.displaySetting.copy(userAvatar=Avatar.Dummy))
                                                }
                                                if(target!=null) scope.launch { filesManager.forgetProfileImage(target.id) }
                                                Unit
                                            }),
                                        )
                                    }
                                    if (rowEntries.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                InfoOsSettingSection.LOGIN_SECURITY -> item {
                    CardGroup {
                        item(
                            onClick = { showPasscodeDialog = true },
                            headlineContent = {
                                Text(
                                    stringResource(
                                        if (info.passcodeHash.isBlank()) {
                                            R.string.infoos_settings_set_password
                                        } else {
                                            R.string.infoos_settings_change_password
                                        }
                                    )
                                )
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        if (info.passcodeHash.isNotBlank()) {
                            switchItem(
                                checked = info.fingerprintEnabled,
                                enabled = fingerprintAvailable,
                                onCheckedChange = { enabled -> updateInfo { it.copy(fingerprintEnabled = enabled) } },
                                headlineContent = { Text(stringResource(R.string.infoos_settings_fingerprint)) },
                                supportingContent = if (!fingerprintAvailable) {
                                    { Text(stringResource(R.string.infoos_settings_fingerprint_unavailable)) }
                                } else {
                                    null
                                },
                            )
                            item(
                                onClick = { showRequireDialog = true },
                                headlineContent = { Text(stringResource(R.string.infoos_settings_require_password)) },
                                trailingContent = {
                                    CardGroupValue(
                                        if (info.requirePasscode == RequirePasscode.IMMEDIATELY) {
                                            stringResource(R.string.infoos_settings_immediately)
                                        } else {
                                            stringResource(
                                                R.string.infoos_settings_after_minutes,
                                                info.requirePasscodeAfterMinutes
                                            )
                                        }
                                    )
                                },
                            )
                            item(
                                onClick = {
                                    updateInfo {
                                        it.copy(passcodeSalt = "", passcodeHash = "", fingerprintEnabled = false)
                                    }
                                },
                                headlineContent = { Text(stringResource(R.string.infoos_settings_remove_password)) },
                            )
                        }
                    }
                }

                InfoOsSettingSection.DATA_MANAGEMENT -> item {
                    CardGroup {
                        item(onClick = { navController.navigate(Screen.Diary) },
                            headlineContent = { Text("日记") },supportingContent={Text("显示与普通日记数据")},
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) })
                        item(onClick = { navController.navigate(Screen.SourceMigration) },
                            headlineContent = { Text("搬家中心") },supportingContent={Text("旧库迁入与私密迁移包")},
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) })
                        item(
                            onClick = { navController.navigate(Screen.Backup) },
                            headlineContent = { Text(stringResource(R.string.setting_page_data_backup)) },
                            supportingContent = { Text(stringResource(R.string.setting_page_data_backup_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.ObjectReferences()) },
                            headlineContent = { Text(stringResource(R.string.object_reference_page_title)) },
                            supportingContent = { Text(stringResource(R.string.object_reference_setting_description)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingFiles) },
                            headlineContent = { Text(stringResource(R.string.setting_page_chat_storage)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SourceMigration) },
                            headlineContent = { Text(stringResource(R.string.infoset_move_center)) },
                            supportingContent = { Text("从已绑定的 GitHub 或本机预览并迁入") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                    }
                }

                InfoOsSettingSection.GENERAL -> item {
                    CardGroup {
                        item(
                            onClick = { navigate(InfoOsSettingSection.SOFTWARE_UPDATE) },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_software_update)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingPreferencesGeneral) },
                            headlineContent = { Text(stringResource(R.string.setting_page_preferences_general)) },
                            supportingContent = {
                                Text(
                                    stringResource(R.string.setting_page_preferences_general_desc)
                                )
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingPreferencesNetwork) },
                            headlineContent = { Text(stringResource(R.string.setting_page_preferences_network)) },
                            supportingContent = {
                                Text(
                                    stringResource(R.string.setting_page_preferences_network_desc)
                                )
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navigate(InfoOsSettingSection.DATA_MANAGEMENT) },
                            headlineContent = { Text(stringResource(R.string.infoset_data_management)) },
                            supportingContent = { Text("备份 · 引用 · 存储 · 搬家") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.CrossAppOperations) },
                            headlineContent = { Text(stringResource(R.string.cross_app_operation_page_title)) },
                            supportingContent = {
                                Text(stringResource(R.string.cross_app_operation_setting_description))
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.RecoveryScheduler) },
                            headlineContent = { Text(stringResource(R.string.recovery_scheduler_page_title)) },
                            supportingContent = {
                                Text(stringResource(R.string.recovery_scheduler_setting_description))
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.Log) },
                            headlineContent = { Text(stringResource(R.string.setting_page_request_logs)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingAbout) },
                            headlineContent = { Text(stringResource(R.string.setting_page_about)) },
                            supportingContent = { Text(stringResource(R.string.setting_page_about_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                    }
                }

                InfoOsSettingSection.AIRE_INTELLIGENCE -> item {
                    CardGroup {
                        item(
                            onClick = { navController.navigate(Screen.AssistantMemory(settings.assistantId.toString(), management = true)) },
                            headlineContent = { Text("记忆设置") },
                            supportingContent = { Text("窗口提取 · 召回 · 整理与打标 · 授权") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingProvider) },
                            headlineContent = { Text(stringResource(R.string.setting_page_providers)) },
                            supportingContent = { Text(stringResource(R.string.setting_page_providers_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingModelRouting) },
                            headlineContent = { Text("模型与提示词") },
                            supportingContent = { Text("默认模型 · 调度与思考范围 · 提示词") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.ContextWorkbench) },
                            headlineContent = { Text("上下文编排") },
                            supportingContent = { Text("Prompt Slots · 顺序 · 预算 · Preset · 最小上下文") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SourceMigration) },
                            headlineContent = { Text("迁入 / 来源") },
                            supportingContent = { Text("扫描来源、稳定对象身份、原始字节迁入、版本与冲突") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.Assistant) },
                            headlineContent = { Text(stringResource(R.string.setting_page_assistant)) },
                            supportingContent = { Text(stringResource(R.string.setting_page_assistant_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.Habitat) },
                            supportingContent = { Text("Daddy Home、活动记录与产出") },
                            headlineContent = { Text(stringResource(R.string.infoset_desktop_habitat)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                    }
                }

                InfoOsSettingSection.APPS_SERVICES -> item {
                    CardGroup {
                        item(
                            onClick = { navController.navigate(Screen.Extensions) },
                            headlineContent = { Text(stringResource(R.string.setting_page_extensions)) },
                            supportingContent = { Text(stringResource(R.string.setting_page_extensions_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingMcp) },
                            headlineContent = { Text(stringResource(R.string.setting_page_mcp)) },
                            supportingContent = { Text(stringResource(R.string.setting_page_mcp_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingWeb) },
                            headlineContent = { Text(stringResource(R.string.setting_page_web_server)) },
                            supportingContent = { Text(stringResource(R.string.setting_page_web_server_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.ReadingSettings) },
                            headlineContent = { Text("共读") },
                            supportingContent = { Text("阅读设置 · 全书共用同一份排版与翻页偏好") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.HabitatSettings) },
                            headlineContent = { Text("栖所") },
                            supportingContent = { Text("通知、数据管理、房间与 Activity Journal 显示偏好") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.MailboxSettings()) },
                            headlineContent = { Text("信箱") },
                            supportingContent = { Text("数据管理、生命周期与通知") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                    }
                }

                InfoOsSettingSection.SOFTWARE_UPDATE -> {
                    item {
                        CardGroup {
                            item(
                                headlineContent = { Text(stringResource(R.string.infoos_settings_current_version)) },
                                trailingContent = { CardGroupValue(BuildConfig.VERSION_NAME) },
                            )
                            item(
                                onClick = { showUpdateModeDialog = true },
                                headlineContent = { Text(stringResource(R.string.infoos_settings_automatic_updates)) },
                                supportingContent = {
                                    Text(
                                        stringResource(
                                            if (info.automaticUpdates == AutomaticUpdates.WIFI_ONLY) {
                                                R.string.infoos_settings_wifi_auto
                                            } else {
                                                R.string.infoos_settings_manual_update
                                            }
                                        )
                                    )
                                },
                                trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                            )
                        }
                    }
                    item {
                        val updateState by updateChecker.updateState.collectAsStateWithLifecycle()
                        when (val state = updateState) {
                            UiState.Loading, UiState.Idle -> CircularProgressIndicator()
                            is UiState.Error -> Text(stringResource(R.string.infoos_settings_update_check_failed))
                            is UiState.Success -> {
                                val latest = state.data
                                val isNewer = Version(latest.version) > Version(BuildConfig.VERSION_NAME)
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        if (isNewer) {
                                            latest.version
                                        } else {
                                            stringResource(
                                                R.string.infoos_settings_up_to_date
                                            )
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                    if (latest.changelog.isNotBlank()) {
                                        MarkdownBlock(latest.changelog, style = MaterialTheme.typography.bodyMedium)
                                    }
                                    if (isNewer && latest.downloads.isNotEmpty()) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Button(onClick = {
                                                updateChecker.downloadUpdate(context, latest.downloads.first())
                                            }) { Text(stringResource(R.string.infoos_settings_update_now)) }
                                            OutlinedButton(onClick = {
                                                updateInfo { it.copy(dismissedUpdateVersion = latest.version) }
                                            }) { Text(stringResource(R.string.infoos_settings_later)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                InfoOsSettingSection.DISPLAY_BRIGHTNESS -> item {
                    var colorMode by rememberColorMode()
                    CardGroup {
                        formItem(headlineContent = { Text(stringResource(R.string.infoos_settings_appearance)) }) {
                            ConnectedChoiceButtons(
                                options = ColorMode.entries,
                                selected = colorMode,
                                onSelect = { colorMode = it },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ) { mode, _ ->
                                Text(
                                    stringResource(
                                        when (mode) {
                                            ColorMode.SYSTEM -> R.string.setting_page_color_mode_system
                                            ColorMode.LIGHT -> R.string.setting_page_color_mode_light
                                            ColorMode.DARK -> R.string.setting_page_color_mode_dark
                                        }
                                    )
                                )
                            }
                        }
                        switchItem(
                            checked = info.automaticAppearance,
                            onCheckedChange = { value -> updateInfo { it.copy(automaticAppearance = value) } },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_appearance_auto)) },
                            supportingContent = {
                                Text(
                                    "${formatMinutes(
                                        info.lightAppearanceMinutes
                                    )} · ${formatMinutes(info.darkAppearanceMinutes)}"
                                )
                            },
                        )
                        if (info.automaticAppearance) {
                            item(
                                onClick = { showAppearanceScheduleDialog = true },
                                headlineContent = {
                                    Text(
                                        stringResource(R.string.infoos_settings_appearance_schedule)
                                    )
                                },
                                trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                            )
                        }
                        item(
                            onClick = { navigate(InfoOsSettingSection.OPENING_SCENE) },
                            headlineContent = { Text(stringResource(R.string.setting_opening_scene)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navigate(InfoOsSettingSection.FONT) },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_font)) },
                            supportingContent = { Text(stringResource(R.string.infoos_settings_font_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingPreferencesTheme) },
                            headlineContent = { Text(stringResource(R.string.setting_page_preferences_theme)) },
                            supportingContent = { Text(stringResource(R.string.setting_page_preferences_theme_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { navController.navigate(Screen.SettingPreferencesUI) },
                            headlineContent = { Text(stringResource(R.string.setting_page_preferences_ui)) },
                            supportingContent = { Text(stringResource(R.string.setting_page_preferences_ui_desc)) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                    }
                }

                InfoOsSettingSection.OPENING_SCENE -> item {
                    OpeningSceneSettings(
                        prefs = info.opening,
                        enabledModes = info.effectiveModes(),
                        update = { transform ->
                            updateInfo { latest -> latest.copy(opening = transform(latest.opening)) }
                        },
                    )
                }

                InfoOsSettingSection.FONT -> item {
                    FontSettingsContent(
                        displaySetting = settings.displaySetting,
                        boldText = info.boldText,
                        onDisplaySettingChange = { setting ->
                            vm.updateSettings { latest -> latest.copy(displaySetting = setting) }
                        },
                        onBoldTextChange = { value -> updateInfo { it.copy(boldText = value) } },
                    )
                }

                InfoOsSettingSection.HOME_DOCK -> item {
                    CardGroup {
                        formItem(
                            headlineContent = { OsSettingText("模式切换") },
                            supportingContent = { OsSettingText("选择可进入的 InfoSET 模式；至少保留一个") },
                        ) {}
                        switchItem(
                            checked = InfoSetMode.OS in info.effectiveModes(),
                            onCheckedChange = { checked ->
                                updateInfo { it.withModeEnabled(InfoSetMode.OS, checked) }
                            },
                            headlineContent = { OsSettingText("伪操作系统") },
                        )
                        switchItem(
                            checked = InfoSetMode.SOFTWARE in info.effectiveModes(),
                            onCheckedChange = { checked ->
                                updateInfo { it.withModeEnabled(InfoSetMode.SOFTWARE, checked) }
                            },
                            headlineContent = { OsSettingText("软件") },
                        )
                        switchItem(
                            checked = InfoSetMode.GAME in info.effectiveModes(),
                            onCheckedChange = { checked ->
                                updateInfo { it.withModeEnabled(InfoSetMode.GAME, checked) }
                            },
                            headlineContent = { OsSettingText("游戏") },
                        )
                        item(
                            onClick = { showGridDialog = true },
                            headlineContent = {
                                OsSettingText(
                                    stringResource(R.string.infoos_settings_desktop_layout)
                                )
                            },
                            supportingContent = {
                                OsSettingText(
                                    desktopLayoutSummary(info.homeGrid, info.dockVisible)
                                )
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        switchItem(
                            checked = info.layoutLocked,
                            onCheckedChange = { value -> updateInfo { it.copy(layoutLocked = value) } },
                            headlineContent = { OsSettingText(stringResource(R.string.infoos_settings_lock_layout)) },
                        )
                        item(
                            onClick = { navigate(InfoOsSettingSection.DESKTOP_FOLDERS) },
                            headlineContent = {
                                OsSettingText(
                                    stringResource(R.string.infoos_settings_desktop_folders)
                                )
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        switchItem(
                            checked = info.largeAppIcons,
                            onCheckedChange = { value -> updateInfo { it.copy(largeAppIcons = value) } },
                            headlineContent = { OsSettingText(stringResource(R.string.infoos_settings_large_icons)) },
                        )
                        item(
                            onClick = { showPlacementDialog = true },
                            headlineContent = { OsSettingText(stringResource(R.string.infoos_settings_new_apps)) },
                            trailingContent = {
                                OsSettingValue(
                                    stringResource(
                                        if (info.newAppPlacement == NewAppPlacement.DRAWER_ONLY) {
                                            R.string.infoos_settings_drawer_only
                                        } else {
                                            R.string.infoos_settings_home_and_drawer
                                        }
                                    )
                                )
                            },
                        )
                        switchItem(
                            checked = info.dockVisible,
                            onCheckedChange = { value -> updateInfo { it.copy(dockVisible = value) } },
                            headlineContent = { OsSettingText(stringResource(R.string.infoos_settings_show_dock)) },
                            supportingContent = { OsSettingText(stringResource(R.string.dock_extra_row_hint)) },
                        )
                        if (info.dockVisible) {
                            switchItem(
                                checked = info.dockShowsAppDrawer,
                                onCheckedChange = { value -> updateInfo { it.copy(dockShowsAppDrawer = value) } },
                                headlineContent = {
                                    OsSettingText(
                                        stringResource(R.string.infoos_settings_drawer_entry)
                                    )
                                },
                            )
                            switchItem(
                                checked = info.dockShowsSuggestions,
                                onCheckedChange = { value -> updateInfo { it.copy(dockShowsSuggestions = value) } },
                                headlineContent = {
                                    OsSettingText(
                                        stringResource(R.string.infoos_settings_suggestions)
                                    )
                                },
                            )
                            formItem(
                                headlineContent = {
                                    OsSettingText(
                                        stringResource(R.string.infoos_settings_dock_scale)
                                    )
                                },
                                trailingContent = { OsSettingValue("${(info.dockScale * 100).roundToInt()}%") },
                            ) {
                                SetGlassSlider(
                                    value = info.dockScale,
                                    onValueChange = { value -> updateInfo { it.copy(dockScale = value) } },
                                    valueRange = 0.75f..1.25f,
                                )
                            }
                            item(
                                onClick = { showMaterialDialog = true },
                                headlineContent = { OsSettingText(stringResource(R.string.infoos_settings_material)) },
                                trailingContent = {
                                    OsSettingValue(
                                        stringResource(
                                            if (info.dockMaterial == DockMaterial.FROSTED_GLASS) {
                                                R.string.infoos_settings_frosted_glass
                                            } else {
                                                R.string.infoos_settings_liquid_glass
                                            }
                                        )
                                    )
                                },
                            )
                            formItem(
                                headlineContent = {
                                    OsSettingText(
                                        stringResource(R.string.infoos_settings_transparency)
                                    )
                                },
                                trailingContent = { OsSettingValue("${info.dockTransparencyPercent}%") },
                            ) {
                                SetGlassSlider(
                                    value = info.dockTransparencyPercent.toFloat(),
                                    onValueChange = { value ->
                                        updateInfo { it.copy(dockTransparencyPercent = value.roundToInt()) }
                                    },
                                    valueRange = 0f..100f,
                                )
                            }
                            formItem(
                                headlineContent = {
                                    OsSettingText(
                                        stringResource(R.string.infoos_settings_effect_strength)
                                    )
                                },
                                trailingContent = { OsSettingValue("${info.dockEffectStrengthPercent}%") },
                            ) {
                                SetGlassSlider(
                                    value = info.dockEffectStrengthPercent.toFloat(),
                                    onValueChange = { value ->
                                        updateInfo { it.copy(dockEffectStrengthPercent = value.roundToInt()) }
                                    },
                                    valueRange = 0f..100f,
                                )
                            }
                        }
                        switchItem(
                            checked = info.homeBadges,
                            onCheckedChange = { value -> updateInfo { it.copy(homeBadges = value) } },
                            headlineContent = { OsSettingText(stringResource(R.string.infoos_settings_home_badges)) },
                        )
                        switchItem(
                            checked = info.dockBadges,
                            onCheckedChange = { value -> updateInfo { it.copy(dockBadges = value) } },
                            headlineContent = { OsSettingText(stringResource(R.string.infoos_settings_dock_badges)) },
                        )
                    }
                }

                InfoOsSettingSection.DESKTOP_FOLDERS -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Button(onClick = { showNewFolderDialog = true }) {
                            OsSettingText(stringResource(R.string.infoos_settings_new_folder))
                        }
                        if (info.desktopFolders.isEmpty()) {
                            OsSettingText(stringResource(R.string.infoos_settings_no_folders))
                        }
                        info.desktopFolders.forEach { folder ->
                            CardGroup(title = { OsSettingText(folder.name) }) {
                                item(
                                    onClick = {
                                        editingFolderId = folder.id
                                        showFolderCoverDialog = true
                                    },
                                    headlineContent = {
                                        OsSettingText(
                                            stringResource(R.string.infoos_settings_folder_cover_size)
                                        )
                                    },
                                    trailingContent = {
                                        OsSettingValue("${folder.coverSize.columns} × ${folder.coverSize.rows}")
                                    },
                                )
                                item(
                                    onClick = {
                                        editingFolderId = folder.id
                                        showFolderGridDialog = true
                                    },
                                    headlineContent = {
                                        OsSettingText(
                                            stringResource(R.string.infoos_settings_folder_expanded_grid)
                                        )
                                    },
                                    trailingContent = {
                                        OsSettingValue("${folder.expandedGrid.columns} × ${folder.expandedGrid.rows}")
                                    },
                                )
                                listOf("chat", "memory", "mailbox", "habitat", "settings").forEach { appId ->
                                    switchItem(
                                        checked = appId in folder.appIds,
                                        onCheckedChange = { checked ->
                                            updateInfo { current ->
                                                current.copy(desktopFolders = current.desktopFolders.map { candidate ->
                                                    if (candidate.id != folder.id) {
                                                        candidate.copy(appIds = candidate.appIds - appId)
                                                    } else {
                                                        candidate.copy(
                                                            appIds = if (checked) {
                                                                (candidate.appIds + appId).distinct()
                                                            } else {
                                                                candidate.appIds - appId
                                                            }
                                                        )
                                                    }
                                                })
                                            }
                                        },
                                        headlineContent = {
                                            OsSettingText(
                                                stringResource(appId.notificationTitleRes())
                                            )
                                        },
                                    )
                                }
                                item(
                                    onClick = {
                                        updateInfo { current -> deleteDesktopFolder(current, folder.id) }
                                    },
                                    headlineContent = { OsSettingText(stringResource(R.string.delete)) },
                                )
                            }
                        }
                    }
                }

                InfoOsSettingSection.WALLPAPER -> {
                    item {
                        CardGroup(title = { OsSettingText(stringResource(R.string.infoos_settings_add_wallpaper)) }) {
                            item(
                                onClick = {
                                    wallpaperTarget = WallpaperTarget.LOCK
                                    wallpaperPicker.launch(arrayOf("image/*"))
                                },
                                headlineContent = {
                                    OsSettingText(
                                        stringResource(R.string.infoos_settings_lock_wallpaper)
                                    )
                                },
                            )
                            item(
                                onClick = {
                                    wallpaperTarget = WallpaperTarget.HOME
                                    wallpaperPicker.launch(arrayOf("image/*"))
                                },
                                headlineContent = {
                                    OsSettingText(
                                        stringResource(R.string.infoos_settings_home_wallpaper)
                                    )
                                },
                            )
                            item(
                                onClick = {
                                    wallpaperTarget = WallpaperTarget.BOTH
                                    wallpaperPicker.launch(arrayOf("image/*"))
                                },
                                headlineContent = {
                                    OsSettingText(
                                        stringResource(R.string.infoos_settings_both_wallpapers)
                                    )
                                },
                            )
                        }
                    }
                    items(info.wallpapers, key = { it.id }) { wallpaper ->
                        CardGroup {
                            formItem(
                                headlineContent = {
                                    OsSettingText(
                                        if (wallpaper.id == info.activeWallpaperId) {
                                            stringResource(R.string.infoos_settings_current)
                                        } else {
                                            stringResource(R.string.infoos_settings_wallpaper)
                                        }
                                    )
                                }
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(wallpaper.lockUri, wallpaper.homeUri).forEachIndexed { index, uri ->
                                        AsyncImage(
                                            model = uri.ifBlank { null },
                                            contentDescription = null,
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(180.dp)
                                                .clip(MaterialTheme.shapes.large)
                                                .graphicsLayer {
                                                    val lockPreview = index == 0
                                                    scaleX =
                                                        if (lockPreview) wallpaper.lockScale else wallpaper.homeScale
                                                    scaleY = scaleX
                                                    translationX =
                                                        if (lockPreview) wallpaper.lockOffsetX else wallpaper.homeOffsetX
                                                    translationY =
                                                        if (lockPreview) wallpaper.lockOffsetY else wallpaper.homeOffsetY
                                                },
                                            contentScale = ContentScale.Crop,
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (wallpaper.id != info.activeWallpaperId) {
                                        Button(onClick = { updateInfo { it.copy(activeWallpaperId = wallpaper.id) } }) {
                                            OsSettingText(stringResource(R.string.infoos_settings_apply))
                                        }
                                    }
                                    OutlinedButton(onClick = {
                                        customizingWallpaperId =
                                            if (customizingWallpaperId == wallpaper.id) null else wallpaper.id
                                    }) { OsSettingText(stringResource(R.string.infoos_settings_customize)) }
                                    OutlinedButton(onClick = {
                                        updateInfo { current ->
                                            current.copy(
                                                wallpapers = current.wallpapers.filterNot { it.id == wallpaper.id },
                                                activeWallpaperId = current.activeWallpaperId.takeUnless {
                                                    it ==
                                                        wallpaper.id
                                                }.orEmpty(),
                                            )
                                        }
                                    }) { OsSettingText(stringResource(R.string.delete)) }
                                }
                                if (customizingWallpaperId == wallpaper.id) {
                                    WallpaperTransformControls(
                                        wallpaper = wallpaper,
                                        onChange = { changed ->
                                            updateInfo { current ->
                                                current.copy(wallpapers = current.wallpapers.map {
                                                    if (it.id == wallpaper.id) changed else it
                                                })
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                InfoOsSettingSection.NOTIFICATIONS -> item {
                    CardGroup {
                        item(
                            onClick = { navController.navigate(Screen.SettingPreferencesNotification) },
                            headlineContent = { Text(stringResource(R.string.setting_page_preferences_notification)) },
                            supportingContent = {
                                Text(
                                    stringResource(R.string.setting_page_preferences_notification_desc)
                                )
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        listOf("chat", "memory", "habitat", "mailbox", "settings").forEach { appId ->
                            item(
                                onClick = { navigate(InfoOsSettingSection.APP_NOTIFICATION, appId) },
                                headlineContent = { Text(stringResource(appId.notificationTitleRes())) },
                                trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                            )
                        }
                    }
                }

                InfoOsSettingSection.APP_NOTIFICATION -> item {
                    val preference = info.notifications[detail] ?: InfoOsNotificationPreference()
                    fun updatePreference(transform: (InfoOsNotificationPreference) -> InfoOsNotificationPreference) {
                        updateInfo { value ->
                            value.copy(notifications = value.notifications + (detail to transform(preference)))
                        }
                    }
                    CardGroup {
                        switchItem(
                            checked = preference.enabled,
                            onCheckedChange = { value ->
                                updatePreference { it.copy(enabled = value) }
                            },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_allow_notifications)) },
                        )
                        switchItem(
                            checked = preference.lockScreen,
                            enabled = preference.enabled,
                            onCheckedChange = { value -> updatePreference { it.copy(lockScreen = value) } },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_lock_screen)) },
                        )
                        switchItem(
                            checked = preference.floating,
                            enabled = preference.enabled,
                            onCheckedChange = { value -> updatePreference { it.copy(floating = value) } },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_floating)) },
                        )
                        switchItem(
                            checked = preference.badge,
                            enabled = preference.enabled,
                            onCheckedChange = { value -> updatePreference { it.copy(badge = value) } },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_badge)) },
                        )
                        switchItem(
                            checked = preference.showDetails,
                            enabled = preference.enabled,
                            onCheckedChange = { value -> updatePreference { it.copy(showDetails = value) } },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_show_details)) },
                        )
                    }
                }
            }
        }
    }

    if (showPasscodeDialog) {
        AlertDialog(
            onDismissRequest = { showPasscodeDialog = false },
            title = { Text(stringResource(R.string.infoos_settings_enter_password)) },
            text = {
                OutlinedTextField(
                    value = passcode,
                    onValueChange = { value ->
                        passcode = value.filter(Char::isDigit).take(6)
                        passcodeError = false
                    },
                    isError = passcodeError,
                    supportingText = if (passcodeError) {
                        { Text(stringResource(R.string.infoos_settings_password_invalid)) }
                    } else {
                        null
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (passcode.length == 6) {
                        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
                        updateInfo {
                            it.copy(
                                passcodeSalt = Base64.getEncoder().encodeToString(salt),
                                passcodeHash = hashPasscode(passcode, salt),
                                requirePasscode = RequirePasscode.IMMEDIATELY,
                            )
                        }
                        passcode = ""
                        showPasscodeDialog = false
                    } else {
                        passcodeError = true
                    }
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showPasscodeDialog = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showGridDialog) {
        ChoiceDialog(
            title = stringResource(R.string.infoos_settings_desktop_layout),
            osOnly = true,
            options = HomeGrid.entries,
            selected = info.homeGrid,
            label = { "${it.columns} × ${it.dockRows}" },
            onSelect = { updateInfo { current -> current.copy(homeGrid = it) } },
            onDismiss = { showGridDialog = false },
        )
    }
    if (showDisplayNameDialog) {
        AlertDialog(
            onDismissRequest = { showDisplayNameDialog = false },
            title = { Text(stringResource(R.string.infoos_settings_display_name)) },
            text = {
                OutlinedTextField(
                    value = displayNameDraft,
                    onValueChange = { displayNameDraft = it },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = displayNameDraft.isNotBlank(),
                    onClick = {
                        vm.updateSettings { latest ->
                            latest.copy(
                                displaySetting = latest.displaySetting.copy(
                                    userNickname = displayNameDraft.trim()
                                )
                            )
                        }
                        showDisplayNameDialog = false
                    },
                ) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showDisplayNameDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    if (showPlacementDialog) {
        ChoiceDialog(
            title = stringResource(R.string.infoos_settings_new_apps),
            osOnly = true,
            options = NewAppPlacement.entries,
            selected = info.newAppPlacement,
            label = {
                resources.getString(
                    if (it == NewAppPlacement.DRAWER_ONLY) {
                        R.string.infoos_settings_drawer_only
                    } else {
                        R.string.infoos_settings_home_and_drawer
                    }
                )
            },
            onSelect = { updateInfo { current -> current.copy(newAppPlacement = it) } },
            onDismiss = { showPlacementDialog = false },
        )
    }
    if (showMaterialDialog) {
        ChoiceDialog(
            title = stringResource(R.string.infoos_settings_material),
            osOnly = true,
            options = DockMaterial.entries,
            selected = info.dockMaterial,
            label = {
                resources.getString(
                    if (it == DockMaterial.FROSTED_GLASS) {
                        R.string.infoos_settings_frosted_glass
                    } else {
                        R.string.infoos_settings_liquid_glass
                    }
                )
            },
            onSelect = { updateInfo { current -> current.copy(dockMaterial = it) } },
            onDismiss = { showMaterialDialog = false },
        )
    }
    if (showUpdateModeDialog) {
        ChoiceDialog(
            title = stringResource(R.string.infoos_settings_automatic_updates),
            options = AutomaticUpdates.entries,
            selected = info.automaticUpdates,
            label = {
                resources.getString(
                    if (it == AutomaticUpdates.WIFI_ONLY) {
                        R.string.infoos_settings_wifi_auto
                    } else {
                        R.string.infoos_settings_manual_update
                    }
                )
            },
            onSelect = { updateInfo { current -> current.copy(automaticUpdates = it) } },
            onDismiss = { showUpdateModeDialog = false },
        )
    }
    if (showRequireDialog) {
        AlertDialog(
            onDismissRequest = { showRequireDialog = false },
            title = { Text(stringResource(R.string.infoos_settings_require_password)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = info.requirePasscode == RequirePasscode.IMMEDIATELY,
                            onClick = { updateInfo { it.copy(requirePasscode = RequirePasscode.IMMEDIATELY) } },
                        )
                        Text(stringResource(R.string.infoos_settings_immediately))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = info.requirePasscode == RequirePasscode.AFTER_MINUTES,
                            onClick = { updateInfo { it.copy(requirePasscode = RequirePasscode.AFTER_MINUTES) } },
                        )
                        OutlinedTextField(
                            value = customMinutes,
                            onValueChange = { customMinutes = it.filter(Char::isDigit).take(4) },
                            label = { Text(stringResource(R.string.infoos_settings_minutes)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    updateInfo {
                        it.copy(requirePasscodeAfterMinutes = customMinutes.toIntOrNull()?.coerceAtLeast(1) ?: 5)
                    }
                    showRequireDialog = false
                }) { Text(stringResource(R.string.confirm)) }
            },
        )
    }
    if (showFolderCoverDialog) {
        val folder = info.desktopFolders.find { it.id == editingFolderId }
        ChoiceDialog(
            title = stringResource(R.string.infoos_settings_folder_cover_size),
            osOnly = true,
            options = FolderCoverSize.entries,
            selected = folder?.coverSize ?: FolderCoverSize.ONE_BY_ONE,
            label = { "${it.columns} × ${it.rows}" },
            onSelect = { selected ->
                updateInfo { current ->
                    current.copy(desktopFolders = current.desktopFolders.map {
                        if (it.id == editingFolderId) it.copy(coverSize = selected) else it
                    })
                }
            },
            onDismiss = { showFolderCoverDialog = false },
        )
    }
    if (showFolderGridDialog) {
        val folder = info.desktopFolders.find { it.id == editingFolderId }
        ChoiceDialog(
            title = stringResource(R.string.infoos_settings_folder_expanded_grid),
            osOnly = true,
            options = FolderGrid.entries,
            selected = folder?.expandedGrid ?: FolderGrid.THREE_BY_THREE,
            label = { "${it.columns} × ${it.rows}" },
            onSelect = { selected ->
                updateInfo { current ->
                    current.copy(desktopFolders = current.desktopFolders.map {
                        if (it.id == editingFolderId) it.copy(expandedGrid = selected) else it
                    })
                }
            },
            onDismiss = { showFolderGridDialog = false },
        )
    }
    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(stringResource(R.string.infoos_settings_new_folder)) },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it.take(24) },
                    label = { Text(stringResource(R.string.infoos_settings_folder_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = folderName.isNotBlank(),
                    onClick = {
                        updateInfo {
                            it.copy(
                                desktopFolders = it.desktopFolders + InfoOsDesktopFolder(
                                    id = UUID.randomUUID().toString(),
                                    name = folderName.trim(),
                                )
                            )
                        }
                        folderName = ""
                        showNewFolderDialog = false
                    },
                ) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    if (showAppearanceScheduleDialog) {
        AlertDialog(
            onDismissRequest = { showAppearanceScheduleDialog = false },
            title = { Text(stringResource(R.string.infoos_settings_appearance_schedule)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = lightTime,
                        onValueChange = { lightTime = it.take(5) },
                        label = { Text(stringResource(R.string.infoos_settings_light_time)) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = darkTime,
                        onValueChange = { darkTime = it.take(5) },
                        label = { Text(stringResource(R.string.infoos_settings_dark_time)) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val light = parseMinutes(lightTime)
                    val dark = parseMinutes(darkTime)
                    if (light != null && dark != null) {
                        updateInfo { it.copy(lightAppearanceMinutes = light, darkAppearanceMinutes = dark) }
                        showAppearanceScheduleDialog = false
                    }
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showAppearanceScheduleDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun WallpaperTransformControls(
    wallpaper: InfoOsWallpaper,
    onChange: (InfoOsWallpaper) -> Unit,
) {
    OsSettingText(stringResource(R.string.infoos_settings_lock_screen), style = MaterialTheme.typography.titleSmall)
    TransformSlider(stringResource(R.string.infoos_settings_scale), wallpaper.lockScale, 1f..2.5f) {
        onChange(wallpaper.copy(lockScale = it))
    }
    TransformSlider(stringResource(R.string.infoos_settings_horizontal_position), wallpaper.lockOffsetX, -300f..300f) {
        onChange(wallpaper.copy(lockOffsetX = it))
    }
    TransformSlider(stringResource(R.string.infoos_settings_vertical_position), wallpaper.lockOffsetY, -300f..300f) {
        onChange(wallpaper.copy(lockOffsetY = it))
    }
    OsSettingText(stringResource(R.string.infoos_settings_home_screen), style = MaterialTheme.typography.titleSmall)
    TransformSlider(stringResource(R.string.infoos_settings_scale), wallpaper.homeScale, 1f..2.5f) {
        onChange(wallpaper.copy(homeScale = it))
    }
    TransformSlider(stringResource(R.string.infoos_settings_horizontal_position), wallpaper.homeOffsetX, -300f..300f) {
        onChange(wallpaper.copy(homeOffsetX = it))
    }
    TransformSlider(stringResource(R.string.infoos_settings_vertical_position), wallpaper.homeOffsetY, -300f..300f) {
        onChange(wallpaper.copy(homeOffsetY = it))
    }
}

@Composable
private fun TransformSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    OsSettingText(label, style = MaterialTheme.typography.bodySmall)
    SetGlassSlider(value = value, onValueChange = onChange, valueRange = range)
}

@Composable
private fun <T> ChoiceDialog(
    osOnly: Boolean = false,
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { OsSettingText(title, osOnly) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = option == selected,
                            role = Role.RadioButton,
                            onClick = {
                                onSelect(option)
                                onDismiss()
                            },
                        ).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = option == selected,
                            onClick = null,
                        )
                        OsSettingText(label(option), osOnly)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private fun InfoOsSettingSection.titleRes(detail: String): Int = when (this) {
    InfoOsSettingSection.ACCOUNT -> R.string.infoos_settings_account
    InfoOsSettingSection.PERSONAL_INFO -> R.string.infoos_settings_personal_info
    InfoOsSettingSection.LOGIN_SECURITY -> R.string.infoos_settings_login_security
    InfoOsSettingSection.GENERAL -> R.string.infoos_settings_general
    InfoOsSettingSection.DATA_MANAGEMENT -> R.string.infoset_data_management
    InfoOsSettingSection.SOFTWARE_UPDATE -> R.string.infoos_settings_software_update
    InfoOsSettingSection.AIRE_INTELLIGENCE -> R.string.infoos_settings_aire_intelligence
    InfoOsSettingSection.APPS_SERVICES -> R.string.infoos_settings_apps_services
    InfoOsSettingSection.DISPLAY_BRIGHTNESS -> R.string.infoos_settings_display_brightness
    InfoOsSettingSection.OPENING_SCENE -> R.string.setting_opening_scene
    InfoOsSettingSection.FONT -> R.string.infoos_settings_font
    InfoOsSettingSection.HOME_DOCK -> R.string.infoos_settings_home_dock
    InfoOsSettingSection.DESKTOP_FOLDERS -> R.string.infoos_settings_desktop_folders
    InfoOsSettingSection.WALLPAPER -> R.string.infoos_settings_wallpaper
    InfoOsSettingSection.NOTIFICATIONS -> R.string.infoos_settings_notifications
    InfoOsSettingSection.APP_NOTIFICATION -> detail.notificationTitleRes()
}

private fun String.notificationTitleRes(): Int = when (this) {
    "memory" -> R.string.infoset_desktop_memory
    "habitat" -> R.string.infoset_desktop_habitat
    "mailbox" -> R.string.infoos_settings_mailbox
    "settings" -> R.string.infoos_settings_settings_app
    else -> R.string.infoos_settings_chat
}

internal fun hashPasscode(passcode: String, salt: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(salt)
    return Base64.getEncoder().encodeToString(digest.digest(passcode.toByteArray()))
}

internal fun formatMinutes(value: Int): String = "%02d:%02d".format(value / 60, value % 60)

internal fun desktopLayoutSummary(grid: HomeGrid, dockVisible: Boolean): String =
    if (dockVisible) {
        "${grid.columns} × ${grid.homeRows(true)}"
    } else {
        "${grid.columns} × (${grid.dockRows} + 1)"
    }

internal fun orderPastAvatars(
    files: List<ManagedFileEntity>,
    currentUrl: String?,
    resolveUrl: (ManagedFileEntity) -> String,
): List<ManagedFileEntity> = files
    .filterNot { currentUrl != null && resolveUrl(it) == currentUrl }
    .sortedWith(compareByDescending<ManagedFileEntity> { it.updatedAt }.thenByDescending { it.id })

internal fun parseMinutes(value: String): Int? {
    val parts = value.split(':')
    val hour = parts.getOrNull(0)?.toIntOrNull() ?: return null
    val minute = parts.getOrNull(1)?.toIntOrNull() ?: return null
    if (parts.size != 2 || hour !in 0..23 || minute !in 0..59) return null
    return hour * 60 + minute
}

@Composable
internal fun OsSettingText(text: String, osOnly: Boolean = true, style: TextStyle = LocalTextStyle.current) {
    val software = me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface.current
    Text(text, modifier = Modifier.alpha(if (osOnly && software) .7f else 1f), style = style)
}

@Composable
private fun OsSettingValue(text: String) {
    CardGroupValue(text, textAlpha = if (me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface.current) .7f else 1f)
}
