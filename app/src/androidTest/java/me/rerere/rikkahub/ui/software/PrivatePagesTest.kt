package me.rerere.rikkahub.ui.software

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.ui.pages.software.PrivatePages
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PrivatePagesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun receiptWithoutPrivateText() {
        val actor = Uuid.random()
        val app = ApplicationProvider.getApplicationContext<Context>()
        val journal = DeviceJournal.open(app, VaultBrainBinding(actor, Uuid.random(), "test", "device"))
        val manifest = journalHash("test-only")
        val rows = (1..30).map { n ->
            buildJsonObject {
                put("id", UUID.randomUUID().toString())
                put("source_tag", "AIRE-JRN-样本 $n+08")
                put("createdAt", 1700000000000L + n)
                put("category", "journal")
                put("title", "测试页 $n")
                put("body", "fixture body $n")
                put("digest", journalHash("fixture body $n"))
            }
        }
        runBlocking {
            receiveLegacy(journal, manifest, 30, { offset ->
                buildJsonObject {
                    put("count", 30)
                    put("offset", offset)
                    put("manifest", manifest)
                    put("rows", JsonArray(rows.drop(offset).take(4)))
                }
            }) {}
        }
        compose.setContent { PrivatePages(actor, null) {} }
        fun awaitText(s: String) {
            compose.waitUntil(10000L) { compose.onAllNodesWithText(s).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.waitUntil(10000L) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("#29")
        awaitText("Aire 的私密日记")
        compose.onNodeWithText("测试页 29").assertDoesNotExist()
        compose.onNodeWithText("Aire 的私密日记").performClick()
        awaitText("已迁入，正文摘要一致")
        compose.onNodeWithText("fixture body 29").assertDoesNotExist()
        compose.onNodeWithText("AIRE-JRN-样本 29+08").assertDoesNotExist()
    }
}
