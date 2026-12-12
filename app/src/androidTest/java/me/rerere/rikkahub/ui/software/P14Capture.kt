package me.rerere.rikkahub.ui.software

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlinx.coroutines.awaitCancellation
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.ui.pages.software.visual.ShaderFactory
import me.rerere.rikkahub.ui.pages.software.visual.ShaderKind
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Semantics may exist before SurfaceFlinger receives the first image of a newly opened page. */
internal fun ComposeTestRule.awaitUniverseFrame() {
    waitForIdle()
    val fence = CountDownLatch(1)
    runOnIdle {
        val activity = ActivityLifecycleMonitorRegistry.getInstance()
            .getActivitiesInStage(Stage.RESUMED).first { it.hasWindowFocus() || !it.isFinishing }
        val view = activity.window.decorView
        if (Build.VERSION.SDK_INT >= 29 && view.isHardwareAccelerated) {
            view.viewTreeObserver.registerFrameCommitCallback { fence.countDown() }
            view.invalidate()
        } else {
            view.postOnAnimation { view.postOnAnimation { fence.countDown() } }
        }
    }
    check(fence.await(6, TimeUnit.SECONDS)) { "Window did not present a frame" }
    waitForIdle()
}

internal fun ComposeTestRule.reveal(tag: String) {
    val verticalList =
        hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    onNode(verticalList, useUnmergedTree = true).performScrollToNode(hasTestTag(tag))
    onNodeWithTag(tag, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
}

internal data class P14Window(
    val width: Int = 360,
    val height: Int = 740,
    val scale: Float = 1f,
    val night: Boolean = true,
    val reduced: Boolean = false,
    val lowGpu: Boolean = false,
    val noShader: Boolean = false,
) {
    val widthPx = width * 1.5f
    val heightPx = height * 1.5f
}

/**
 * PixelCopy of a real Compose surface at 1.5 px/dp on the 720x1560 test device.
 * No status bar clock, synthetic image processing, or screenshots of input data outside this fixture.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal class P14Capture(private val rule: ComposeContentTestRule) {
    private class Surface(val window: P14Window, val content: @Composable () -> Unit) {
        val nebulaShaders = AtomicInteger()
    }

    private val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "p14-frames")
    private val draws = AtomicInteger()
    private var current by mutableStateOf<Surface?>(null)
    private val names = mutableSetOf<String>()

    init {
        directory.mkdirs()
        File(directory, "frames.jsonl").writeText("")
        File(directory, "idle.txt").writeText("")
        rule.setContent {
            SoftwareVisualHost {
                current?.let { page ->
                    key(page) {
                        val w = page.window
                        val env = Infoset.env.copy(
                            active = !w.lowGpu,
                            fontScale = w.scale,
                            reducedMotion = w.reduced,
                            lowGpu = w.lowGpu,
                            shaders = if (w.noShader || w.lowGpu) {
                                null
                            } else {
                                Infoset.env.shaders?.let { real ->
                                    ShaderFactory { kind, x, y, width, height, time, night ->
                                        real.brush(kind, x, y, width, height, time, night).also { brush ->
                                            if (brush != null &&
                                                kind == ShaderKind.Nebula) {
                                                page.nebulaShaders.incrementAndGet()
                                            }
                                        }
                                    }
                                }
                            },
                        )
                        CompositionLocalProvider(LocalDensity provides Density(1.5f, w.scale)) {
                            InfosetVisualTheme(w.night, env, Infoset.fonts) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Box(
                                        Modifier.requiredSize(w.width.dp, w.height.dp)
                                            .background(Infoset.palette.base)
                                            .testTag("p14.surface")
                                            .drawWithContent {
                                                draws.incrementAndGet()
                                                drawContent()
                                            },
                                    ) {
                                        // Keep these crops independent of the IME. Full-window journeys keep their real keyboard.
                                        InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
                                            page.content()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun show(window: P14Window = P14Window(), content: @Composable () -> Unit) {
        rule.runOnIdle { current = Surface(window, content) }
        rule.waitForIdle()
    }

    fun frame(name: String, target: String? = null, note: String = "", dialog: Boolean = false) {
        require(names.add(name) && name.matches(Regex("[A-Za-z0-9-]+")))
        rule.awaitUniverseFrame()
        val bounds = target?.let {
            rule.onNodeWithTag(it, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        val node = if (dialog) {
            rule.onNode(isDialog(), useUnmergedTree = true)
        } else {
            rule.onNodeWithTag("p14.surface", useUnmergedTree = true)
        }
        val origin = node.fetchSemanticsNode().boundsInRoot.topLeft
        val image = node.assertIsDisplayed().captureToImage().asAndroidBitmap()
        val page = checkNotNull(current)
        val w = page.window
        if (!dialog) {
            check(image.width == w.widthPx.toInt() && image.height == w.heightPx.toInt()) {
                "Clipped $name: ${image.width}x${image.height}"
            }
        }
        File(directory, "InfoSET-Memory-$name.png").outputStream().buffered().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        val evidence = JSONObject()
            .put("nebulaShaderBrushes", page.nebulaShaders.get())
            .put("ime", "suppressed").put("name", name).put("target", target.orEmpty()).put("note", note)
            .put("widthPx", image.width).put("heightPx", image.height)
            .put("dialog", dialog).put("widthDp", w.width).put("heightDp", w.height)
            .put("fontScale", w.scale.toDouble()).put("night", w.night)
            .put("reducedMotion", w.reduced).put("lowGpu", w.lowGpu).put("noShader", w.noShader || w.lowGpu)
        if (bounds != null) {
            val rect = bounds.translate(-origin)
            evidence.put("boundsPx", org.json.JSONArray(listOf(rect.left, rect.top, rect.right, rect.bottom)))
        }
        File(directory, "frames.jsonl").appendText(evidence.toString() + "\n")
    }

    /** Count invalidations of this surface. This check is deliberately separate from device F6. */
    fun checkIdleSurface(name: String) {
        rule.waitForIdle()
        val start = rule.runOnIdle { draws.get() }
        rule.mainClock.advanceTimeBy(1_200L)
        rule.waitForIdle()
        val count = draws.get() - start
        File(directory, "idle.txt").appendText("$name draws=$count intervalTestMs=1200\n")
        check(count == 0) { "$name redrew $count times at rest" }
    }
}
