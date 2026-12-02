package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.pages.setting.SettingCatalog
import me.rerere.rikkahub.ui.pages.setting.SettingDestination
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class SoftwareVisualSettingsTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun waitFor(matcher: SemanticsMatcher, visible: Boolean = true) {
        compose.waitUntil(25_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() == visible }
    }

    @Test fun settingsOne() = walkCatalog(0)
    @Test fun settingsTwo() = walkCatalog(1)
    @Test fun settingsThree() = walkCatalog(2)

    private fun walkCatalog(shard: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            fun click(matcher: SemanticsMatcher) {
                waitFor(matcher)
                compose.onNode(matcher).performClick()
            }
            click(hasText("打开 Infoset 软件"))
            click(hasTestTag("software.axis.armillary"))
            val directory = hasTestTag("software.armillary.search")
            waitFor(directory)
            compose.onNode(directory).performTextReplacement("runtime")
            compose.onNode(directory).performImeAction()
            click(hasText("设置 / Provider / Runtime", substring = true))
            val root = hasTestTag("settings.root")
            val field = hasSetTextAction() and hasAnyAncestor(root)
            val list = hasScrollToIndexAction() and hasAnyAncestor(root)
            waitFor(root)
            if (shard == 0) {
                compose.onNode(field).performTextReplacement("zz-no-such-setting-zz")
                waitFor(hasText(context.getString(R.string.setting_search_no_results)))
                captureJourneyWindow("settings-no-results.png")
            }
            val targets = SettingCatalog.entries.distinctBy { it.destination }
                .filter { it.destination != SettingDestination.ROOT }
            for ((index, entry) in targets.withIndex()) {
                if (index % 3 != shard) continue
                val title = context.getString(entry.titleRes)
                compose.onNode(field).performTextReplacement(title)
                compose.onNode(list).performScrollToKey("settingSearch:" + entry.id)
                val breadcrumb = entry.breadcrumbRes.joinToString(" › ") { context.getString(it) }
                val titleNode = hasText(title)
                val pathNode = hasText(breadcrumb)
                val row = hasClickAction() and hasAnyAncestor(root) and
                    (titleNode or hasAnyDescendant(titleNode)) and
                    (pathNode or hasAnyDescendant(pathNode))
                val matches = compose.onAllNodes(row, useUnmergedTree = true)
                check(matches.fetchSemanticsNodes().size == 1) {
                    "Expected a single result for ${entry.id}, $title / $breadcrumb\n" +
                        compose.onRoot(useUnmergedTree = true).printToString(maxDepth = 12)
                }
                matches[0].performClick()
                waitFor(root, visible = false)
                compose.waitForIdle()
                captureJourneyWindow("settings-" + entry.destination.name.lowercase() + ".png")
                if (entry.destination == SettingDestination.EXTENSIONS) {
                    val modules = listOf(
                        "quick-messages" to R.string.assistant_page_quick_messages,
                        "prompts" to R.string.extensions_page_prompts,
                        "skills" to R.string.extensions_page_agent_skills,
                        "workspaces" to R.string.extensions_page_workspace,
                    )
                    for ((name, label) in modules) {
                        val text = hasText(context.getString(label))
                        val item = hasClickAction() and (text or hasAnyDescendant(text))
                        click(item)
                        compose.waitForIdle()
                        captureJourneyWindow("extension-$name.png")
                        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                        waitFor(item)
                    }
                }
                if (entry.destination == SettingDestination.ABOUT) {
                    val version = hasText(context.getString(R.string.about_page_version))
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(version)
                    compose.onNode(version).performTouchInput { longClick() }
                    waitFor(hasText("Debug Mode"))
                    captureJourneyWindow("about-version-long-press.png")
                    activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    waitFor(version)
                }
                if (entry.destination == SettingDestination.PROVIDERS) {
                    val provider = ProviderSetting.OpenAI(name = "Studio test", baseUrl = "https://example.invalid/v1")
                    val store = GlobalContext.get().get<SettingsStore>()
                    runBlocking { store.update { it.copy(providers = it.providers + provider) } }
                    try {
                        val name = hasText(provider.name)
                        val providerList = hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("settings.providers"))
                        compose.onNode(providerList).performScrollToNode(name)
                        click(name)
                        val models = hasText(context.getString(R.string.setting_provider_page_models))
                        waitFor(models)
                        captureJourneyWindow("provider-configuration.png")
                        click(models)
                        waitFor(hasText(context.getString(R.string.setting_provider_page_no_models)))
                        captureJourneyWindow("provider-models-empty.png")
                        click(hasContentDescription(context.getString(R.string.setting_provider_page_add_model)))
                        waitFor(hasText(context.getString(R.string.setting_provider_page_basic_settings)))
                        captureJourneyWindow("provider-add-model.png")
                        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                        click(hasText(context.getString(R.string.setting_provider_page_advanced_settings)))
                        captureJourneyWindow("provider-advanced.png")
                        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                        waitFor(hasTestTag("settings.providers"))
                    } finally {
                        runBlocking { store.update { it.copy(providers = it.providers.filterNot { row -> row.id == provider.id }) } }
                    }
                }
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                waitFor(root)
            }
        }
    }
}
