package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ModelSelectionPageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun checkOrderRecheckDragAndSave() {
        val models = (1..110).map { Model(modelId = "fixture-$it", displayName = "Fixture $it") }
        val provider = ProviderSetting.OpenAI(name = "Test", models = models, enabled = true)
        val operation = ModelOperation.CHAT
        val settings = Settings(providers = listOf(provider)).withOperationModelPool(operation, emptyList())
        var saved = settings
        compose.setContent {
            ModelSelectionPage(
                operation, settings, onDismiss = {}, onReset = {},
                onSave = { saved = settings.saveTaskOrder(operation, it) },
            )
        }
        val list = compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("routing.candidates")))
        fun select(index: Int) {
            list.performScrollToKey("candidate:${provider.id}:${models[index].id}")
            compose.onNodeWithText(models[index].displayName).assertIsOff().performClick()
            compose.waitForIdle()
        }
        fun picked(index: Int) = compose.onNodeWithTag("selected:${provider.id}:${models[index].id}")
        val save = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.setting_model_routing_save)
        compose.onNodeWithText("选择模型").assertIsDisplayed()
        select(109)
        compose.onNodeWithText("Fixture 109").assertIsDisplayed()
        select(1)
        list.performScrollToIndex(0)
        picked(109).assertIsOn().performClick()
        select(109)
        list.performScrollToIndex(0)
        val a = picked(1).assertIsOn().fetchSemanticsNode().boundsInRoot
        val b = picked(109).assertIsOn().fetchSemanticsNode().boundsInRoot
        check(a.top < b.top)
        picked(1).performTouchInput {
            down(center)
            advanceEventTime(700)
            moveBy(Offset(0f, b.center.y - a.center.y), 100)
            up()
        }
        compose.waitForIdle()
        compose.onNode(hasContentDescription(save) and hasClickAction()).assertIsDisplayed().performClick()
        compose.runOnIdle {
            val order = listOf(109, 1).map { ModelCandidateRef(provider.id, models[it].id) }
            assertEquals(order, saved.effectiveModelPool(operation)?.priority)
            assertEquals(order, saved.resolveModelCandidates(operation).map { it.ref })
            assertEquals(models.last().id, saved.chatModelId)
        }
    }
}
