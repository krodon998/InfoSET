package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Real Agent directory -> secretary -> model and prompt -> prompt -> context. Emulator fixture only. */
@RunWith(AndroidJUnit4::class)
class V1250SecretaryJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun waitFor(m: SemanticsMatcher) {
        compose.waitUntil(30_000) { compose.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun open(m: SemanticsMatcher) {
        waitFor(m); compose.onNode(m).performClick(); compose.waitForIdle()
    }
    private fun frame(id: String) {
        compose.waitForIdle()
        compose.captureJourneyFrame("v1250-82-secretary-" + id + ".png")
    }
    @Test fun secretaryPresetThroughActualUserEntry() {
        val worker = Assistant(name = "验收秘书", isSecretary = true)
        val store = GlobalContext.get().get<SettingsStore>()
        val before = InstrumentationRegistry.getArguments().getString("atlasVariant") == "before"
        runBlocking {
            store.awaitLoaded()
            store.update { s -> s.copy(assistants = s.assistants + worker).withTaskModelProfile(worker.id,
                TaskModelKey.SECRETARY, TaskModelProfile(instructions = listOf(TaskContextInstruction("fixture", "只整理委托中的合成收据。")))) }
        }
        try {
            ActivityScenario.launch<RouteActivity>(Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use { activity ->
                open(hasText("打开 Infoset 软件"))
                open(hasTestTag("software.axis.armillary"))
                open(hasTestTag("software.armillary.searchToggle"))
                val directory = hasTestTag("software.armillary.search")
                waitFor(directory)
                compose.onNode(directory).performTextReplacement("runtime")
                compose.onNode(directory).performImeAction()
                open(hasText("设置 / Provider / Runtime", substring = true))
                val root = hasTestTag("settings.root")
                waitFor(root)
                open(hasContentDescription(context.getString(R.string.setting_search_placeholder)))
                val field = hasSetTextAction() and hasAnyAncestor(root)
                waitFor(field)
                compose.onNode(field).performTextReplacement("上下文token预算")
                compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(root)).performScrollToKey("settingSearch:assistants.page")
                open(hasTestTag("settings.result.assistants.page"))
                waitFor(hasTestTag("assistants.list"))
                compose.onNodeWithTag("assistants.list").performScrollToKey(worker.id)
                open(hasTestTag("assistant." + worker.id))
                open(hasText(context.getString(R.string.assistant_page_tab_prompt)) and hasClickAction())
                open(hasText("提示词") and hasClickAction())
                open(hasText("上下文编排") and hasClickAction())
                if (before) {
                    waitFor(hasText("编辑秘书上下文编排"))
                    frame("01-default")
                } else {
                    waitFor(hasTestTag("secretary.context.workbench"))
                    compose.onNodeWithTag("context.preset.default").assertIsSelected()
                    frame("01-default")
                    open(hasText("另存为") and hasClickAction())
                    compose.onNodeWithTag("secretary.preset.name").performTextReplacement("值班预设")
                    open(hasText("保存并启用") and hasClickAction())
                    waitFor(hasText("值班预设") and isSelected())
                    frame("02-named")
                    activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    open(hasText(context.getString(R.string.assistant_page_tab_prompt)) and hasClickAction())
                    open(hasText("提示词") and hasClickAction())
                    open(hasText("上下文编排") and hasClickAction())
                    waitFor(hasText("值班预设") and isSelected())
                    open(hasTestTag("context.preset.default"))
                    open(hasTestTag("secretary.context.save"))
                    compose.onNodeWithTag("context.preset.default").assertIsSelected()
                    compose.waitUntil(15_000) {
                        val latest = store.settingsFlow.value.localTaskModelProfile(worker.id, TaskModelKey.SECRETARY)
                        latest.activeSecretaryPresetId == null && latest.secretaryPresets.any { it.name == "值班预设" }
                    }
                    frame("03-restored")
                }
            }
        } finally {
            runBlocking { store.update { s -> s.copy(assistants = s.assistants.filterNot { it.id == worker.id }) } }
        }
    }
}
