package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.AtomDetailScreen
import me.rerere.rikkahub.ui.pages.software.visual.InfosetEnv
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP9DetailTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun archiveSpecimenInDayModeKeepsMarkdownAndReturnActionsAtLargeScale() {
        val atom = MemoryAtom(
            id = "p14-document",
            memoryId = "test:p14",
            topic = "同一份档案里的原文",
            statement = "一段来自文档的记忆。",
            sourceKind = "MARKDOWN",
            sourceRef = "archive.md#original",
            createdAt = 1L,
            updatedAt = 1L,
        )
        val opened = mutableListOf<Pair<String, String>>()
        var backs = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                InfosetVisualTheme(night = false, env = InfosetEnv(reducedMotion = true, fontScale = 2f)) {
                    AtomDetailScreen(
                        memoryId = atom.memoryId,
                        atom = atom,
                        snapshot = UniverseSnapshot.empty(atom.memoryId),
                        focusedGalaxyId = null,
                        coreResult = null,
                        onBack = { backs++ },
                        onEdit = { error("Markdown must open its source document") },
                        onDelete = {},
                        onLocateInGalaxy = {},
                        onOpenMarkdownSource = { memory, source -> opened.add(memory to source) },
                        onOpenChatSource = { _, _ -> },
                        modifier = androidx.compose.ui.Modifier.width(360.dp).height(640.dp),
                        fromArchive = true,
                    )
                }
            }
        }

        compose.onNodeWithTag("memory.atom.detail.end").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("在文档中编辑").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("返回档案").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf(atom.memoryId to "archive.md#original"), opened)
            assertEquals(1, backs)
        }
    }

    @Test
    fun u4_longDetailKeepsTopAndBottomReachableAtTwoHundredPercentFontScale() {
        var source = ""
        val body = buildString {
            repeat(500) { index ->
                append("第")
                append(index)
                append("段：这是一段用于 P9 长正文滚动验收的记忆内容。")
                append('\n')
            }
        }
        val atom =
            MemoryAtom(
                id = "p9-long",
                memoryId = "test:p9-long",
                statement = body,
                topic = "P9 一万字长正文",
                occurredAt = 1_900_000_000_000L,
                sourceKind = "CHAT",
                sourceRef = "conversation#message",
                importance = .8,
                stability = .7,
                confidence = .9,
                createdAt = 1L,
                updatedAt = 1L,
            )

        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 2f),
            ) {
                InfosetVisualTheme(night = true) {
                    AtomDetailScreen(
                        memoryId = atom.memoryId,
                        atom = atom,
                        snapshot = UniverseSnapshot.empty(atom.memoryId),
                        focusedGalaxyId = null,
                        coreResult = null,
                        onBack = {},
                        onEdit = {},
                        onDelete = {},
                        onLocateInGalaxy = {},
                        onOpenMarkdownSource = { _, _ -> },
                        onOpenChatSource = { window, message -> source = "$window#$message" },
                        modifier =
                        androidx.compose.ui.Modifier
                            .width(360.dp)
                            .height(640.dp),
                    )
                }
            }
        }

        compose.onNodeWithTag("memory.atom.detail.topbar").assertIsDisplayed()
        compose.onNodeWithTag("memory.atom.detail.actions").assertIsDisplayed()
        compose.onNodeWithTag("memory.atom.detail.end").performScrollTo()
        compose.onNodeWithTag("memory.atom.detail.end").assertIsDisplayed()
        compose.onNodeWithTag("memory.atom.detail.topbar").assertIsDisplayed()
        compose.onNodeWithTag("memory.atom.detail.actions").assertIsDisplayed()
        compose.onNodeWithTag("memory.atom.chatSource").performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals("conversation#message", source) }
    }
}
