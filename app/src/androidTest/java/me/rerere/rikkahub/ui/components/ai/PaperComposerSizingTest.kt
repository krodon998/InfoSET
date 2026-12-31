package me.rerere.rikkahub.ui.components.ai

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PaperComposerSizingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun realFontWidthsNotUtf16Counts() {
        var results: List<Boolean> = emptyList()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                val measurer = rememberTextMeasurer()
                val style = paperComposerTextStyle(TextStyle.Default)
                val width = paperComposerCompactTextWidth(LocalDensity.current, 320, false)
                val checked = listOf(
                    shouldStackPaperComposer("i".repeat(20), width, style, measurer),
                    shouldStackPaperComposer("星".repeat(20), width, style, measurer),
                    shouldStackPaperComposer("短\n句", width, style, measurer),
                    shouldStackPaperComposer("", width, style, measurer),
                    shouldStackPaperComposer("你好Hello", 40, style, measurer),
                )
                SideEffect { results = checked }
            }
        }
        compose.runOnIdle { assertEquals(listOf(false, true, true, false, true), results) }
    }

    @Test fun actualLargeFontAndQuickActionSlotReduceAvailableInlineSpace() {
        var normal = false
        var enlarged = false
        var narrow = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                val density = LocalDensity.current
                val style = paperComposerTextStyle(TextStyle.Default)
                val measurer = rememberTextMeasurer()
                val width = paperComposerCompactTextWidth(density, 320, false)
                val withQuick = paperComposerCompactTextWidth(density, 320, true)
                val text = "今天天气真的很好Hello"
                val normalValue = shouldStackPaperComposer(text, width, style, measurer)
                val narrowValue = shouldStackPaperComposer(text, withQuick, style, measurer)
                SideEffect {
                    normal = normalValue; narrow = narrowValue
                    assertEquals(48, width - withQuick)
                }
            }
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                val measurer = rememberTextMeasurer()
                val style = paperComposerTextStyle(TextStyle.Default)
                val width = paperComposerCompactTextWidth(LocalDensity.current, 320, false)
                val largeValue = shouldStackPaperComposer("今天天气真的很好Hello", width, style, measurer)
                SideEffect { enlarged = largeValue }
            }
        }
        compose.runOnIdle {
            assertFalse(normal)
            // Narrower quick-action slot may wrap, large text certainly must.
            assertTrue(narrow)
            assertTrue(enlarged)
        }
    }
}
