package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.ai.ledgerDocument
import me.rerere.rikkahub.data.ai.ledgerFact
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxyRecordTest {
    @Test fun pivotMovesBehindTheDustOnTheSameCameraOrbit() {
        val rig = RecordRig()
        val view = UniverseCamera(0f, 0f)
        val face = view.pose().frontDisc(GalaxyPlane("one"))
        view.applyPose(face)
        rig.project(view, "one", 720f, 720f, false)
        val front = rig.hubDepth()
        assertTrue(front > 0f)
        val (pivot,bend,tip) = rig.armLandmarks()
        assertTrue(pivot.x > 360f && pivot.y < 360f)
        assertTrue(bend.x > pivot.x && bend.y > 360f)
        assertTrue(tip.x < bend.x && tip.y > bend.y)
        view.applyPose(face.copy(pitch = face.pitch + Math.PI.toFloat() / 2f))
        rig.project(view, "one", 720f, 720f, true)
        val side = rig.armLandmarks()
        // The stylus and bearing have finite but small thickness; their
        // actual projections collapse along the same line as the disc.
        assertTrue(side.maxOf { it.y } - side.minOf { it.y } < 32f)
        view.applyPose(face.copy(yaw = face.yaw + Math.PI.toFloat(), pitch = -face.pitch))
        rig.project(view, "one", 720f, 720f, true)
        assertEquals(-front, rig.hubDepth(), .002f)
    }

    @Test fun miniatureDiscIsActuallyFaceOnForEveryGalaxy() {
        for (i in 0 until 150) {
            val plane = GalaxyPlane("galaxy-$i")
            val face = CameraPose(0f, 0f, 1.2f, 0f, 0f, 0f).frontDisc(plane)
            val frame = DiscFrame()
            frame.update(plane, face.yaw, face.pitch, 0f, 0f, 0f)
            assertEquals(1f, kotlin.math.abs(frame.n[2]), .0001f)
            assertEquals(0f, frame.n[0], .0001f)
            assertEquals(0f, frame.n[1], .0001f)
        }
    }

    @Test fun aNewRecordHasAReadableFaceWithoutChangingScaleOrThePinchBearing() {
        for (i in 0 until 150) {
            val plane = GalaxyPlane("galaxy-$i")
            val start = CameraPose(.21f*i, .19f*i, 1.3f, 0f, 0f, 0f)
            val manual = GalaxyLens(0f,0f,0f,.5f,0f)
            val selected = GalaxyLens(0f,0f,0f,.5f,0f,plane)
            val exact = manual.closeUp(start)
            val end = selected.closeUp(start)
            assertEquals(start.yaw, exact.yaw, 0f)
            assertEquals(start.pitch, exact.pitch, 0f)
            assertEquals(exact.zoom, end.zoom, 0f)
            val frame = DiscFrame()
            frame.update(plane, end.yaw, end.pitch, 0f, 0f, 0f)
            assertTrue(kotlin.math.abs(frame.n[2]) >= .879f)
            frame.update(plane, start.yaw, start.pitch, 0f, 0f, 0f)
            if (kotlin.math.abs(frame.n[2]) >= .88f) assertEquals(exact, end)
        }
    }

    @Test fun skyDepthTracksCrossingsWithoutAllocatingOrReindexingAtoms() {
        val depth = SkyDepth(3)
        val ids = depth.backToFront(floatArrayOf(.2f, -.5f, .1f))
        assertEquals(listOf(1, 2, 0), ids.toList())
        assertTrue(ids === depth.backToFront(floatArrayOf(-.8f, .1f, .1f)))
        assertEquals(listOf(0, 1, 2), ids.toList())
    }

    @Test fun catchAReboundingRecordAndChangeDirection() {
        assertEquals(.42f, RecordTurnPolicy.progressFrom(.42f, 0f, 400f), .0001f)
        assertEquals(.17f, RecordTurnPolicy.progressFrom(.42f, 65f, 400f), .0001f)
        assertTrue(RecordTurnPolicy.release(.34f, 2f))
        assertFalse(RecordTurnPolicy.release(.66f, -2f))
        assertFalse(RecordTurnPolicy.release(.08f, 20f))
        assertTrue(RecordTurnPolicy.release(.88f, -20f))
        assertFalse(RecordTurnPolicy.release(.49f, Float.NaN))
    }

    private val a = MemoryAtom("a", "home", "先读一封信", createdAt = 1, updatedAt = 1)
    private val b = a.copy(id = "b", statement = "晚上继续看星图")
    private val c = a.copy(id = "c", statement = "保留原文")
    private val page = ledgerDocument("我们", "basis", listOf(c, b, a).map { requireNotNull(it.ledgerFact()) })

    @Test
    fun recordCentreIsTheMidpointOfTheUncoveredRectangle() {
        // 900 px viewport, 56 px top chrome, 240 px measured footer (includes dock).
        val offset = RecordViewportPolicy.verticalShift(900, 56, 240)
        assertEquals(-92f, offset, .001f)
        assertEquals((56f + (900f - 240f)) / 2f, 900f / 2f + offset, .001f)
        assertEquals(0f, RecordViewportPolicy.verticalShift(900, 80, 80), .001f)
        // Large text makes the actual reserved lower region larger; never hardcode an offset.
        assertEquals(-162f, RecordViewportPolicy.verticalShift(900, 56, 380), .001f)
    }

    @Test
    fun noOpticalShiftBeforeLayoutOrWhenTheAvailableRectangleCollapses() {
        assertEquals(0f, RecordViewportPolicy.verticalShift(0, 56, 240), .001f)
        assertEquals(0f, RecordViewportPolicy.verticalShift(900, 56, 0), .001f)
        assertEquals(0f, RecordViewportPolicy.verticalShift(300, 56, 280), .001f)
    }

    @Test
    fun lyricsFollowLedgerOrderAndUseOnlyCurrentMembers() {
        val other = a.copy(id = "other")
        assertEquals(listOf(c, a), recordLyrics(page, listOf(a, other, c)))
        assertEquals(listOf(b, a), recordLyrics(page, listOf(a, b, c.copy(memoryId = "different"))))
    }

    @Test
    fun lyricsResolveMultiSourceProofAndRejectReplacedOrScopedEvidence() {
        val multi = a.copy(sourceKind = "CHAT", sourceRef = "thread#one")
        val primary = "CHAT" to "thread#one"
        val sources = setOf(primary, "CHAT" to "thread#two")
        val selected = requireNotNull(multi.ledgerFact(sources))
        val ledger = ledgerDocument("我们", "basis", listOf(selected, requireNotNull(b.ledgerFact())))
        val members = listOf(multi, b)
        assertEquals(members, recordLyrics(ledger, members, mapOf(multi.id to sources)))
        assertEquals(listOf(b), recordLyrics(ledger, members))
        assertEquals(listOf(b), recordLyrics(ledger, members, mapOf(multi.id to
            setOf(primary, "CHAT" to "thread#three"))))
        assertEquals(listOf(b), recordLyrics(ledger, members, mapOf(multi.id to sources),
            scoped = setOf(multi.id)))
    }

    @Test
    fun recordFaceClaimsOnlyHorizontalTravelTowardTheOtherFace() {
        assertTrue(RecordTurnPolicy.claim(false, -80f, 15f))
        assertFalse(RecordTurnPolicy.claim(false, 80f, 15f))
        assertTrue(RecordTurnPolicy.claim(true, 80f, 15f))
        assertFalse(RecordTurnPolicy.claim(true, -80f, 15f))
        assertFalse(RecordTurnPolicy.claim(true, 30f, 100f))
        assertFalse(RecordTurnPolicy.claim(false, -30f, 100f))
    }

    @Test
    fun pageTurnCanBeReversedUntilReleaseAndCannotOvershoot() {
        val width = 400f
        assertTrue(RecordTurnPolicy.finish(RecordTurnPolicy.progress(false, -170f, width)))
        assertFalse(RecordTurnPolicy.finish(RecordTurnPolicy.progress(false, -20f, width)))
        assertFalse(RecordTurnPolicy.finish(RecordTurnPolicy.progress(true, 170f, width)))
        assertTrue(RecordTurnPolicy.finish(RecordTurnPolicy.progress(true, 20f, width)))
        assertEquals(1f, RecordTurnPolicy.progress(false, -1000f, width), .001f)
        assertEquals(0f, RecordTurnPolicy.progress(true, 1000f, width), .001f)
    }

    @Test
    fun lyricReaderKeepsItsPositionWhenChangingFaces() {
        val record = GalaxyRecord(galaxy = "g", star = "b", lyrics = true, readingIndex = 3, readingOffset = 18)
        record.query = "query"
        record.finding = true
        record.reveal(false)
        record.reveal(true)
        assertEquals("g", record.galaxy)
        assertEquals("b", record.star)
        assertEquals(3, record.reading.firstVisibleItemIndex)
        assertEquals(18, record.reading.firstVisibleItemScrollOffset)
        assertEquals("", record.query)
        assertFalse(record.finding)
    }

    @Test
    fun oldTextCannotResurfaceAfterEditingOrWithdrawingEvidence() {
        val current = listOf(a.copy(statement = "新的说法"), b.copy(state = MemoryAtomState.TOMBSTONED),
            c.copy(sourceExcerpt = "更正后的原话"))
        assertTrue(recordLyrics(page, current).isEmpty())
        assertTrue(recordLyrics(page.substringBefore("\n---\n"), listOf(a, b, c)).isEmpty())
        assertTrue(recordLyrics(null, listOf(a)).isEmpty())
    }
}
