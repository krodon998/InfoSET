package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import me.rerere.ai.core.MessageRole
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
class OrbitBubbleOutlineTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun previewFollowsBubbleThroughReleaseAndClippedRelayout() {
        var sample by mutableStateOf(OutlineSample(MessageRole.ASSISTANT, LayoutDirection.Ltr, 12))
        var preview by mutableStateOf(false)
        compose.setContent { OrbitOutlineFixture(sample, preview) }
        fun pixels() = compose.onNodeWithTag("orbit.outline").captureToImage().toPixelMap()
        for (case in outlineSamples()) {
            compose.runOnIdle {
                sample = case
                preview = false
            }
            val original = pixels()
            compose.runOnIdle { preview = true }
            val overlay = pixels()
            var interior = 0
            var differences = 0
            for (y in 0 until original.height) {
                for (x in 0 until original.width) {
                    val value = original[x, y].red
                    if (value > .9f) interior++
                    if (abs(value - overlay[x, y].red) > .75f) differences++
                }
            }
            assertTrue("Empty source for $case", interior > 1000)
            assertTrue("$case has $differences mismatched pixels", differences <= 8)
        }
    }
}

private data class OutlineSample(
    val role: MessageRole,
    val direction: LayoutDirection,
    val corner: Int,
    val tall: Boolean = false,
)

private fun outlineSamples() = buildList {
    for (direction in LayoutDirection.entries) {
        for (role in listOf(MessageRole.ASSISTANT, MessageRole.USER)) {
            add(OutlineSample(role, direction, 12))
            add(OutlineSample(role, direction, 16))
            add(OutlineSample(role, direction, 16, tall = true))
            add(OutlineSample(role, direction, 0))
        }
    }
}

@Composable
private fun OrbitOutlineFixture(sample: OutlineSample, preview: Boolean) {
    CompositionLocalProvider(LocalLayoutDirection provides sample.direction) {
        val shape = if (sample.corner == 0) RectangleShape else chatBubbleShape(sample.role, sample.corner.dp)
        val bounds = rememberOrbitBounds(shape)
        val mask = rememberOrbitPreview(bounds)
        Box(Modifier.size(238.dp, 104.dp).background(Color.Black).testTag("orbit.outline")) {
            Box(
                Modifier.align(Alignment.Center)
                    .size(204.dp, 72.dp)
                    .clipToBounds()
                    .wrapContentHeight(align = Alignment.CenterVertically, unbounded = true)
            ) {
                Box(
                    Modifier.fillMaxWidth()
                        .padding(start = 34.dp, end = 10.dp)
                        .height(if (sample.tall) 230.dp else 54.dp)
                        .orbitBounds(bounds)
                        .background(Color.White, shape)
                )
            }
            Canvas(Modifier.matchParentSize().onGloballyPositioned { bounds.track(it) }) {
                if (preview) {
                    drawRect(Color.Black)
                    mask?.let { drawOrbitPreview(it, Color.White, 1f) { drawRect(Color.White) } }
                }
            }
        }
    }
}
