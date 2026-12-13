package me.rerere.rikkahub.ui.pages.setting

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Bookshelf01
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Clapping01
import me.rerere.hugeicons.stroke.Database02
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.GlobalSearch
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.ImageUpload
import me.rerere.hugeicons.stroke.Internet
import me.rerere.hugeicons.stroke.LookTop
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.hugeicons.stroke.Megaphone01
import me.rerere.hugeicons.stroke.Package
import me.rerere.hugeicons.stroke.Rocket01
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.ServerStack01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Share04
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.isNotConfigured
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.permission.LocalNetworkPermissionCard
import me.rerere.rikkahub.ui.components.ui.permission.NotificationPermissionCard
import me.rerere.rikkahub.ui.components.ui.permission.rememberLocalNetworkPermissionState
import me.rerere.rikkahub.ui.components.ui.permission.rememberNotificationPermissionState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SettingPage(vm: SettingVM = koinViewModel()) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navController = LocalNavController.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val filesManager: FilesManager = koinInject()
    val localNetworkPermission = rememberLocalNetworkPermissionState()
    val notificationPermission = rememberNotificationPermissionState()
    var searchQuery by remember { mutableStateOf("") }
    val context = LocalContext.current
    var searchActive by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    var recentSearchIds by remember {
        mutableStateOf(
            context.readStringPreference(SETTING_RECENT_SEARCH_PREF)
                .orEmpty()
                .split('|')
                .filter(String::isNotBlank)
                .take(6)
        )
    }
    val recentSearchEntries = recentSearchIds.mapNotNull(SettingCatalog::recentEntry).distinctBy { it.id }
    val searchResults = SettingCatalog.search(searchQuery) { context.getString(it) }

    val owner = settings.assistantId.toString()
    fun open(entry: SettingSearchEntry) {
        recentSearchIds = (listOf(entry.id) + recentSearchIds.filterNot { it == entry.id }).take(6)
        context.writeStringPreference(SETTING_RECENT_SEARCH_PREF, recentSearchIds.joinToString("|"))
        val destination = entry.destination
        searchActive = false
        searchQuery = ""
        if (destination != SettingDestination.ROOT) {
            navController.navigate(destination.screen(owner))
        }
    }

    LaunchedEffect(searchActive) {
        if (searchActive) searchFocusRequester.requestFocus()
    }
    BackHandler(enabled = searchActive) {
        searchQuery = ""
        searchActive = false
    }

    val paper = LocalSoftwareSurface.current
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (LocalSoftwareSurface.current) {
                            GlyphIcon(
                                Glyph.Core,
                                MaterialTheme.colorScheme.primary,
                                size = 24.dp
                            )
                        }
                        Text(text = stringResource(R.string.settings))
                    }
                },
                navigationIcon = {
                    BackButton()
                },
                actions = {
                    IconButton(onClick = {
                        if (searchActive) searchQuery = ""
                        searchActive = !searchActive
                    }) {
                        Icon(
                            if (searchActive) HugeIcons.Cancel01 else HugeIcons.Search01,
                            contentDescription = stringResource(
                                if (searchActive) R.string.cancel else R.string.setting_search_placeholder
                            ),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors
            )
        },
        modifier = Modifier.testTag("settings.root").nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = if (paper) 22.dp else 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (searchActive) {
                stickyHeader("settingsSearch") {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(searchFocusRequester)
                            .onFocusChanged { state ->
                                if (state.isFocused) {
                                    scrollBehavior.state.heightOffset = scrollBehavior.state.heightOffsetLimit
                                }
                            },
                        placeholder = { Text(stringResource(R.string.setting_search_placeholder)) },
                        leadingIcon = { Icon(HugeIcons.Search01, contentDescription = null) },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        HugeIcons.Cancel01,
                                        contentDescription = stringResource(R.string.setting_search_clear),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        shape = if (paper) MaterialTheme.shapes.small else MaterialTheme.shapes.extraLarge,
                    )
                }
            }

            if (searchActive && searchQuery.isBlank() && recentSearchEntries.isNotEmpty()) {
                item("settingsRecentSearches") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "最近搜索",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            recentSearchEntries.forEach { entry ->
                                AssistChip(
                                    onClick = { open(entry) },
                                    label = { OsSettingText(stringResource(entry.titleRes), entry.osOnly) },
                                )
                            }
                        }
                    }
                }
            }

            if (searchQuery.isNotBlank()) {
                if (searchResults.isEmpty()) {
                    item("settingsSearchEmpty") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.setting_search_no_results),
                                modifier = Modifier.padding(24.dp),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                } else {
                    items(searchResults, key = { "settingSearch:${it.id}" }) { result ->
                        Surface(
                            onClick = { open(result) },
                            modifier = Modifier.fillMaxWidth().testTag("settings.result.${result.id}"),
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            ListItem(
                                headlineContent = { OsSettingText(stringResource(result.titleRes), result.osOnly) },
                                supportingContent = {
                                    OsSettingText(result.breadcrumbRes.joinToString(" › ") {
                                        context.getString(it)
                                    }, result.osOnly)
                                },
                                leadingContent = { CardGroupIcon(HugeIcons.Search01) },
                                trailingContent = {
                                    Icon(HugeIcons.ArrowRight01, contentDescription = null)
                                },
                                colors = androidx.compose.material3.ListItemDefaults.colors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                ),
                            )
                        }
                    }
                }
            }

            if (searchQuery.isBlank()) {
                if (settings.isNotConfigured()) {
                    item {
                        ProviderConfigWarningCard(
                            onClick = { navController.navigate(Screen.QuickStart) }
                        )
                    }
                }

                if (localNetworkPermission?.allRequiredPermissionsGranted == false) {
                    item("localNetworkPermission") {
                        LocalNetworkPermissionCard(permissionState = localNetworkPermission)
                    }
                }

                if (notificationPermission?.allRequiredPermissionsGranted == false) {
                    item("notificationPermission") {
                        NotificationPermissionCard(permissionState = notificationPermission)
                    }
                }

                item("accountSettings") {
                    val containerColor = MaterialTheme.colorScheme.primaryContainer
                    val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    CardGroup {
                        item(
                            onClick = {
                                navController.navigate(
                                    Screen.InfoOsSetting(InfoOsSettingSection.ACCOUNT.name)
                                )
                            },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.LookTop,
                                    containerColor = containerColor,
                                    contentColor = contentColor
                                )
                            },
                            supportingContent = { Text(stringResource(R.string.infoos_settings_local_profile)) },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_account)) },
                        )
                    }
                }

                item("infoOsSystemSettings") {
                    val containerColor = MaterialTheme.colorScheme.secondaryContainer
                    val contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    CardGroup {
                        item(
                            onClick = {
                                navController.navigate(
                                    Screen.InfoOsSetting(InfoOsSettingSection.GENERAL.name)
                                )
                            },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.Settings03,
                                    containerColor = containerColor,
                                    contentColor = contentColor
                                )
                            },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_general)) },
                        )
                        item(
                            onClick = {
                                navController.navigate(
                                    Screen.InfoOsSetting(InfoOsSettingSection.AIRE_INTELLIGENCE.name)
                                )
                            },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.AiMagic,
                                    containerColor = containerColor,
                                    contentColor = contentColor
                                )
                            },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_aire_intelligence)) },
                        )
                        item(
                            onClick = {
                                navController.navigate(
                                    Screen.InfoOsSetting(InfoOsSettingSection.APPS_SERVICES.name)
                                )
                            },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.Package,
                                    containerColor = containerColor,
                                    contentColor = contentColor
                                )
                            },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_apps_services)) },
                        )
                        item(
                            onClick = {
                                navController.navigate(
                                    Screen.InfoOsSetting(InfoOsSettingSection.DISPLAY_BRIGHTNESS.name)
                                )
                            },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.Image02,
                                    containerColor = containerColor,
                                    contentColor = contentColor
                                )
                            },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_display_brightness)) },
                        )
                        item(
                            onClick = {
                                navController.navigate(
                                    Screen.InfoOsSetting(InfoOsSettingSection.NOTIFICATIONS.name)
                                )
                            },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.Megaphone01,
                                    containerColor = containerColor,
                                    contentColor = contentColor
                                )
                            },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_notifications)) },
                        )
                        item(
                            onClick = {
                                navController.navigate(
                                    Screen.InfoOsSetting(InfoOsSettingSection.HOME_DOCK.name)
                                )
                            },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.Package,
                                    containerColor = containerColor,
                                    contentColor = contentColor
                                )
                            },
                            headlineContent = { OsSettingText(stringResource(R.string.infoos_settings_home_dock)) },
                        )
                        item(
                            onClick = {
                                navController.navigate(
                                    Screen.InfoOsSetting(InfoOsSettingSection.WALLPAPER.name)
                                )
                            },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.ImageUpload,
                                    containerColor = containerColor,
                                    contentColor = contentColor
                                )
                            },
                            headlineContent = { OsSettingText(stringResource(R.string.infoos_settings_wallpaper)) },
                        )
                        item(
                            onClick = {
                                navController.navigate(
                                    Screen.InfoOsSetting(InfoOsSettingSection.LOGIN_SECURITY.name)
                                )
                            },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.Brain02,
                                    containerColor = containerColor,
                                    contentColor = contentColor
                                )
                            },
                            headlineContent = { Text(stringResource(R.string.infoos_settings_password_fingerprint)) },
                        )
                    }
                }

                if (SHOW_LEGACY_SETTINGS_GROUPS) {
                    item("appearanceSettings") {
                        val containerColor = MaterialTheme.colorScheme.primaryContainer
                        val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        CardGroup(
                            title = { Text(stringResource(R.string.setting_group_chat_and_interface)) },
                        ) {
                            item(
                                onClick = { navController.navigate(Screen.SettingPreferences) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Settings03,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_preferences_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_preferences)) },
                            )
                        }
                    }

                    item("modelServices") {
                        val containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        val contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        CardGroup(
                            title = { Text(stringResource(R.string.setting_group_intelligence_and_models)) },
                        ) {
                            item(
                                onClick = { navController.navigate(Screen.Assistant) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.LookTop,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_assistant_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_assistant)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.SettingModels) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.AiMagic,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_default_model_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_default_model)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.SettingProvider) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Brain02,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_providers_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_providers)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.SettingSearch) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.GlobalSearch,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_search_service_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_search_service)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.SettingSpeech) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Megaphone01,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_tts_service_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_tts_service)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.SettingMedia) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Image02,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_media_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_media)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.Extensions) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Package,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_extensions_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_extensions)) },
                            )
                        }
                    }

                    item("connectionsSettings") {
                        val containerColor = MaterialTheme.colorScheme.primaryContainer
                        val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        CardGroup(
                            title = { Text(stringResource(R.string.setting_group_connections_and_services)) },
                        ) {
                            item(
                                onClick = { navController.navigate(Screen.SettingPreferencesNetwork) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Internet,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        stringResource(R.string.setting_page_preferences_network_desc)
                                    )
                                },
                                headlineContent = { Text(stringResource(R.string.setting_page_preferences_network)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.SettingMcp) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.McpServer,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_mcp_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_mcp)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.SettingWeb) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.ServerStack01,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_web_server_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_web_server)) },
                            )
                        }
                    }

                    item("dataSettings") {
                        val storageState by produceState(-1 to 0L) {
                            value = filesManager.countChatFiles()
                        }
                        val containerColor = MaterialTheme.colorScheme.secondaryContainer
                        val contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        CardGroup(
                            title = { Text(stringResource(R.string.setting_group_data_and_storage)) },
                        ) {
                            item(
                                onClick = { navController.navigate(Screen.Backup) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Database02,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_data_backup_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_data_backup)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.SettingFiles) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.ImageUpload,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = {
                                    if (storageState.first == -1) {
                                        Text(stringResource(R.string.calculating))
                                    } else {
                                        Text(
                                            stringResource(
                                                R.string.setting_page_chat_storage_desc,
                                                storageState.first,
                                                storageState.second / 1024 / 1024.0
                                            )
                                        )
                                    }
                                },
                                headlineContent = { Text(stringResource(R.string.setting_page_chat_storage)) },
                            )
                        }
                    }

                    item("aboutSettings") {
                        val shareText = stringResource(R.string.setting_page_share_text)
                        val share = stringResource(R.string.setting_page_share)
                        val noShareApp = stringResource(R.string.setting_page_no_share_app)
                        val containerColor = MaterialTheme.colorScheme.primaryContainer
                        val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        CardGroup(
                            title = { Text(stringResource(R.string.setting_group_about_and_support)) },
                        ) {
                            item(
                                onClick = { navController.navigate(Screen.SettingAbout) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Clapping01,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_about_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_about)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.QuickStart) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Rocket01,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_quick_start_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_quick_start)) },
                            )
                            item(
                                onClick = { navController.navigate(Screen.Log) },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Bookshelf01,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_request_logs_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_request_logs)) },
                            )
                            item(
                                onClick = {
                                    val intent = Intent(Intent.ACTION_SEND)
                                    intent.type = "text/plain"
                                    intent.putExtra(Intent.EXTRA_TEXT, shareText)
                                    try {
                                        context.startActivity(Intent.createChooser(intent, share))
                                    } catch (e: ActivityNotFoundException) {
                                        Toast.makeText(context, noShareApp, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                leadingContent = {
                                    CardGroupIcon(
                                        HugeIcons.Share04,
                                        containerColor = containerColor,
                                        contentColor = contentColor
                                    )
                                },
                                supportingContent = { Text(stringResource(R.string.setting_page_share_desc)) },
                                headlineContent = { Text(stringResource(R.string.setting_page_share)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val SHOW_LEGACY_SETTINGS_GROUPS = false
private const val SETTING_RECENT_SEARCH_PREF = "settings.recentSearchEntries"

private fun SettingDestination.screen(owner: String): Screen = when (this) {
    SettingDestination.ROOT -> Screen.Setting
    SettingDestination.ACCOUNT -> Screen.InfoOsSetting(InfoOsSettingSection.ACCOUNT.name)
    SettingDestination.PERSONAL_INFO -> Screen.InfoOsSetting(InfoOsSettingSection.PERSONAL_INFO.name)
    SettingDestination.LOGIN_SECURITY -> Screen.InfoOsSetting(InfoOsSettingSection.LOGIN_SECURITY.name)
    SettingDestination.INFOOS_GENERAL -> Screen.InfoOsSetting(InfoOsSettingSection.GENERAL.name)
    SettingDestination.SOFTWARE_UPDATE -> Screen.InfoOsSetting(InfoOsSettingSection.SOFTWARE_UPDATE.name)
    SettingDestination.AIRE_INTELLIGENCE -> Screen.InfoOsSetting(InfoOsSettingSection.AIRE_INTELLIGENCE.name)
    SettingDestination.DADDY_HOME -> Screen.DaddyHome
    SettingDestination.ACTIVITY_JOURNAL -> Screen.Habitat
    SettingDestination.AUTONOMOUS_ACTIVITY -> Screen.AutonomousActivity
    SettingDestination.CONTEXT_WORKBENCH -> Screen.ContextWorkbench
    SettingDestination.APPS_SERVICES -> Screen.InfoOsSetting(InfoOsSettingSection.APPS_SERVICES.name)
    SettingDestination.DISPLAY_BRIGHTNESS -> Screen.InfoOsSetting(InfoOsSettingSection.DISPLAY_BRIGHTNESS.name)
    SettingDestination.OPENING_SCENE -> Screen.InfoOsSetting(InfoOsSettingSection.OPENING_SCENE.name)
    SettingDestination.FONT -> Screen.InfoOsSetting(InfoOsSettingSection.FONT.name)
    SettingDestination.HOME_DOCK -> Screen.InfoOsSetting(InfoOsSettingSection.HOME_DOCK.name)
    SettingDestination.DESKTOP_FOLDERS -> Screen.InfoOsSetting(InfoOsSettingSection.DESKTOP_FOLDERS.name)
    SettingDestination.WALLPAPER -> Screen.InfoOsSetting(InfoOsSettingSection.WALLPAPER.name)
    SettingDestination.INFOOS_NOTIFICATIONS -> Screen.InfoOsSetting(InfoOsSettingSection.NOTIFICATIONS.name)
    SettingDestination.CHAT_NOTIFICATIONS -> Screen.InfoOsSetting(
        InfoOsSettingSection.APP_NOTIFICATION.name,
        "chat"
    )
    SettingDestination.MAILBOX_NOTIFICATIONS -> Screen.InfoOsSetting(
        InfoOsSettingSection.APP_NOTIFICATION.name,
        "mailbox"
    )
    SettingDestination.MAILBOX_SETTINGS -> Screen.MailboxSettings()
    SettingDestination.SETTINGS_NOTIFICATIONS -> Screen.InfoOsSetting(
        InfoOsSettingSection.APP_NOTIFICATION.name,
        "settings"
    )
    SettingDestination.THEME -> Screen.SettingPreferencesTheme
    SettingDestination.NOTIFICATIONS -> Screen.SettingPreferencesNotification
    SettingDestination.GENERAL -> Screen.SettingPreferencesGeneral
    SettingDestination.MEMORY -> Screen.AssistantMemory(owner, management = true)
    SettingDestination.INTERFACE -> Screen.SettingPreferencesUI
    SettingDestination.NETWORK -> Screen.SettingPreferencesNetwork
    SettingDestination.ASSISTANTS -> Screen.Assistant
    SettingDestination.EXTENSIONS -> Screen.Extensions
    SettingDestination.MODE_INJECTIONS -> Screen.Prompts
    SettingDestination.MODELS -> Screen.SettingModels
    SettingDestination.MODEL_ROUTING -> Screen.SettingModelRouting
    SettingDestination.PROVIDERS -> Screen.SettingProvider
    SettingDestination.SEARCH_SERVICE -> Screen.SettingSearch
    SettingDestination.SPEECH -> Screen.SettingSpeech
    SettingDestination.MEDIA -> Screen.SettingMedia
    SettingDestination.MCP -> Screen.SettingMcp
    SettingDestination.WEB_SERVER -> Screen.SettingWeb
    SettingDestination.CROSS_APP_OPERATIONS -> Screen.CrossAppOperations
    SettingDestination.BACKUP -> Screen.Backup
    SettingDestination.STORAGE -> Screen.SettingFiles
    SettingDestination.ABOUT -> Screen.SettingAbout
    SettingDestination.QUICK_START -> Screen.QuickStart
    SettingDestination.REQUEST_LOGS -> Screen.Log
}

@Composable
private fun ProviderConfigWarningCard(onClick: () -> Unit) {
    if (LocalSoftwareSurface.current) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(stringResource(R.string.setting_page_config_api_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.setting_page_config_api_desc), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onClick, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.setting_page_config))
            }
        }
        return
    }
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .background(MaterialTheme.colorScheme.error, MaterialShapes.Cookie9Sided.toShape()),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = HugeIcons.Alert01,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = MaterialTheme.colorScheme.onError,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.setting_page_config_api_title),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )
                    Text(
                        text = stringResource(R.string.setting_page_config_api_desc),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Button(
                onClick = onClick,
                modifier = Modifier.align(Alignment.End),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.setting_page_config))
            }
        }
    }
}
