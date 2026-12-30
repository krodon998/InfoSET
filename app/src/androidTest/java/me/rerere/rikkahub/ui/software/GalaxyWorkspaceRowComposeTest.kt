package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyWorkspaceRow
import me.rerere.rikkahub.ui.pages.software.SoftwareRouteTheme
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real production workbench rows, synthetic labels/counts, no model or database work. */
@RunWith(AndroidJUnit4::class)
class GalaxyWorkspaceRowComposeTest {
    @get:Rule val compose = createComposeRule()

    private data class Sample(val name: String, val count: Int, val status: String)
    private val longStatus =
        "正在整理 · 已处理 12/47 批（共 697 颗星），正在核对本批来源、重复关系与候选归属，已完成的结果会保留，接续剩余批次"
    private val rows = listOf(
        Sample("我们", 1286, "未整理"),
        Sample("当前关注", 697, longStatus),
        Sample("长期板块", 1009, "待审 12"),
        Sample("关于隐", 1381, "已暂停"),
        Sample("关于Aire", 478, "上轮完成"),
        Sample("Infoset设定", 505, "可重试"),
        Sample("其他人事物", 105, "整理中 · 本轮候选已筛选，正在核对来源与归属后继续下一批"),
    )

    private fun show(samples: List<Sample>, narrow: Boolean, opened: MutableList<Int>) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(d.density, if (narrow) 1.7f else 1f),
                LocalDarkMode provides true,
            ) {
                SoftwareRouteTheme(enabled = true, observation = false, bold = false) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                        contentAlignment = Alignment.TopCenter) {
                        Column(
                            (if (narrow) Modifier.width(236.dp) else Modifier.fillMaxWidth())
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("星系 · 7", Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                            samples.forEachIndexed { i, sample ->
                                GalaxyWorkspaceRow(sample.name, "当前 ${sample.count} 颗星", sample.status,
                                    tag = tag(i), onOpen = { opened += i })
                            }
                        }
                    }
                }
            }
        }
    }

    private fun tag(i: Int) = "memory.galaxy.workspace.row/$i"
    private fun node(i: Int, part: String = "") =
        compose.onNodeWithTag(tag(i) + part, useUnmergedTree = true)

    private fun textLayout(i: Int, part: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        node(i, part).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue("Real Text layout must be available", action(layouts))
        }
        return layouts.single()
    }

    private fun verify(i: Int, narrow: Boolean) {
        node(i).performScrollTo()
        node(i, "/name").assertIsDisplayed()
        node(i, "/count").assertIsDisplayed()
        node(i, "/status").assertIsDisplayed()
        val row = node(i).fetchSemanticsNode().boundsInRoot
        val name = node(i, "/name").fetchSemanticsNode().boundsInRoot
        val count = node(i, "/count").fetchSemanticsNode().boundsInRoot
        val status = node(i, "/status").fetchSemanticsNode().boundsInRoot
        val nameText = textLayout(i, "/name")
        val countText = textLayout(i, "/count")
        val statusText = textLayout(i, "/status")
        val inset = with(compose.density) { 12.dp.toPx() }
        assertEquals("Status may use all inner row space", row.width - inset * 2, status.width, 2f)
        assertTrue("Status must never overlap name or count",
            status.top >= maxOf(name.bottom, count.bottom) - 1f)
        listOf("name" to nameText, "count" to countText, "status" to statusText).forEach { (part, layout) ->
            val diagnostic = "row=$i part=$part size=${layout.size} paragraph=${layout.multiParagraph.width}x${layout.multiParagraph.height} " +
                "lines=${layout.lineCount} overflowW=${layout.didOverflowWidth} overflowH=${layout.didOverflowHeight} " +
                "text=${layout.layoutInput.text} final=${layout.getLineEnd(layout.lineCount - 1)}"
            android.util.Log.i("GalaxyLayout", diagnostic)
            // getTextLayoutResult returns the paragraph measured to its incoming
            // max width even when Text deliberately wraps to its narrower actual
            // glyph width. Compose's didOverflowWidth compares those two widths
            // (e.g. row0 "我们": 376px paragraph, 96px actual), not painted glyphs.
            // Check every actual line/glyph against the real measured box.
            assertFalse("Text height cannot be truncated: $diagnostic", layout.didOverflowHeight)
            assertEquals("The complete text must be laid out", layout.layoutInput.text.length,
                layout.getLineEnd(layout.lineCount - 1, visibleEnd = false))
            val tolerance = 1f // subpixel glyph layout and integer measurement
            for (line in 0 until layout.lineCount) {
                assertFalse("Never ellipsize: $diagnostic", layout.isLineEllipsized(line))
                assertTrue("Line $line is fully within measured text width: $diagnostic",
                    layout.getLineLeft(line) >= -tolerance &&
                        layout.getLineRight(line) <= layout.size.width + tolerance)
                assertTrue("Line $line is fully within measured text height: $diagnostic",
                    layout.getLineTop(line) >= -tolerance &&
                        layout.getLineBottom(line) <= layout.size.height + tolerance)
            }
            for (offset in 0 until layout.layoutInput.text.length) {
                val box = layout.getBoundingBox(offset)
                assertTrue("Glyph $offset $box is fully visible: $diagnostic",
                    box.left >= -tolerance && box.right <= layout.size.width + tolerance &&
                        box.top >= -tolerance && box.bottom <= layout.size.height + tolerance)
            }
        }
        if (narrow) {
            assertTrue("Large-font count must reflow instead of squeezing the title",
                count.top >= name.bottom - 1f)
        } else {
            assertEquals("Name should stay readable on one line", 1, nameText.lineCount)
            assertEquals("Count should stay together", 1, countText.lineCount)
            assertEquals("Name and count share the same baseline",
                name.top + nameText.firstBaseline, count.top + countText.firstBaseline, 2f)
            assertTrue("Title and count must not overlap", name.right <= count.left)
            assertEquals("Count is aligned with the right list edge", row.right - inset, count.right, 2f)
        }
        if (i == 1) assertTrue("The complete long task status must wrap", statusText.lineCount > 1)
    }

    @Test
    fun sevenGalaxiesKeepNamesAndCountsAlignedWithFullWidthTaskInformation() {
        val opened = mutableListOf<Int>()
        show(rows, narrow = false, opened = opened)
        captureJourneyWindow("v1258-galaxy-list-normal.png")
        rows.indices.forEach { verify(it, narrow = false) }
        node(1).performScrollTo().performTouchInput { click() }
        node(6).performScrollTo().performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(listOf(1, 6), opened) }
    }

    @Test
    fun narrowPaneAndLargeFontReflowCountAndLongCustomNameWithoutClipping() {
        val opened = mutableListOf<Int>()
        val custom = rows.dropLast(1) + Sample("家里其他人事物与一个非常长的自定义星系名称", 105,
            "正在整理 · 已处理 123/456 批，需核对仍待整理的来源和时间顺序；此前成功归类继续保留")
        show(custom, narrow = true, opened = opened)
        captureJourneyWindow("v1258-galaxy-list-large-font.png")
        custom.indices.forEach { verify(it, narrow = true) }
        assertTrue("A long name must wrap naturally", textLayout(6, "/name").lineCount > 1)
        captureJourneyWindow("v1258-galaxy-list-large-font-bottom.png")
        node(6).performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(6), opened) }
    }
}
