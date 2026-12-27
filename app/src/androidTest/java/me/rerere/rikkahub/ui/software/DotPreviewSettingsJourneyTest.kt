package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.TaskRepository
import me.rerere.rikkahub.ui.pages.setting.SettingCatalog
import me.rerere.rikkahub.ui.pages.setting.SettingDestination
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Read-only navigation and a local synthetic todo, on the real SET UI. No provider calls. */
@RunWith(AndroidJUnit4::class)
class DotPreviewSettingsJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun waitFor(matcher: SemanticsMatcher, visible: Boolean = true) {
        compose.waitUntil(25_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() == visible
        }
    }

    private fun open(matcher: SemanticsMatcher) {
        waitFor(matcher)
        compose.onNode(matcher).performClick()
    }

    private fun frame(name: String) {
        compose.waitForIdle()
        android.os.SystemClock.sleep(800)
        compose.captureJourneyFrame("dot-settings-$name.png")
    }

    private fun visitCatalog(destinations: List<SettingDestination>, section: String) {
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            open(hasText("打开 Infoset 软件"))
            open(hasTestTag("software.axis.armillary"))
            waitFor(hasTestTag("software.armillary.instrument"))
            frame("$section-directory")
            open(hasTestTag("software.armillary.searchToggle"))
            val directory = hasTestTag("software.armillary.search")
            waitFor(directory)
            compose.onNode(directory).performTextReplacement("runtime")
            compose.onNode(directory).performImeAction()
            open(hasText("设置 / Provider / Runtime", substring = true))
            val root = hasTestTag("settings.root")
            val field = hasSetTextAction() and hasAnyAncestor(root)
            val list = hasScrollToIndexAction() and hasAnyAncestor(root)
            waitFor(root)
            frame("$section-root")
            for (destination in destinations) {
                val entry = SettingCatalog.entries.first { it.destination == destination }
                val title = context.getString(entry.titleRes)
                val query = (listOf(title) + entry.aliases.map { "$title $it" }).firstOrNull { q ->
                    SettingCatalog.search(q) { context.getString(it) }
                        .filter { it.titleRes == entry.titleRes && it.breadcrumbRes == entry.breadcrumbRes }
                        .all { it.destination == destination }
                } ?: title
                open(hasContentDescription(context.getString(R.string.setting_search_placeholder)))
                waitFor(field)
                compose.onNode(field).performTextReplacement(query)
                compose.onNode(list).performScrollToKey("settingSearch:" + entry.id)
                val breadcrumb = entry.breadcrumbRes.joinToString(" › ") { context.getString(it) }
                val titleNode = hasText(title)
                val pathNode = hasText(breadcrumb)
                val row = hasClickAction() and hasAnyAncestor(root) and
                    (titleNode or hasAnyDescendant(titleNode)) and
                    (pathNode or hasAnyDescendant(pathNode))
                val matches = compose.onAllNodes(row, useUnmergedTree = true)
                check(matches.fetchSemanticsNodes().isNotEmpty()) { "Missing catalog entry: ${entry.id}" }
                matches[0].performClick()
                waitFor(root, visible = false)
                frame(destination.name.lowercase())
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                waitFor(root)
            }
        }
    }

    @Test
    fun agentAndRuntimeSettings() = visitCatalog(listOf(
        SettingDestination.AIRE_INTELLIGENCE,
        SettingDestination.DADDY_HOME,
        SettingDestination.ACTIVITY_JOURNAL,
        SettingDestination.AUTONOMOUS_ACTIVITY,
        SettingDestination.CONTEXT_WORKBENCH,
        SettingDestination.ASSISTANTS,
        SettingDestination.MODEL_ROUTING,
        SettingDestination.REQUEST_LOGS,
    ), "agent")

    @Test
    fun appearanceAndDataSettings() = visitCatalog(listOf(
        SettingDestination.ACCOUNT,
        SettingDestination.INFOOS_GENERAL,
        SettingDestination.DISPLAY_BRIGHTNESS,
        SettingDestination.FONT,
        SettingDestination.INFOOS_NOTIFICATIONS,
        SettingDestination.APPS_SERVICES,
        SettingDestination.DATA_MANAGEMENT,
        SettingDestination.MOVE_CENTER,
        SettingDestination.STORAGE,
    ), "system")

    @Test
    fun directoryAndTodoJourney() {
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            open(hasText("打开 Infoset 软件"))
            waitFor(hasTestTag("software.timeline"))
            frame("home")
            open(hasTestTag("software.axis.armillary"))
            val instrument = hasTestTag("software.armillary.instrument")
            waitFor(instrument)
            frame("armillary")
            val expanded = hasStateDescription("分离圆环")
            if (compose.onAllNodes(expanded).fetchSemanticsNodes().isEmpty()) {
                compose.onNode(instrument).performTouchInput { swipeUp() }
            }
            waitFor(expanded)
            frame("armillary-expanded")
            open(hasContentDescription("待办节点"))
            waitFor(hasText("创建待办"))
            frame("todo-before")
            val title = "预览·整理书架 " + java.util.UUID.randomUUID().toString().take(5)
            compose.onNode(hasSetTextAction()).performTextInput(title)
            open(hasText("创建待办"))
            waitFor(hasText(title))
            val tasks = GlobalContext.get().get<TaskRepository>()
            val id = runBlocking { tasks.observeOwned(INFOSET_USER_ACTOR_ID).first().single { it.title == title }.id }
            frame("todo-created")
            open(hasTestTag("todo.edit." + id))
            waitFor(hasText("计划日期 YYYY-MM-DD"))
            frame("todo-edit")
            open(hasText("保存"))
            waitFor(hasTestTag("todo.complete." + id))
            open(hasTestTag("todo.complete." + id))
            open(hasTestTag("todo.list.COMPLETED"))
            waitFor(hasTestTag("todo.done." + id))
            frame("todo-completed")
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitFor(expanded)
        }
    }
}
