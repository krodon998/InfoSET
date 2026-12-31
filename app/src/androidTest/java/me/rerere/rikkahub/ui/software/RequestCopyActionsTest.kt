package me.rerere.rikkahub.ui.software

import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.provider.WirePrefixTracker
import me.rerere.ai.provider.WireRequestDebugBuffer
import me.rerere.rikkahub.data.runtime.RuntimeBillingSource
import me.rerere.rikkahub.data.runtime.RuntimeModelAttemptDetail
import me.rerere.rikkahub.ui.components.message.MessageUsageAttempts
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RequestCopyActionsTest {
    @get:Rule val compose = createComposeRule()
    private val conversation = "fixture-copy-conversation"
    private fun attempt(id: String) = RuntimeModelAttemptDetail(
        id=id, taskId="fixture-task", operation="CHAT", conversationId=conversation,
        stepKey="chat", sequence=1, attemptEpoch=1, providerId="fixture-provider", providerName="Fixture",
        modelId="fixture-model-id", modelName="gpt-6.3-astra", modelDisplayName=null,
        configuredModel=null, actualModel="gpt-6.3-astra", actualModelEvidenceSource="response.model",
        responseId="private-response-id", fallbackFrom=null, fallbackTo=null, status="SUCCEEDED",
        decisionReason="fixture", fallbackReason=null, failureReason=null, reasoningLevel="MAX",
        contextSegmentId="fixture-segment", contextBlocks=emptyList(), startedAt=1L, finishedAt=2L,
        billingSource=RuntimeBillingSource.SUBSCRIPTION, estimatedCostMicros=null, usage=null)

    @Test fun optInAndPerAttemptClipboardUseExactCapturedBodyWithoutCredentials() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val rows = mutableStateOf(listOf(attempt("old")))
        val tracker = WirePrefixTracker()
        fun capture(id: String, text: String) {
            val raw = """{"input":[{"role":"user","content":"$text"}],"api_key":"private-fixture-key"}"""
            val req = Request.Builder().url("https://api.openai.com/v1/responses")
                .header("Authorization", "Bearer private-fixture-token")
                .post(raw.toRequestBody("application/json".toMediaType())).build()
            val c = tracker.begin(conversation,"fixture-provider",true,"seg","turn",id)
            c.observe(Json.parseToJsonElement(raw).jsonObject, req, req)
            c.complete("gpt-6.3-astra")
        }
        fun clipboard() = ctx.getSystemService(ClipboardManager::class.java)
        WireRequestDebugBuffer.stop(conversation)
        try {
            compose.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
                MessageUsageAttempts(rows.value)
            } } }
            compose.onNodeWithTag("chat.usage.attempt/old").performClick()
            compose.onNodeWithTag("chat.usage.copy.request/old").assertIsNotEnabled()
            compose.onNodeWithTag("chat.usage.attempt/old").performClick()
            compose.onNodeWithTag("chat.usage.capture.toggle").performClick()
            compose.onNodeWithText("开启").performClick()
            compose.runOnIdle {
                capture("one", "first fixture")
                capture("two", "second fixture")
                rows.value = listOf(attempt("one"), attempt("two"))
            }
            compose.onNodeWithTag("chat.usage.attempt/one").performClick()
            compose.onNodeWithTag("chat.usage.copy.diagnostic/one").performScrollTo().performClick()
            compose.runOnIdle {
                val diag = clipboard().primaryClip?.getItemAt(0)?.text.toString()
                assertTrue(diag.contains("实际模型"))
                assertFalse(diag.contains("private-response-id"))
                assertFalse(diag.contains("first fixture"))
            }
            compose.onNodeWithTag("chat.usage.copy.request/one").performScrollTo().performClick()
            compose.onNodeWithTag("chat.usage.copy.request.confirm").performClick()
            compose.runOnIdle {
                val copied = clipboard().primaryClip?.getItemAt(0)?.text.toString()
                assertTrue(copied.contains("first fixture"))
                assertFalse(copied.contains("second fixture"))
                assertTrue(copied.contains("[REDACTED]"))
                assertFalse(copied.contains("private-fixture"))
            }
            compose.onNodeWithTag("chat.usage.attempt/one").performScrollTo().performClick()
            compose.onNodeWithTag("chat.usage.attempt/two").performScrollTo().performClick()
            compose.onNodeWithTag("chat.usage.copy.request/two").performScrollTo()
            compose.waitForIdle()
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().useBitmap { bmp ->
                File(ctx.cacheDir,"request-copy.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
            }
            compose.onNodeWithTag("chat.usage.copy.request/two").performClick()
            compose.onNodeWithTag("chat.usage.copy.request.confirm").performClick()
            compose.runOnIdle {
                val copied = clipboard().primaryClip?.getItemAt(0)?.text.toString()
                assertTrue(copied.contains("second fixture"))
                assertFalse(copied.contains("first fixture"))
            }
            compose.onNodeWithTag("chat.usage.capture.toggle").performScrollTo().performClick()
            compose.onNodeWithTag("chat.usage.copy.request/two").performScrollTo().assertIsNotEnabled()
        } finally {
            WireRequestDebugBuffer.stop(conversation)
            compose.runOnIdle { clipboard().clearPrimaryClip() }
        }
    }

    private inline fun Bitmap?.useBitmap(block: (Bitmap) -> Unit) {
        val bmp = requireNotNull(this)
        try { block(bmp) } finally { bmp.recycle() }
    }
}
