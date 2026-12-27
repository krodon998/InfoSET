package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.data.db.entity.ReadingAnnotationEntity
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.ReadingSection
import me.rerere.rikkahub.ui.software.captureJourneyFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

class ReaderMarkInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val ink = LeafInk(Color.White, Color.Black, Color.White, Color.Blue)
    private val text = "已经划线的文字"
    private fun annotation(actor: String) = ReadingAnnotationEntity(
        "original-mark", actor, "item", 1, "section", 0, text.length, text, null, 1L, 1L,
    )

    @Test fun tappingExistingOwnMarkReopensSameChoiceAndPreservesIdentity() {
        val original = annotation(INFOSET_USER_ACTOR_ID)
        var shown: ReadingAnnotationEntity? = null
        var shape: ReaderMark? = null
        var commented: String? = null
        compose.setContent {
            var choice by remember { mutableStateOf<ReaderChoice?>(null) }
            var mark by remember { mutableStateOf(ReaderMark()) }
            Column {
                AnnotatableLeaf(ReadingSection("section", null, text, 0), ReaderLeaf(0, 0, text.length),
                    AnnotatedString(text), TextStyle(fontSize = 20.sp), listOf(original), { mark }, choice,
                    mark, ink, select = {}, show = { item, selected -> shown = item; choice = selected },
                    tap = {}, modifier = Modifier.testTag("reader.mark.target"), existingSelection = choice != null)
                if (choice != null) ChoiceBar(ink, mark, { value -> value?.let { mark = it; shape = it } },
                    copy = {}, mark = { mark = it; shape = it }, note = { commented = shown?.annotationId },
                    share = {}, modifier = Modifier)
            }
        }
        compose.onNodeWithTag("reader.mark.target").performTouchInput { click(center) }
        compose.captureJourneyFrame("dot-life-09-reader-existing-mark.png")
        Thread.sleep(900)
        compose.onNodeWithText("波浪线").assertIsDisplayed().performClick()
        compose.captureJourneyFrame("dot-life-10-reader-mark-shape.png")
        Thread.sleep(900)
        compose.onNodeWithContentDescription("保存粉色标记").performClick()
        compose.onNodeWithText("段评").performClick()
        compose.runOnIdle {
            assertEquals(original, shown)
            assertEquals(ReaderMark(1, 2), shape)
            assertEquals(original.annotationId, commented)
        }
    }

    @Test fun partnerMarkCanBeCommentedButHasNoAppearanceControls() {
        val original = annotation("partner")
        var shown: ReadingAnnotationEntity? = null
        var commented = false
        compose.setContent {
            var choice by remember { mutableStateOf<ReaderChoice?>(null) }
            Column {
                AnnotatableLeaf(ReadingSection("section", null, text, 0), ReaderLeaf(0, 0, text.length),
                    AnnotatedString(text), TextStyle(fontSize = 20.sp), listOf(original), { ReaderMark() }, choice,
                    null, ink, select = {}, show = { item, selected -> shown = item; choice = selected },
                    tap = {}, modifier = Modifier.testTag("reader.partner.target"), existingSelection = choice != null)
                if (choice != null) ChoiceBar(ink, null, {}, {}, {}, { commented = true }, {}, Modifier, canStyle = false)
            }
        }
        compose.onNodeWithTag("reader.partner.target").performTouchInput { click(center) }
        compose.captureJourneyFrame("dot-life-11-reader-partner-mark.png")
        Thread.sleep(900)
        compose.onNodeWithText("划线评").assertDoesNotExist()
        compose.onNodeWithText("直线").assertDoesNotExist()
        compose.onNodeWithText("段评").performClick()
        compose.runOnIdle { assertNotNull(shown); assertEquals(original, shown); assertEquals(true, commented) }
    }

    @Test fun finalGlyphOfSecondLeafRetainsFullOriginalAnnotationRange() {
        val original = annotation(INFOSET_USER_ACTOR_ID)
        val second = ReaderLeaf(0, 2, text.length)
        var shown: ReadingAnnotationEntity? = null
        var actual: ReaderRange? = null
        compose.setContent {
            AnnotatableLeaf(ReadingSection("section", null, text, 0), second,
                AnnotatedString(text.substring(second.start)), TextStyle(fontSize = 20.sp),
                listOf(original), { ReaderMark() }, null, null, ink,
                select = {}, show = { note, choice -> shown = note; actual = choice.range },
                tap = {}, modifier = Modifier.testTag("reader.second.leaf"))
        }
        compose.onNodeWithTag("reader.second.leaf").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(this.width - 2f, center.y))
        }
        compose.runOnIdle {
            assertEquals(original, shown)
            assertEquals(ReaderRange(0, 0, text.length), actual)
        }
    }

}
