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
import me.rerere.rikkahub.data.repository.saveEvent
import me.rerere.rikkahub.data.db.AppDatabase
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
        try {
            compose.waitUntil(25_000) {
                compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() == visible
            }
        } catch (failure: ComposeTimeoutException) {
            throw AssertionError("Awaited $matcher visible=$visible\n" + compose.onRoot(useUnmergedTree = true).printToString(maxDepth = 7), failure)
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
                val directKey = when (destination) {
                    SettingDestination.ACCOUNT -> "accountSettings"
                    SettingDestination.INFOOS_GENERAL, SettingDestination.APPS_SERVICES -> "infoOsSystemSettings"
                    SettingDestination.DISPLAY_BRIGHTNESS, SettingDestination.INFOOS_NOTIFICATIONS -> "infoOsDisplaySettings"
                    else -> null
                }
                android.util.Log.i("DotPreviewSettings", "Opening ${entry.id} destination=$destination direct=$directKey")
                if (directKey != null) {
                    compose.onNode(list).performScrollToKey(directKey)
                    open(hasText(title) and hasClickAction() and hasAnyAncestor(root))
                } else {
                    open(hasContentDescription(context.getString(R.string.setting_search_placeholder)))
                    waitFor(field)
                    compose.onNode(field).performTextReplacement(query)
                    compose.onNode(list).performScrollToKey("settingSearch:" + entry.id)
                    open(hasTestTag("settings.result." + entry.id) and hasClickAction())
                }
                waitFor(root, visible = false)
                frame(destination.name.lowercase())
                if (destination == SettingDestination.CONTEXT_WORKBENCH && !atlasBefore) {
                    open(hasContentDescription("编排详情"))
                    waitFor(hasText("知道了"))
                    frame("context-guide")
                    open(hasText("知道了"))
                    open(hasContentDescription("重新装配上下文"))
                    waitFor(hasText("保存并重装"))
                    frame("context-force")
                    open(hasText("取消"))
                    if (!baseline1246 || atlasFollowup) {
                        open(hasText("恢复默认"))
                        waitFor(hasText("恢复默认编排？"))
                        frame("context-default")
                        open(hasText("取消"))
                    }
                    waitFor(isDialog(), visible = false)
                    compose.onNodeWithTag("context.workbench").performTouchInput {
                        swipeUp(durationMillis = 500)
                    }
                    compose.awaitUniverseFrame()
                    frame("context-scrolled")
                }
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                waitFor(root)
            }
        }
    }

    @Test
    fun agentAndRuntimeSettings() = visitCatalog(listOf(
        SettingDestination.CONTEXT_WORKBENCH,
    ), "agent")

    @Test
    fun appearanceAndDataSettings() = visitCatalog(listOf(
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
            // The current constellation groups todo into the calendar: the older
            // standalone "待办节点" no longer exists. Use the visible label and Day Plan.
            // The recorded page has two independent clickable targets (label and star).
            // Use the real star's unique content description, not their union.
            open(hasContentDescription("日历节点") and hasClickAction())
            waitFor(hasText("日程") and hasClickAction())
            frame("calendar")
            open(hasText("日程") and hasClickAction())
            waitFor(hasTestTag("agenda.add"))
            frame("todo-before")
            val title = "预览·整理书架"
            open(hasTestTag("agenda.add"))
            val titleField = hasContentDescription("标题") and hasSetTextAction()
            waitFor(titleField)
            compose.onNode(titleField).performTextReplacement(title)
            open(hasText("完成") and hasClickAction() and hasAnyAncestor(isDialog()))
            waitFor(isDialog(), visible = false)
            waitFor(hasText(title))
            val tasks = GlobalContext.get().get<TaskRepository>()
            val id = runBlocking { kotlinx.coroutines.withTimeout(10_000) {
                tasks.observeOwned(INFOSET_USER_ACTOR_ID).first { rows -> rows.any { it.title == title } }
                    .single { it.title == title }.id
            } }
            runBlocking {
                tasks.create(INFOSET_USER_ACTOR_ID, "atlas-open-item", "核对阅读笔记", scheduled = java.time.LocalDate.now())
            }
            waitFor(hasText("核对阅读笔记"))
            frame("todo-created")
            open(hasText(title) and hasClickAction())
            waitFor(hasText("编辑日程"))
            frame("todo-edit")
            open(hasText("完成") and hasClickAction() and hasAnyAncestor(isDialog()))
            waitFor(isDialog(), visible = false)
            waitFor(hasTestTag("todo.complete." + id))
            open(hasTestTag("todo.complete." + id))
            runBlocking { kotlinx.coroutines.withTimeout(10_000) {
                tasks.observeOwned(INFOSET_USER_ACTOR_ID).first { rows -> rows.any { it.id == id && it.completedAt != null } }
            } }
            waitFor(hasContentDescription("重新打开") and hasTestTag("todo.complete." + id))
            if (!atlasBefore) waitFor(hasText("已解决"))
            frame("todo-completed")
            open(hasTestTag("todo.complete." + id))
            runBlocking { kotlinx.coroutines.withTimeout(10_000) {
                tasks.observeOwned(INFOSET_USER_ACTOR_ID).first { rows -> rows.any { it.id == id && it.completedAt == null } }
            } }
            frame("todo-reopened")
            if (!baseline1246 || atlasFollowup) {
                open(hasText(title) and hasClickAction())
                open(hasText("删除") and hasAnyAncestor(isDialog()))
                if (beforeFollowup) {
                    waitFor(hasText("删除这条安排？"))
                    open(hasText("删除") and hasAnyAncestor(isDialog()))
                }
                waitFor(isDialog(), visible = false)
                runBlocking { kotlinx.coroutines.withTimeout(10_000) {
                    tasks.observeOwned(INFOSET_USER_ACTOR_ID).first { rows -> rows.none { it.id == id } }
                } }
                open(hasContentDescription("筛选和排序"))
                if (beforeFollowup) {
                    open(hasText("最近删除"))
                    waitFor(hasText("恢复"))
                } else compose.onNode(hasText("最近删除")).assertDoesNotExist()
                frame("todo-trash")
                if (beforeFollowup) {
                    open(hasText("恢复"))
                    waitFor(hasText("没有已删除的安排"))
                    open(hasText("完成") and hasAnyAncestor(isDialog()))
                }
                open(hasContentDescription("筛选和排序"))
            }
            if (atlasFollowup) {
                val database = GlobalContext.get().get<AppDatabase>()
                val eventTitle = "预览·此间日程"
                val event = runBlocking {
                    database.saveEvent(INFOSET_USER_ACTOR_ID, null, eventTitle, "合成日程",
                        java.time.LocalDate.now().atTime(12, 0), java.time.ZoneId.systemDefault(), false, 0, null)
                }
                waitFor(hasText(eventTitle))
                frame("calendar-delete-present")
                open(hasText(eventTitle) and hasClickAction())
                waitFor(hasText("编辑日程"))
                open(hasText("删除") and hasAnyAncestor(isDialog()))
                if (beforeFollowup) {
                    waitFor(hasText("删除这条安排？"))
                    open(hasText("删除") and hasAnyAncestor(isDialog()))
                }
                waitFor(isDialog(), visible = false)
                waitFor(hasText(eventTitle), visible = false)
                check(runBlocking { database.lifeDao().event(event) } == null)
                frame("calendar-delete-absent")
            }
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitFor(expanded)
        }
    }
}
