package me.rerere.rikkahub.ui.pages.software

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import org.junit.Assert.*
import org.junit.Test

class SoftwareMotionTest {
    @Test
    fun stillResolvesEveryPropertyImmediately() {
        with(SoftwareMotion.Still) {
            val specs =
                listOf(
                    fastSpatialSpec<Float>(),
                    defaultSpatialSpec<Float>(),
                    slowSpatialSpec<Float>(),
                    fastEffectsSpec<Float>(),
                    defaultEffectsSpec<Float>(),
                    slowEffectsSpec<Float>(),
                )
            assertTrue(specs.all { it is SnapSpec && it.delay == 0 })
        }
    }

    @Test
    fun materialUsesTheSameThreeResponsesAsDrawnControls() {
        val motion = SoftwareMotion.Live
        val press = motion.fastSpatialSpec<Float>() as SpringSpec
        val release = motion.defaultSpatialSpec<Float>() as SpringSpec
        val shared = motion.slowSpatialSpec<Float>() as SpringSpec
        assertEquals(InfosetMotion.press<Float>(), press)
        assertEquals(InfosetMotion.release<Float>(), release)
        assertEquals(InfosetMotion.share<Float>(), shared)
        assertTrue(press.stiffness > release.stiffness && release.stiffness > shared.stiffness)
        assertTrue(shared.dampingRatio >= 1f)
    }

    @Test
    fun boundedEffectsDoNotOvershoot() {
        val motion = SoftwareMotion.Live
        val specs =
            listOf(
                motion.fastEffectsSpec<Float>(),
                motion.defaultEffectsSpec<Float>(),
                motion.slowEffectsSpec<Float>(),
            )
        var previousDuration = 0
        specs.forEach {
            val spec = it as TweenSpec
            assertTrue(spec.durationMillis > previousDuration)
            previousDuration = spec.durationMillis
            var prior = 0f
            for (i in 0..100) {
                val value = spec.easing.transform(i / 100f)
                assertTrue(value in prior..1f)
                prior = value
            }
        }
    }

    @Test
    fun localTravelReversesTheSameDirectionAsNavTravel() {
        assertEquals(1, pageTravelDirection(back = false, rtl = false))
        assertEquals(-1, pageTravelDirection(back = true, rtl = false))
        assertEquals(-1, pageTravelDirection(back = false, rtl = true))
        assertEquals(1, pageTravelDirection(back = true, rtl = true))
    }

    @Test
    fun theChildStaysInFrontOnPushAndReturnInBothDirections() {
        for (rtl in listOf(false, true)) {
            for (back in listOf(false, true)) {
                val motion = pageTravel(back, rtl, still = false)
                assertEquals(back, motion.targetContentZIndex < 0f)
                val reduced = pageTravel(back, rtl, still = true)
                assertEquals(EnterTransition.None, reduced.targetContentEnter)
                assertEquals(ExitTransition.None, reduced.initialContentExit)
            }
        }
    }
}
