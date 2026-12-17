package me.rerere.rikkahub.ui.components.ai

import me.rerere.rikkahub.ui.components.message.aperture
import me.rerere.rikkahub.ui.components.message.OrbitContact
import me.rerere.rikkahub.ui.components.message.lensRupture
import me.rerere.rikkahub.ui.components.message.orbitHandoff
import me.rerere.rikkahub.ui.components.message.ORBIT_HANDOFF
import me.rerere.rikkahub.ui.components.message.orbitFieldGeometry
import me.rerere.rikkahub.ui.components.message.focus
import androidx.compose.ui.geometry.Offset
import me.rerere.rikkahub.ui.components.message.orbitSlots
import me.rerere.rikkahub.ui.components.message.orbitSelection
import me.rerere.rikkahub.ui.pages.chat.timelinePosition
import me.rerere.rikkahub.ui.pages.software.universe.archiveEdge
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatInputHoldTargetTest {
    private val buttonSize = 48f
    private val gap = 10f

    @Test
    fun `release on send button sends normally`() {
        assertEquals(
            SendHoldTarget.SEND,
            resolveSendHoldTarget(19f, 19f, buttonSize, gap, queueVisible = true),
        )
    }

    @Test
    fun `release on clock queues without requesting api`() {
        val clockTop = holdPopupTop(buttonSize, gap)

        assertEquals(
            SendHoldTarget.QUEUE,
            resolveSendHoldTarget(19f, clockTop + 19f, buttonSize, gap, queueVisible = true),
        )
    }

    @Test
    fun `popup visual top uses the same local origin as hit testing`() {
        assertEquals(-58f, holdPopupTop(buttonSize, gap), 0f)

        val choicesHeight = 48f * 7
        assertEquals(-346f, holdPopupTop(choicesHeight, gap), 0f)
    }

    @Test
    fun `release between or outside choices does nothing`() {
        assertEquals(
            SendHoldTarget.NONE,
            resolveSendHoldTarget(19f, -5f, buttonSize, gap, queueVisible = true),
        )
        assertEquals(
            SendHoldTarget.NONE,
            resolveSendHoldTarget(60f, -29f, buttonSize, gap, queueVisible = true),
        )
    }

    @Test
    fun `stop button never exposes queue target`() {
        assertEquals(
            SendHoldTarget.NONE,
            resolveSendHoldTarget(19f, -29f, buttonSize, gap, queueVisible = false),
        )
    }

    @Test
    fun `reasoning release maps top and bottom rows`() {
        val choices = 7
        val rowHeight = 48f
        val popupTop = holdPopupTop(rowHeight * choices, gap)

        assertEquals(
            0,
            resolveReasoningHoldIndex(58f, popupTop + 21f, 116f, rowHeight, choices, gap),
        )
        assertEquals(
            choices - 1,
            resolveReasoningHoldIndex(58f, -gap - 21f, 116f, rowHeight, choices, gap),
        )
    }

    @Test
    fun `reasoning release outside choices does nothing`() {
        assertNull(resolveReasoningHoldIndex(140f, -31f, 116f, 42f, 7, gap))
        assertNull(resolveReasoningHoldIndex(58f, -5f, 116f, 42f, 7, gap))
    }

    @Test
    fun `enter only sends a committed nonempty draft when enabled`() {
        assertEquals(false, shouldSendOnKeyboardAction(sendOnEnter = true, empty = false, composing = true))
        assertEquals(true, shouldSendOnKeyboardAction(sendOnEnter = true, empty = false, composing = false))
        assertEquals(false, shouldSendOnKeyboardAction(sendOnEnter = false, empty = false, composing = false))
        assertEquals(false, shouldSendOnKeyboardAction(sendOnEnter = true, empty = true, composing = false))
    }

    @Test
    fun `the glass edge stays inside the same hit region during a hold`() {
        assertEquals(SendHoldTarget.SEND, resolveSendHoldTarget(46f, 43f, buttonSize, gap, true))
        assertEquals(SendHoldTarget.QUEUE, resolveSendHoldTarget(46f, -54f, buttonSize, gap, true))
        assertEquals(SendHoldTarget.NONE, resolveSendHoldTarget(49f, 43f, buttonSize, gap, true))
    }

    @Test
    fun orbitHitFollowsDistanceInEveryDirectionAndDensity() {
        for (scale in listOf(1f, 2.75f, 3.5f)) {
            for (count in 2..7) {
                val orbit = ReasoningOrbit(count, 31f * scale, scale)
                repeat(count) { index ->
                    val r = orbit.radius(index)
                    assertEquals(index, orbit.hit(0f, -r))
                    assertEquals(index, orbit.hit(r, 0f))
                    assertEquals(index, orbit.hit(.8f * r, -.6f * r))
                }
                assertNull(orbit.hit(0f, 0f))
                assertNull(orbit.hit(orbit.extent, 0f))
                assertEquals(0, orbit.hit(-orbit.radius(0), 0f))
                assertEquals(0, orbit.hit(0f, orbit.radius(0)))
                assertNull(orbit.hit(Float.NaN, 0f))
            }
        }
    }

    @Test
    fun focusRetargetCannotProduceNegativeOrUnboundedPadding() {
        for (input in listOf(-.01f, -1f, Float.NEGATIVE_INFINITY, Float.NaN, 0f, Float.POSITIVE_INFINITY)) {
            assertEquals(0f, safeComposerInset(input), 0f)
        }
        assertEquals(7f, safeComposerInset(7f), 0f)
        assertEquals(16f, safeComposerInset(17f), 0f)
    }

    @Test
    fun copyAndDeleteAreSatellitesEvenAtWindowEdges() {
        for (u in listOf(1f, 2.75f, 3.5f)) {
            val w = 340f * u
            val h = 475f * u
            for (x in listOf(0f, w * .5f, w)) for (y in listOf(0f, h * .5f, h)) {
                val pole = Offset(x, y)
                val points = orbitSlots(pole, w, h, u, 10)
                assertEquals(10, points.size)
                assertNull(orbitSelection(pole, points, 37f * u))
                points.forEachIndexed { i, at ->
                    assertTrue(at.x in (35f * u)..(w - 35f * u))
                    assertTrue(at.y in (51f * u)..(h - 51f * u))
                    assertEquals(i, orbitSelection(at, points, 37f * u))
                    for (j in 0 until i) assertTrue((at - points[j]).getDistance() >= 65.9f * u)
                }
            }
        }
    }

    @Test
    fun orbitalPreviewReversesAndLetsGoInTheDeadZone() {
        val pole = Offset(174f, 252f)
        val slots = orbitSlots(pole, 348f, 504f, 1f, 10)
        for (i in slots.indices + slots.indices.reversed()) {
            assertEquals(i, orbitSelection(slots[i], slots, 37f))
            assertNull(orbitSelection(pole, slots, 37f))
        }
        assertNull(orbitSelection(Offset(Float.NaN, 0f), slots, 37f))
    }

    @Test
    fun shortViewportStillHasDistinctTargets() {
        for (u in listOf(1f, 2.625f)) {
            val w = 480f * u
            val h = 214f * u
            for (pole in listOf(Offset.Zero, Offset(w / 2f, h / 2f), Offset(w, h))) {
                val slots = orbitSlots(pole, w, h, u, 10)
                assertEquals(10, slots.size)
                assertNull(orbitSelection(pole, slots, 37f * u))
                slots.forEachIndexed { i, slot ->
                    assertTrue(slot.x in 35f * u..w - 35f * u)
                    assertTrue(slot.y in 35f * u..h - 35f * u)
                    assertEquals(i, orbitSelection(slot, slots, 37f * u))
                    for (j in 0 until i) assertTrue((slot - slots[j]).getDistance() >= 60f * u)
                }
            }
        }
    }

    @Test
    fun resumeLocatesTheLiveTailAndFallsBackToTheFooterForRemovedRows() {
        assertEquals(22, timelinePosition(64, 22, -1, 69))
        assertEquals(66, timelinePosition(64, -1, 2, 69))
        assertEquals(68, timelinePosition(64, -1, -1, 69))
        assertEquals(0, timelinePosition(0, -1, -1, 0))
    }

    @Test
    fun archiveEdgeKeepsTheReadingBandStillAndBothEndsSymmetric() {
        assertEquals(0f, archiveEdge(.4f), 0f)
        assertTrue(archiveEdge(.1f) > archiveEdge(.2f))
        for (i in -20..120) {
            val f = i / 100f
            assertTrue(archiveEdge(f) in 0f..1f)
            assertEquals(archiveEdge(f), archiveEdge(1f - f), .00001f)
        }
    }

    @Test fun glassActionsSurroundThePressedBubbleAndAvoidItsText() {
        for (d in listOf(1f,2.75f,3.5f)) for (width in listOf(340,395,452)) {
            val w=width*d
            val h=708*d
            for (y in listOf(.20f,.51f,.86f)) for(n in 7..10) {
                val pole=Offset(w*.44f,h*y)
                val bubble=androidx.compose.ui.geometry.Rect(d*16,h*y-21*d,w*.77f,h*y+23*d)
                val field=orbitFieldGeometry(pole,w,h,d,n,bubble)
                assertEquals(n,field.slots.size)
                assertEquals(field,orbitFieldGeometry(pole,w,h,d,n,bubble))
                assertTrue(field.slots.any { it.y > pole.y })
                assertTrue(field.slots.any { it.y < pole.y })
                field.slots.forEachIndexed { index,p ->
                    assertTrue(!bubble.inflate(d*27).contains(p))
                    assertEquals(index,orbitSelection(p,field.slots,37*d))
                    val caption=field.focus(index,d)
                    assertTrue((caption-p).getDistance()>65*d)
                    assertTrue(caption.x in 55*d .. (w-55*d))
                }
            }
        }
    }

    @Test
    fun planetStaysWherePressedWithEveryGlassTargetClear() {
        for (d in listOf(1f, 2.625f, 3.5f)) {
            val w = 390f * d
            val h = 780f * d
            for (y in listOf(.13f, .47f, .8f)) {
                val pole = Offset(w * .4f, h * y)
                val rect =
                    androidx.compose.ui.geometry.Rect(
                        16f * d,
                        pole.y - 21f * d,
                        w * .8f,
                        pole.y + 21f * d,
                    )
                val field = orbitFieldGeometry(pole, w, h, d, 10, rect)
                val sky = field.aperture(pole, d)
                assertEquals(sky, field.aperture(pole, d))
                assertTrue(sky.radius >= 32f * d)
                assertTrue(sky.center.y + sky.radius < h - 63f * d)
                assertTrue(sky.center.y - sky.radius > 37f * d)
                assertEquals(pole, sky.center)
                field.slots.forEachIndexed { index, slot ->
                    assertTrue((slot - sky.center).getDistance() >= sky.radius + 36f * d)
                    val label = field.focus(index, d, sky)
                    assertTrue((label - sky.center).getDistance() > sky.radius + 19f * d)
                    assertEquals(index, orbitSelection(slot, field.slots, 37f * d))
                }
            }
        }
    }

    @Test
    fun fullHeightMessageStillHasAPreview() {
        val pole = Offset(150f, 120f)
        val rect = androidx.compose.ui.geometry.Rect(0f, 0f, 300f, 240f)
        val field = orbitFieldGeometry(pole, 300f, 240f, 1f, 7, rect)
        assertEquals(pole, field.aperture(pole, 1f).center)
        assertEquals(7, field.slots.size)
    }

    @Test
    fun fingerCanDriftBeforeLongPressWithoutMovingThePlanet() {
        val contact = OrbitContact()
        val start = Offset(82f, 179f)
        contact.down = start
        contact.finger = start + Offset(8f, -4f)
        contact.open()
        contact.finger = Offset(182f, 384f)
        assertEquals(start, contact.origin)
        contact.down = null
        assertEquals(start, contact.origin)
    }

    @Test
    fun edgesScaleOnlyTheOrbitAndNeverMoveItsCenter() {
        for (d in listOf(1f, 2.75f, 3.5f)) {
            val w = 338f * d
            val h = 493f * d
            for (x in listOf(14f * d, w - 18f * d)) for (y in listOf(13f * d, h - 24f * d)) {
                val pole = Offset(x, y)
                val field = orbitFieldGeometry(pole, w, h, d, 10)
                val globe = field.aperture(pole, d)
                assertEquals(pole, globe.center)
                assertTrue(globe.radius in (14f * d)..(21f * d))
                assertNull(orbitSelection(pole, field.slots, 37f * d))
            }
        }
    }

    @Test
    fun allOtherLensesFinishPoppingBeforeThePlanetResponds() {
        for (i in 0..9) for (distance in listOf(0f, 79f, 176f, 270f, 705f)) {
            assertEquals(0f, lensRupture(0f, distance, i), 0f)
            assertEquals(1f, lensRupture(ORBIT_HANDOFF, distance, i), 0f)
        }
        assertTrue(lensRupture(.12f, 71f, 1) > lensRupture(.12f, 246f, 2))
        assertEquals(0f, orbitHandoff(ORBIT_HANDOFF), 0f)
        assertEquals(1f, orbitHandoff(1f), 0f)
    }
}
