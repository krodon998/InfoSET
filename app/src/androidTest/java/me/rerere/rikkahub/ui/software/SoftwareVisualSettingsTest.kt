package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.ui.pages.setting.SettingCatalog
import me.rerere.rikkahub.ui.pages.setting.SettingDestination
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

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
                click(hasText(title) and hasText(breadcrumb) and hasClickAction() and hasAnyAncestor(root))
                waitFor(root, visible = false)
                compose.waitForIdle()
                captureJourneyWindow("settings-" + entry.destination.name.lowercase() + ".png")
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                waitFor(root)
            }
        }
    }
}
