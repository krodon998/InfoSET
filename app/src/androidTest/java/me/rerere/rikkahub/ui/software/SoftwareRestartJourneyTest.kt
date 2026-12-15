package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.util.Log
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class SoftwareRestartJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    // The host passes a fresh id to both processes. Standalone test discovery has no shared fixture.
    private fun fixtureId(): String {
        val id = InstrumentationRegistry.getArguments().getString("restartFixture")
        assumeNotNull(id)
        return requireNotNull(id)
    }

    private val posts get() = GlobalContext.get().get<DynamicPostRepository>()

    @Test
    fun publishBeforeProcessStop() {
        val id = fixtureId()
        runBlocking {
            val row = posts.publishNow(INFOSET_USER_ACTOR_ID, "合成用户", "重启验收 $id", id = id)
            assertEquals(id, row.id)
        }
    }

    private fun await(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    // DirectoryAction merges the title and status into one button. The query and Dock can
    // carry the same title, so require the actual destination and its secondary text.
    private fun directoryResult(title: String) =
        hasClickAction() and SemanticsMatcher("directory button with title $title and status") { node ->
            val lines = node.config.getOrNull(SemanticsProperties.Text).orEmpty()
            node.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                lines.firstOrNull()?.text == title &&
                !lines.getOrNull(1)?.text.isNullOrBlank()
        }

    @Test
    fun reopenNineSurfacesAfterProcessStop() {
        val id = fixtureId()
        val body = "重启验收 $id"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runBlocking { assertEquals(body, posts.observePublishedRows().first().single { it.post.id == id }.post.body) }
        try {
            ActivityScenario.launch<RouteActivity>(intent).use { activity ->
                val timeline = hasTestTag("software.timeline")
                val directory = hasTestTag("software.armillary.instrument")
                fun open(matcher: SemanticsMatcher) {
                    await(matcher)
                    compose.onNode(matcher).performClick()
                }
                fun restore(name: String, marker: SemanticsMatcher) {
                    await(marker)
                    activity.recreate()
                    await(marker)
                    compose.captureJourneyFrame("surface-" + name.substringBefore(" /") + ".png")
                    Log.i("SurfaceRestart", "$name restored")
                }
                fun backTo(marker: SemanticsMatcher) {
                    activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    await(marker)
                }

                val unlock = hasText("打开 Infoset 软件")
                open(unlock)
                restore("此间", timeline)
                for ((axis, marker) in listOf(
                    "chat" to hasSetTextAction(),
                    "memory" to hasTestTag("memory.galaxy.overview"),
                    "core" to hasTestTag("software.habitat.floors"),
                )) {
                    open(hasTestTag("software.axis.$axis"))
                    restore(axis, marker)
                    backTo(timeline)
                }

                open(hasTestTag("software.axis.armillary"))
                restore("万象", directory)
                for ((key, marker) in listOf(
                    "设置 / Provider / Runtime" to hasTestTag("settings.root"),
                    "栖所" to hasText("Atelier"),
                    "信箱" to hasText("收信"),
                    "此刻" to hasText("写一条"),
                )) {
                    compose.onNode(hasTestTag("software.armillary.searchToggle")).performClick()
                    val search = compose.onNode(hasTestTag("software.armillary.search"))
                    search.performTextReplacement(if (key.startsWith("设置")) "runtime" else key)
                    search.performImeAction()
                    open(directoryResult(key))
                    restore(key, marker)
                    if (key == "此刻") {
                        compose.onNode(timeline).performScrollToKey("post:$id")
                        open(hasTestTag("moment:$id"))
                        restore("原帖", hasText(body))
                        backTo(hasTestTag("moment:$id"))
                    }
                    backTo(directory)
                }
                backTo(timeline)
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.waitUntil(10_000) { activity.state == Lifecycle.State.DESTROYED }
            }
        } finally {
            runBlocking { posts.deletePost(id, INFOSET_USER_ACTOR_ID) }
        }
    }
}
