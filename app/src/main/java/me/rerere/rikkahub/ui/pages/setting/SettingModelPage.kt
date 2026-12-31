package me.rerere.rikkahub.ui.pages.setting

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import me.rerere.rikkahub.ui.pages.software.dockPowerLimited
import me.rerere.rikkahub.ui.pages.software.pageTravel
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.saveTaskOrder
import me.rerere.rikkahub.data.datastore.withoutOperationModelPool
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.supportedReasoningLevels
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiBrain01
import me.rerere.hugeicons.stroke.AiEditing
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.EffortRange
import me.rerere.rikkahub.data.datastore.localTaskModelProfile
import me.rerere.rikkahub.data.datastore.taskModelProfile
import me.rerere.rikkahub.data.datastore.withTaskProfilePool
import me.rerere.rikkahub.data.datastore.withTaskProfileEffort
import androidx.compose.runtime.remember
import androidx.compose.material3.TextButton
import kotlin.uuid.Uuid
import me.rerere.rikkahub.ui.components.ai.ModelField
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.ModelListState
import me.rerere.rikkahub.ui.components.ai.ReasoningButton
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.CardGroupScope
import me.rerere.rikkahub.ui.components.ui.PagerTab
import me.rerere.rikkahub.ui.components.ui.PagerTabs
import me.rerere.rikkahub.ui.theme.CustomColors
import org.koin.androidx.compose.koinViewModel

private enum class ModelSettingTab(
    override val icon: ImageVector,
    @param:StringRes private val labelRes: Int,
) : PagerTab {
    ROUTING(HugeIcons.AiBrain01, R.string.setting_model_routing_title),
    PROMPT(HugeIcons.AiEditing, R.string.setting_model_page_tab_prompt);

    override val label: String
        @Composable get() = if (this == ROUTING) "模型配置" else stringResource(labelRes)
}

@Composable
fun SettingModelPage(vm: SettingVM = koinViewModel(), routing: Boolean = false) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pagerState = rememberPagerState(initialPage = if (routing) ModelSettingTab.ROUTING.ordinal else 0) { ModelSettingTab.entries.size }

    var editing by rememberSaveable { mutableStateOf<ModelOperation?>(null) }
    val routingList = rememberLazyListState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val still = systemReducedMotion() || dockPowerLimited()
    BackHandler(enabled = editing != null) { editing = null }
    AnimatedContent(
        targetState = editing,
        transitionSpec = { pageTravel(back = targetState == null, rtl = rtl, still = still) },
        label = "选择模型",
    ) { operation ->
        if (operation != null) {
            ModelSelectionPage(
                operation = operation,
                settings = settings,
                onDismiss = { editing = null },
                onReset = {
                    vm.updateSettings { it.withoutOperationModelPool(operation) }
                    editing = null
                },
                onSave = { order ->
                    vm.updateSettings { it.saveTaskOrder(operation, order) }
                    editing = null
                },
            )
            return@AnimatedContent
        }
        Scaffold(
            containerColor = CustomColors.topBarColors.containerColor,
            topBar = {
                LargeFlexibleTopAppBar(
                    title = { Text("模型与提示词") },
                    navigationIcon = { BackButton() },
                    actions = { me.rerere.rikkahub.ui.components.ai.SubscriptionUsageButton(settings.providers) },
                    scrollBehavior = scrollBehavior,
                    colors = CustomColors.topBarColors,
                )
            },
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
            ) {
                PagerTabs(
                    pagerState = pagerState,
                    tabs = ModelSettingTab.entries,
                    modifier = Modifier.padding(bottom = 4.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                )

                // 导航条的位置留在列表的内边距里，内容可以滚到它下面
                val contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 8.dp,
                    end = 16.dp,
                    bottom = innerPadding.calculateBottomPadding() + 16.dp,
                )
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) { page ->
                    when (ModelSettingTab.entries[page]) {
                        ModelSettingTab.ROUTING -> RoutingSettings(settings, vm, contentPadding, routingList) { editing = it }
                        ModelSettingTab.PROMPT -> PromptSettingsPage(
                            settings = settings,
                            vm = vm,
                            contentPadding = contentPadding,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun FastModelDefaults(settings: Settings, vm: SettingVM, owner: Uuid? = null) {
    val profile = settings.taskModelProfile(owner, TaskModelKey.FAST_DEFAULT)
    val selected = profile?.pool?.allowedCandidates?.firstOrNull()?.modelId ?: settings.fastModelId
    val fastModel = rememberModelListState(modelId = selected, providers = settings.providers, type = ModelType.CHAT)
    val containerColor = MaterialTheme.colorScheme.tertiaryContainer
    val contentColor = MaterialTheme.colorScheme.onTertiaryContainer
    var effortOpen by remember(owner) { mutableStateOf(false) }
    CardGroup {
        item(
            onClick = { fastModel.open() },
            leadingContent = { CardGroupIcon(HugeIcons.Zap, containerColor = containerColor, contentColor = contentColor) },
            headlineContent = { Text(stringResource(R.string.setting_model_page_fast_model)) },
            supportingContent = {
                Text(fastModel.currentModel?.let { it.displayName.ifBlank { it.modelId } } ?: "未选择",
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            },
            trailingContent = {
                TextButton({ effortOpen = true }) {
                    Text(profile?.effort?.labelText() ?: "思考 · 跟随", maxLines = 1)
                }
            },
        )
    }
    ModelListSheet(state = fastModel) { model ->
        vm.updateSettings { latest ->
            val provider = latest.providers.firstOrNull { p -> p.models.any { it.id == model.id } }
                ?: return@updateSettings latest
            val base = if (owner == null) latest.copy(fastModelId = model.id) else latest
            base.withTaskProfilePool(owner, TaskModelKey.FAST_DEFAULT, listOf(ModelCandidateRef(provider.id, model.id)))
        }
    }
    if (effortOpen) EffortDialog(ModelOperation.TITLE, settings.localTaskModelProfile(owner, TaskModelKey.FAST_DEFAULT).effort,
        { effortOpen = false }, title = "快速模型") { range ->
        vm.updateSettings { latest ->
            val base = if (owner == null && range != null && range.min == range.max)
                latest.copy(fastModelReasoningLevel = range.min) else latest
            base.withTaskProfileEffort(owner, TaskModelKey.FAST_DEFAULT, range)
        }
        effortOpen = false
    }
}

// 一项默认模型：图标、用途说明，下面是显示当前模型的选择按钮
private fun CardGroupScope.modelItem(
    icon: ImageVector,
    @StringRes title: Int,
    @StringRes description: Int,
    state: ModelListState,
    iconContainerColor: Color,
    iconContentColor: Color,
    @StringRes placeholder: Int = R.string.model_list_select_model,
    onClear: (() -> Unit)? = null,
) = formItem(
    headlineContent = { Text(stringResource(title)) },
    supportingContent = { Text(stringResource(description)) },
    leadingContent = {
        CardGroupIcon(icon, containerColor = iconContainerColor, contentColor = iconContentColor)
    },
) {
    ModelField(
        model = state.currentModel,
        onClick = { state.open() },
        placeholder = stringResource(placeholder),
        onClear = onClear,
    )
}
