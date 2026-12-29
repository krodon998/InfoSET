package me.rerere.rikkahub.ui.pages.software.universe.events

import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyMorphologyCode
import me.rerere.rikkahub.ui.pages.software.universe.ProjectionBuffer
import me.rerere.rikkahub.ui.pages.software.universe.Scene
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSceneMode
import me.rerere.rikkahub.ui.pages.software.universe.UniverseViewport
import me.rerere.rikkahub.ui.pages.software.universe.UniverseProjection
import me.rerere.rikkahub.ui.pages.software.universe.SceneStarFlags
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhenomenaRendererTest {
    @Test
    fun firstSevenKindsAllExposeReachableStaticMarkers() {
        val (scene, projection) = fixture()
        val events =
            listOf(
                event("ignite", UniverseEventKind.IGNITE, "ATOM", "a"),
                event("burst", UniverseEventKind.STARBURST, "SOURCE", "source", related = listOf("a", "b", "c")),
                event("born", UniverseEventKind.GALAXY_BORN, "GALAXY", "g"),
                event("capture", UniverseEventKind.CAPTURE, "GALAXY", "g", related = listOf("d")),
                event("comet", UniverseEventKind.COMET, "ATOM", "a"),
                event("flare", UniverseEventKind.FLARE, "ATOM", "b"),
                event("lens", UniverseEventKind.LENS, "ATOM", "a", related = listOf("b")),
            )

        val markers = events.map { PhenomenaRenderer.staticMarker(it, scene, projection) }

        assertTrue(markers.all { it != null })
        assertEquals("新增 3 条", markers[1]?.label)
        assertEquals("彗星回归", markers[4]?.label)
        assertEquals("耀斑", markers[5]?.label)
        assertEquals("联想", markers[6]?.label)
        assertTrue(markers.filterNotNull().all { it.hitRadiusPx >= 22f })
    }

    @Test
    fun structuralAtomAndAnniversaryKindsExposeStaticMarkers() {
        val (scene, projection) = fixture()
        val events =
            listOf(
                event("merge", UniverseEventKind.GALAXY_MERGE, "GALAXY", "g"),
                event("unmerge", UniverseEventKind.GALAXY_UNMERGE, "GALAXY", "g"),
                event("split-g", UniverseEventKind.GALAXY_SPLIT, "GALAXY", "g"),
                event("unsplit", UniverseEventKind.GALAXY_UNSPLIT, "GALAXY", "g"),
                event("split-a", UniverseEventKind.ATOM_SPLIT, "ATOM", "a", related = listOf("b", "c")),
                event("merge-a", UniverseEventKind.ATOM_MERGE, "ATOM", "a", related = listOf("b", "c")),
                event("anniversary", UniverseEventKind.ANNIVERSARY, "ATOM", "a"),
            )

        val markers = events.map { PhenomenaRenderer.staticMarker(it, scene, projection) }

        assertTrue(markers.all { it != null })
        assertEquals(
            listOf("并合", "分开", "分离", "重新合拢", "由 1 条拆分", "恒星并合", "周年"),
            markers.map { it?.label },
        )
    }

    @Test
    fun invisibleSubjectHasNoMarkerAndDoesNotCreatePhantomHitTarget() {
        val (scene, projection) = fixture()
        projection.starVisible[0] = 0

        val marker =
            PhenomenaRenderer.staticMarker(
                event("comet", UniverseEventKind.COMET, "ATOM", "a"),
                scene,
                projection,
            )

        assertNull(marker)
    }

    @Test
    fun capturePrefersRealAtomDestinationOverGalaxyCenter() {
        val (scene, projection) = fixture()
        val marker =
            PhenomenaRenderer.staticMarker(
                event("capture", UniverseEventKind.CAPTURE, "GALAXY", "g", related = listOf("d")),
                scene,
                projection,
            )

        assertNotNull(marker)
        assertEquals(projection.starX[3], marker?.anchor?.x)
        assertEquals(projection.starY[3], marker?.anchor?.y)
    }

    @Test
    fun malformedRelatedIdsGracefullyFallBackForSourceMarker() {
        val (scene, projection) = fixture()
        val broken =
            event("burst", UniverseEventKind.STARBURST, "SOURCE", "source")
                .copy(relatedIdsJson = "not-json")

        assertNull(PhenomenaRenderer.staticMarker(broken, scene, projection))
    }

    @Test
    fun actualAnimationRequiresTheSameAnchorsAsItsPainterForEveryKind() {
        val (scene, projection) = fixture()
        val events = listOf(
            event("ignite", UniverseEventKind.IGNITE, "ATOM", "a"),
            event("burst", UniverseEventKind.STARBURST, "SOURCE", "source", listOf("a", "b")),
            event("born", UniverseEventKind.GALAXY_BORN, "GALAXY", "g"),
            event("capture", UniverseEventKind.CAPTURE, "GALAXY", "g", listOf("d")),
            event("comet", UniverseEventKind.COMET, "ATOM", "a"),
            event("flare", UniverseEventKind.FLARE, "ATOM", "b"),
            event("lens", UniverseEventKind.LENS, "ATOM", "a", listOf("b")),
            event("merge", UniverseEventKind.GALAXY_MERGE, "GALAXY", "g"),
            event("unmerge", UniverseEventKind.GALAXY_UNMERGE, "GALAXY", "g"),
            event("split", UniverseEventKind.GALAXY_SPLIT, "GALAXY", "g"),
            event("unsplit", UniverseEventKind.GALAXY_UNSPLIT, "GALAXY", "g"),
            event("atom-split", UniverseEventKind.ATOM_SPLIT, "ATOM", "a", listOf("b")),
            event("atom-merge", UniverseEventKind.ATOM_MERGE, "ATOM", "a", listOf("b")),
            event("anniversary", UniverseEventKind.ANNIVERSARY, "ATOM", "a"),
        )
        assertEquals(UniverseEventKind.entries.size, events.size)
        events.forEach { assertTrue(it.kind, PhenomenaRenderer.animationReady(it, scene, projection)) }
        val lens = events.single { it.id == "lens" }
        val capture = events.single { it.id == "capture" }
        projection.starVisible[1] = 0
        projection.starVisible[3] = 0
        // Static ring is real, but there is no lens pair / moving star.
        assertNotNull(PhenomenaRenderer.staticMarker(lens, scene, projection))
        assertNotNull(PhenomenaRenderer.staticMarker(capture, scene, projection))
        assertFalse(PhenomenaRenderer.animationReady(lens, scene, projection))
        assertFalse(PhenomenaRenderer.animationReady(capture, scene, projection))
        projection.starVisible.fill(0)
        projection.galaxyVisible.fill(0)
        events.forEach { assertFalse(it.kind, PhenomenaRenderer.animationReady(it, scene, projection)) }
    }

    @Test
    fun catalogueProjectsOnlyReferencedEventStarsAndClearsThemOnNextFrame() {
        val (base, projection) = fixture()
        val scene = base.copy(
            mode = UniverseSceneMode.OVERVIEW,
            focusedGalaxyId = null,
            starFlags = intArrayOf(0, SceneStarFlags.DRIFTING, 0, SceneStarFlags.DRIFTING or SceneStarFlags.REVIEW_ONLY),
        )
        val burst = event("burst", UniverseEventKind.STARBURST, "SOURCE", "source", listOf("a", "b", "d"))
        val indices = PhenomenaRenderer.referencedStarIndices(listOf(burst), scene)
        assertTrue(indices.contentEquals(intArrayOf(0, 1, 3)))
        fun project(selected: IntArray) = UniverseProjection.project(
            scene = scene, width = 400f, height = 800f, yaw = 0f, pitch = 0f,
            zoom = 1f, targetX = 0f, targetY = 0f, targetZ = 0f,
            out = projection, galaxiesOnly = true, phenomenaStarIndices = selected,
        )
        project(indices)
        assertTrue(PhenomenaRenderer.animationReady(burst, scene, projection))
        assertEquals(1.toByte(), projection.starVisible[0])
        assertEquals(1.toByte(), projection.starVisible[1])
        assertEquals(0.toByte(), projection.starVisible[2])
        assertEquals(0.toByte(), projection.starVisible[3])
        project(intArrayOf())
        assertFalse(PhenomenaRenderer.animationReady(burst, scene, projection))
        assertTrue(projection.starVisible.all { it == 0.toByte() })
    }

    @Test
    fun captureDoesNotInventATrajectoryForAnAtomMovedElsewhere() {
        val (scene, projection) = fixture()
        val capture = event("capture", UniverseEventKind.CAPTURE, "GALAXY", "g", listOf("d"))
        assertTrue(PhenomenaRenderer.animationReady(capture, scene, projection))
        val moved = scene.copy(starGalaxyIndex = intArrayOf(0, 0, 0, -1))
        assertFalse(PhenomenaRenderer.animationReady(capture, moved, projection))
    }

    @Test
    fun visiblePickerRadiusOutsideActualApertureIsNotAPlaybackAnchor() {
        val (scene, projection) = fixture()
        UniverseProjection.project(scene, 400f, 800f, 0f, 0f, 1f, 0f, 0f, 0f, projection)
        val ignite = event("ignite", UniverseEventKind.IGNITE, "ATOM", "a")
        projection.starVisible[0] = 1
        projection.starX[0] = -2f
        assertFalse(PhenomenaRenderer.animationReady(ignite, scene, projection))
        projection.starX[0] = 200f
        projection.starY[0] = 790f
        projection.clipPhenomenaTo(60f, 730f)
        assertFalse(PhenomenaRenderer.animationReady(ignite, scene, projection))
        projection.starY[0] = 400f
        assertTrue(PhenomenaRenderer.animationReady(ignite, scene, projection))
    }

    private fun fixture(): Pair<Scene, ProjectionBuffer> {
        val starIds = arrayOf("a", "b", "c", "d")
        val scene =
            Scene(
                sourceVersion = 1L,
                viewport = UniverseViewport(400f, 800f),
                mode = UniverseSceneMode.FOCUSED,
                focusedGalaxyId = "g",
                galaxyIds = arrayOf("g"),
                galaxyNames = arrayOf("Galaxy"),
                galaxyWorldX = floatArrayOf(0f),
                galaxyWorldY = floatArrayOf(0f),
                galaxyWorldZ = floatArrayOf(0f),
                galaxyExtent = floatArrayOf(1f),
                galaxyColorBuckets = byteArrayOf(0),
                galaxyMemberCounts = intArrayOf(4),
                galaxyLabelIndices = intArrayOf(0),
                starAtomIds = starIds,
                starWorldX = floatArrayOf(0f, .1f, -.1f, .2f),
                starWorldY = floatArrayOf(0f, .1f, .2f, -.1f),
                starWorldZ = floatArrayOf(0f, 0f, 0f, 0f),
                starBaseRadius = floatArrayOf(3f, 3f, 3f, 3f),
                starAlpha = floatArrayOf(1f, 1f, 1f, 1f),
                starColorBuckets = byteArrayOf(0, 0, 0, 0),
                starFlags = intArrayOf(0, 0, 0, 0),
                starGalaxyIndex = intArrayOf(0, 0, 0, 0),
                relationFromStar = intArrayOf(),
                relationToStar = intArrayOf(),
                secondaryMembershipStar = intArrayOf(),
                secondaryMembershipGalaxy = intArrayOf(),
                dustWorldX = floatArrayOf(),
                dustWorldY = floatArrayOf(),
                dustWorldZ = floatArrayOf(),
                dustSizeBuckets = byteArrayOf(),
                dustGalaxyIndex = intArrayOf(),
                galaxyMorphology = byteArrayOf(GalaxyMorphologyCode.SPIRAL),
            )
        val projection = ProjectionBuffer()
        projection.ensure(scene)
        projection.galaxyX[0] = 200f
        projection.galaxyY[0] = 300f
        projection.galaxyHitRadius[0] = 80f
        projection.galaxyVisible[0] = 1
        val xs = floatArrayOf(220f, 240f, 180f, 260f)
        val ys = floatArrayOf(320f, 330f, 340f, 310f)
        for (i in starIds.indices) {
            projection.starX[i] = xs[i]
            projection.starY[i] = ys[i]
            projection.starRadius[i] = 4f
            projection.starVisible[i] = 1
        }
        return scene to projection
    }

    private fun event(
        id: String,
        kind: UniverseEventKind,
        subjectKind: String,
        subjectId: String,
        related: List<String> = emptyList(),
    ) =
        UniverseEvent(
            id = id,
            kind = kind.name,
            subjectKind = subjectKind,
            subjectId = subjectId,
            relatedIdsJson =
            if (related.isEmpty()) {
                "[]"
            } else {
                related.joinToString(prefix = "[\"", separator = "\",\"", postfix = "\"]")
            },
            occurredAt = 1L,
            sourceKind = "ATOM",
            sourceId = subjectId,
            intensity = .5,
            payloadJson = "{}",
            seenAt = null,
        )
}
