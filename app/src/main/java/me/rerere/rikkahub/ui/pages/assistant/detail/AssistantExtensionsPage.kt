package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.TextField
import androidx.compose.runtime.remember
import me.rerere.rikkahub.data.model.StyleProfile
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.PagerTab
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.ai.ExtensionEmptyState
import me.rerere.rikkahub.ui.components.ai.LorebooksContent
import me.rerere.rikkahub.ui.components.ai.ModeInjectionsContent
import me.rerere.rikkahub.ui.components.ai.QuickMessagesContent
import me.rerere.rikkahub.ui.components.ai.SkillsContent
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.ExtensionTab
import me.rerere.rikkahub.ui.components.ui.PagerTabs
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun AssistantExtensionsPage(id: String) {
    val vm: AssistantDetailVM = koinViewModel(parameters = { parametersOf(id) })
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val skills by vm.skills.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val tabs = remember { listOf(AssistantStyleTab) + ExtensionTab.entries }
    val pagerState = rememberPagerState { tabs.size }
    val listPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    // 页面背景比 sheet 深，列表项用更亮的容器色才分得开
    val listColors = ListItemDefaults.segmentedColors(
        containerColor = MaterialTheme.colorScheme.surfaceBright,
    )

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.assistant_extensions_page_title)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            PagerTabs(
                pagerState = pagerState,
                tabs = tabs,
                modifier = Modifier.padding(bottom = 4.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            )

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) { page ->
                when (tabs[page]) {
                    AssistantStyleTab -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(listPadding)) {
                        StyleProfileEditor(settings.styleProfile) { transform ->
                            vm.updateSettings { current -> current.copy(styleProfile = transform(current.styleProfile)) }
                        }
                    }
                    ExtensionTab.QUICK_MESSAGES -> {
                        if (settings.quickMessages.isEmpty()) {
                            ExtensionEmptyState(
                                message = stringResource(R.string.assistant_extensions_page_empty_quick_messages),
                                buttonText = stringResource(R.string.assistant_extensions_page_goto_extensions),
                                onAction = { navController.navigate(Screen.QuickMessages) },
                                icon = ExtensionTab.QUICK_MESSAGES.icon,
                            )
                        } else {
                            QuickMessagesContent(
                                contentPadding = listPadding,
                                colors = listColors,
                                quickMessages = settings.quickMessages,
                                selectedIds = assistant.quickMessageIds,
                                onToggle = { quickMessageId, checked ->
                                    val newIds = if (checked) assistant.quickMessageIds + quickMessageId
                                    else assistant.quickMessageIds - quickMessageId
                                    vm.update(assistant.copy(quickMessageIds = newIds))
                                },
                                onManage = { navController.navigate(Screen.QuickMessages) },
                            )
                        }
                    }

                    ExtensionTab.MODE_INJECTIONS -> {
                        if (settings.modeInjections.isEmpty()) {
                            ExtensionEmptyState(
                                message = stringResource(R.string.assistant_extensions_page_empty_mode_injections),
                                buttonText = stringResource(R.string.assistant_extensions_page_goto_prompts),
                                onAction = { navController.navigate(Screen.Prompts) },
                                icon = ExtensionTab.MODE_INJECTIONS.icon,
                            )
                        } else {
                            ModeInjectionsContent(
                                contentPadding = listPadding,
                                colors = listColors,
                                modeInjections = settings.modeInjections,
                                selectedIds = assistant.modeInjectionIds,
                                onToggle = { injId, checked ->
                                    val newIds = if (checked) assistant.modeInjectionIds + injId
                                    else assistant.modeInjectionIds - injId
                                    vm.update(assistant.copy(modeInjectionIds = newIds))
                                },
                                onManage = { navController.navigate(Screen.Prompts) },
                            )
                        }
                    }

                    ExtensionTab.LOREBOOKS -> {
                        if (settings.lorebooks.isEmpty()) {
                            ExtensionEmptyState(
                                message = stringResource(R.string.assistant_extensions_page_empty_lorebooks),
                                buttonText = stringResource(R.string.assistant_extensions_page_goto_prompts),
                                onAction = { navController.navigate(Screen.Prompts) },
                                icon = ExtensionTab.LOREBOOKS.icon,
                            )
                        } else {
                            LorebooksContent(
                                contentPadding = listPadding,
                                colors = listColors,
                                lorebooks = settings.lorebooks,
                                selectedIds = assistant.lorebookIds,
                                onToggle = { injId, checked ->
                                    val newIds = if (checked) assistant.lorebookIds + injId
                                    else assistant.lorebookIds - injId
                                    vm.update(assistant.copy(lorebookIds = newIds))
                                },
                                onManage = { navController.navigate(Screen.Prompts) },
                            )
                        }
                    }

                    ExtensionTab.SKILLS -> {
                        if (skills.isEmpty()) {
                            ExtensionEmptyState(
                                message = stringResource(R.string.assistant_extensions_page_empty_skills),
                                buttonText = stringResource(R.string.assistant_extensions_page_goto_extensions),
                                onAction = { navController.navigate(Screen.Skills) },
                                icon = ExtensionTab.SKILLS.icon,
                            )
                        } else {
                            SkillsContent(
                                contentPadding = listPadding,
                                colors = listColors,
                                skills = skills,
                                enabledSkills = assistant.enabledSkills,
                                onToggle = { name, checked ->
                                    val newSkills = if (checked) assistant.enabledSkills + name
                                    else assistant.enabledSkills - name
                                    vm.update(assistant.copy(enabledSkills = newSkills))
                                },
                                onManage = { navController.navigate(Screen.Skills) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private object AssistantStyleTab : PagerTab {
    override val icon = ExtensionTab.MODE_INJECTIONS.icon
    override val label: String @Composable get() = stringResource(R.string.assistant_style_tab)
}

@Composable
private fun StyleProfileEditor(style: StyleProfile, update: ((StyleProfile) -> StyleProfile) -> Unit) {
    val styleDimensions = remember(style) {
        listOf(
            StyleDimension("温暖", style.warmth) { current, value -> current.copy(warmth = value) },
            StyleDimension("直接", style.directness) { current, value -> current.copy(directness = value) },
            StyleDimension("热情", style.enthusiasm) { current, value -> current.copy(enthusiasm = value) },
            StyleDimension("正式", style.formality) { current, value -> current.copy(formality = value) },
            StyleDimension("幽默", style.humor) { current, value -> current.copy(humor = value) },
            StyleDimension("Emoji 频率", style.emojiFrequency) { current, value -> current.copy(emojiFrequency = value) },
            StyleDimension("详细度", style.verbosity) { current, value -> current.copy(verbosity = value) },
            StyleDimension("Markdown 密度", style.markdownDensity) { current, value -> current.copy(markdownDensity = value) },
        )
    }
    CardGroup(
        title = { Text("Style Profile · 用户默认") },
    ) {
        styleDimensions.forEach { dimension ->
            formItem(
                headlineContent = { Text(dimension.label) },
                trailingContent = { CardGroupValue("${(dimension.value * 100).roundToInt()}%") },
            ) {
                Slider(
                    value = dimension.value,
                    onValueChange = { raw ->
                        val value = (raw * 20).roundToInt() / 20f
                        update { current -> dimension.update(current, value) }
                    },
                    valueRange = 0f..1f,
                    steps = 19,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        formItem(
            headlineContent = { Text("关系语气") },
            supportingContent = { Text("仅控制表达方式，不改变事实、权限、工具与记忆") },
        ) {
            TextField(
                value = style.relationshipTone,
                onValueChange = { tone ->
                    update { it.copy(relationshipTone = tone.take(80)) }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private data class StyleDimension(
    val label: String,
    val value: Float,
    val update: (StyleProfile, Float) -> StyleProfile,
)
