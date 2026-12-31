package me.rerere.rikkahub.ui.software

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.ui.pages.setting.DiscountReviewChoice
import org.junit.Rule
import org.junit.Test

class DiscountReviewChoiceTest {
    @get:Rule val ui=createComposeRule()
    @Test fun productionControlsOptInAndBackOutWithNoSend() {
        ui.setContent {
            var m by remember { mutableStateOf(Model(modelId="gpt-6.2-sol")) }
            DiscountReviewChoice(ProviderSetting.OpenAI(apiKey="not-a-real-key",useResponseApi=true),m) { m=it }
        }
        ui.onNodeWithText("关闭").assertIsSelected()
        ui.onNodeWithText("8 小时").performClick().assertIsSelected()
        ui.onNodeWithText("2 小时").performClick().assertIsSelected()
        ui.onNodeWithText("关闭").performClick().assertIsSelected()
    }
}
