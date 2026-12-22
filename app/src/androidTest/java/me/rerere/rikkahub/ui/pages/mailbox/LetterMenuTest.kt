package me.rerere.rikkahub.ui.pages.mailbox

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LetterMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test fun starAndUnstarNeverTriggerOtherActions() {
        var marked by mutableStateOf(false)
        var readable by mutableStateOf(true)
        var closed = 0
        val others = mutableListOf<String>()
        compose.setContent {
            SoftwareVisualHost {
                Column {
                    LetterMenuActions(LetterStar(marked) { marked = !marked }, readable, { closed++ },
                        { others += "reply" }, { others += "share" }, { others += "delete" })
                }
            }
        }
        compose.onNodeWithText("收藏").performClick()
        compose.onNodeWithText("取消收藏").performClick()
        compose.onNodeWithText("收藏").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(2, closed)
            assertEquals(emptyList<String>(), others)
            readable = false
        }
        compose.onNodeWithText("收藏").assertIsNotEnabled()
        compose.runOnIdle { readable = true }
        listOf("回信", "分享", "删除").forEach { compose.onNodeWithText(it).performClick() }
        compose.runOnIdle { assertEquals(listOf("reply", "share", "delete"), others) }
    }
}
