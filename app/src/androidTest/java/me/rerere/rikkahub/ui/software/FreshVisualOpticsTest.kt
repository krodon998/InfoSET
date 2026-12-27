package me.rerere.rikkahub.ui.software

import android.graphics.Color as NativeColor
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyMorphologyCode
import me.rerere.rikkahub.ui.pages.software.universe.spectralEmulsion
import org.junit.Rule
import org.junit.Test

/** After-only: exercise real RuntimeShader/AGSL hardware pixels, not just its constructor. */
class FreshVisualOpticsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun filmChangesPixelsForThemeAndTilt() {
        check(Build.VERSION.SDK_INT >= 33)
        val shots = P14Capture(compose)
        fun expose(night: Boolean, tilted: Boolean, name: String): IntArray {
            val base = if (night) Color(0xff101522) else Color(0xfff0f2f5)
            val angleSin = if (tilted) .86f else 0f
            val angleCos = if (tilted) .51f else 1f
            shots.show(P14Window(night = night)) {
                val film = remember(night) {
                    checkNotNull(spectralEmulsion(night)) { "Fresh AGSL did not compile" }
                }
                Canvas(Modifier.fillMaxSize().testTag("fresh.optical.test")) {
                    drawRect(base)
                    drawIntoCanvas {
                        val native = it.nativeCanvas
                        check(native.isHardwareAccelerated) { "Shader test requires the real hardware Canvas path" }
                        film.expose(native, center.x, center.y, size.width * .8f, center.x, center.y,
                            1f, .63f, 1f, 0f, 0f, 0f, angleCos, angleSin,
                            0f, -angleSin, angleCos, NativeColor.rgb(115,151,212),
                            GalaxyMorphologyCode.SPIRAL, .48f, 1f)
                    }
                }
            }
            compose.awaitUniverseFrame()
            val bitmap = compose.onNodeWithTag("fresh.optical.test").captureToImage().asAndroidBitmap()
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val bg = pixels.first()
            check(pixels.count { p -> colorDistance(p, bg) > 20 } > pixels.size / 50) {
                "RuntimeShader produced no substantial nonbackground pixels"
            }
            captureJourneyWindow("fresh-optics-$name.png")
            return pixels
        }
        val face = expose(true, false, "night-face")
        val tilted = expose(true, true, "night-tilt")
        check(face.size == tilted.size)
        check(face.indices.count { colorDistance(face[it], tilted[it]) > 15 } > face.size / 50) {
            "Changing the viewing frame did not alter optical result"
        }
        expose(false, false, "day-face")
    }

    private fun colorDistance(a: Int, b: Int): Int =
        kotlin.math.abs(NativeColor.red(a) - NativeColor.red(b)) +
            kotlin.math.abs(NativeColor.green(a) - NativeColor.green(b)) +
            kotlin.math.abs(NativeColor.blue(a) - NativeColor.blue(b))
}
