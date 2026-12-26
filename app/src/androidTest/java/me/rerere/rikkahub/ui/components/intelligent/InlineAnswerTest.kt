package me.rerere.rikkahub.ui.components.intelligent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlin.uuid.Uuid
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.intelligent.*
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class InlineAnswerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun interleavedStreamingLocalEditsReopenAndConfirmedSend() {
        val intro = """
            先算一算
            ```infoset-ui
            {"id":"double","state":{"n":3,"note":"hidden-123"}}
            {"type":"text","label":"结果 ","value":"=2*n"}
            {"type":"button","label":"增加","set":{"n":"=n+1"}}
        """.trimIndent() + "\n"
        val end = """
            {"type":"button","label":"问一下","event":"submit","send":["n"]}
            ```
            再看这里
            ```infoset-ui
            {"id":"next","state":{"n":9}}
            {"type":"text","label":"独立值 ","value":"=n"}
            ```
        """.trimIndent()
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text(intro)))
        val node = MessageNode(messages = listOf(message))
        var conversation by mutableStateOf(Conversation(assistantId = Uuid.random(), messageNodes = listOf(node)))
        var loading by mutableStateOf(true)
        var instance by mutableIntStateOf(0)
        val sent = mutableListOf<String>()
        compose.setContent {
            key(instance) {
                CompositionLocalProvider(LocalSoftwareSurface provides false) {
                    MaterialTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            UiMessageHost(conversation, { emptyMap() }, { action, done ->
                                val change = conversation.applyUiAction(action)
                                change.event?.let { sent.add(it.text) }
                                conversation = change.updated
                                done(true)
                            }) {
                                val source = conversation.messageNodes.single()
                                val row = source.currentMessage
                                val text = (row.parts.single() as UIMessagePart.Text).text
                                InlineAnswer(source, row, 0, text, loading, loading) { raw, _ -> Text(raw) }
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("结果 6").assertExists()
        compose.onNodeWithText("增加").assertIsNotEnabled()
        compose.runOnIdle {
            conversation = conversation.upsertMessage(node.id, message.copy(parts = listOf(UIMessagePart.Text(intro + end))))
            loading = false
        }
        compose.onNodeWithText("增加").performClick()
        compose.onNodeWithText("结果 8").assertExists()
        compose.onNodeWithText("独立值 9").assertExists()
        compose.runOnIdle {
            assertTrue(sent.isEmpty())
            val raw = Json.encodeToString(Conversation.serializer(), conversation)
            conversation = Json.decodeFromString(Conversation.serializer(), raw)
            instance++
        }
        compose.onNodeWithText("结果 8").assertExists()
        compose.onNodeWithText("问一下").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(sent.isEmpty()) }
        compose.onNodeWithText("问一下").performClick()
        compose.onNodeWithText("发送").performClick()
        compose.runOnIdle {
            assertEquals(1, sent.size)
            assertFalse("hidden-123" in sent.single())
            assertTrue("submit" in sent.single())
        }
    }
}
