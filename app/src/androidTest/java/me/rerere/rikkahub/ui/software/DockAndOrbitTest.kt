package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.rikkahub.data.datastore.GlassLab
import me.rerere.rikkahub.ui.components.ai.OrbitPicker
import me.rerere.rikkahub.ui.components.ai.ReasoningOrbit
import me.rerere.rikkahub.ui.pages.software.GlassTabTrack
import me.rerere.rikkahub.ui.pages.software.rememberLensTravel
import me.rerere.rikkahub.ui.pages.software.visual.InfosetEnv
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class DockAndOrbitTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @SdkSuppress(minSdkVersion = 33)
    fun lensAtHalfStepRefractsTheRailButLeavesTheCentreAlone() {
        val base = GlassLab()
        var bend by mutableStateOf(false)
        compose.setContent {
            InfosetVisualTheme(night = true) {
                val page = rememberHazeState()
                val travel = rememberLensTravel(0, still = true)
                LaunchedEffect(travel) { travel.finger.floatValue = .5f }
                Box(Modifier.size(310.dp, 60.dp)) {
                    Box(Modifier.matchParentSize().hazeSource(page).background(Color(0xFF132348)))
                    GlassTabTrack(
                        count = 5,
                        travel = travel,
                        palette = NightPalette,
                        backdrop = page,
                        modifier = Modifier.fillMaxWidth().height(60.dp),
                        tag = "rim",
                        onRelease = { error("Preview cannot navigate") },
                        draft = base.copy(lens = base.lens.copy(
                            displacement = if (bend) 16f else 0f,
                            refraction = if (bend) 1f else 0f,
                            dispersion = if (bend) .18f else 0f,
                        )),
                    ) {
                        // The optical source must include these strokes, not just the uniform page.
                        Canvas(Modifier.fillMaxWidth().height(60.dp)) {
                            val step = 4.dp.toPx()
                            for (x in 0..(size.width / step).toInt()) {
                                drawLine(Color.White, Offset(x * step, 0f), Offset(x * step, size.height), step * .4f)
                            }
                        }
                    }
                }
            }
        }
        fun capture() = compose.onNodeWithTag("rim", useUnmergedTree = true).captureToImage().toPixelMap()
        compose.waitForIdle()
        val before = capture()
        compose.runOnIdle { bend = true }
        compose.waitForIdle()
        val after = capture()
        assertEquals(before.width, after.width)
        assertEquals(before.height, after.height)
        var rimChanges = 0
        for (y in before.height * 4 / 10 until before.height * 6 / 10) {
            for (x in 0 until before.width) {
                val delta = abs(before[x, y].red - after[x, y].red)
                if (x in before.width / 4 until (before.width * 3 / 4)) {
                    assertTrue("Optics leaked into the centre", delta < .025f)
                } else if (delta > .06f) {
                    rimChanges++
                }
            }
        }
        assertTrue("The moving rim lost its rail sample", rimChanges > before.height / 20)
    }

    @Test
    fun sevenNamesRemainInOneLeftColumn() {
        compose.setContent {
            InfosetVisualTheme(night = true, env = InfosetEnv(reducedMotion = true)) {
                val u = LocalDensity.current.density
                Box(Modifier.offset(41.dp, 280.dp).size(48.dp)) {
                    OrbitPicker(
                        ReasoningOrbit(7, 29f * u, u),
                        listOf("关闭", "自动", "低", "中等", "高", "超高", "最大"),
                        selected = 1, hover = null, holding = true, finger = { Offset.Zero },
                        anchor = Offset(65f * u, 304f * u),
                    )
                }
            }
        }
        val names = (0..6).map { i ->
            compose.onNodeWithTag("chat.reasoning.level.$i", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        }
        assertTrue(names.first().width > 0f)
        for ((inner, outer) in names.zipWithNext()) {
            assertEquals(inner.left, outer.left, 1f)
            assertEquals(inner.right, outer.right, 1f)
            assertTrue(outer.bottom <= inner.top)
        }
    }
}
