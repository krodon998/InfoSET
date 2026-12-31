package me.rerere.rikkahub.data.datastore

import org.junit.Assert.*
import org.junit.Test

class GlassLabTest {
    @Test
    fun defaultMaterialsStayLinkedUntilExplicitlyAdjusted() {
        val lab = GlassLab().withRecipe(GlassSurface.Rail, GlassRecipe(blur = 9f))
        assertEquals(lab.rail, lab.resolve(GlassSurface.Composer))
        assertEquals(lab.rail, lab.resolve(GlassSurface.Menu))
        val own = lab.withRecipe(GlassSurface.Composer, GlassRecipe(blur = 2f))
        assertEquals(2f, own.resolve(GlassSurface.Composer).blur, 0f)
        assertEquals(lab.message, own.message)
        assertEquals(lab, own.reset(GlassSurface.Composer))
        assertEquals(lab.rail, own.withRecipe(GlassSurface.Message, GlassRecipe()).rail)
    }

    @Test
    fun invalidOpticalValuesNeverReachTheRenderer() {
        val recipe = GlassRecipe(-1f, Float.NaN, -1f, 900f, 2f, -1f, 5f, .9f).bounded()
        assertEquals(GlassRecipe(0f, 0f, 1f, 48f, 1f, 0f, 1f, .22f), recipe)
    }

    @Test
    fun pressingLensWorksRelativeToItsOwnTuningAndNeverCommits() {
        val lab = GlassLab()
        val rest = lab.resolve(GlassSurface.Lens)
        val held = rest.pressedLens(1f)
        assertTrue(held.blur < rest.blur)
        assertTrue(held.tint < rest.tint)
        assertTrue(held.displacement > rest.displacement)
        assertTrue(held.light > rest.light)
        assertEquals(rest, rest.pressedLens(Float.NaN))
        assertEquals(rest, rest.pressedLens(-1f))
        assertEquals(held, rest.pressedLens(2f))
        assertEquals(rest, lab.resolve(GlassSurface.Lens))
        val off = rest.copy(displacement = 0f, light = 0f, dispersion = 0f, tint = 0f, blur = 0f)
        assertEquals(off, off.pressedLens(1f))
    }

    @Test
    fun shadowAndSaturationRemainScopedAndSurviveThemeSwitches() {
        val custom = GlassRecipe(edgeShadow = .32f, saturation = .83f)
        val lab = GlassLab().withRecipe(GlassSurface.Rail, custom)
        assertEquals(0f, lab.resolve(GlassSurface.Menu).shadowFor(true), 0f)
        assertEquals(.32f, lab.resolve(GlassSurface.Composer).shadowFor(false), 0f)
        assertEquals(.83f, lab.resolve(GlassSurface.Composer).saturation, 0f)
        assertEquals(GlassLab().message, lab.message)
        assertEquals(GlassLab(), lab.reset(GlassSurface.Rail))
    }

    @Test
    fun aggressivePressAndImportedValuesStayWithinShaderBounds() {
        val max = GlassRecipe(displacement = 48f, light = 1f, dispersion = .22f, edgeShadow = 3f, saturation = 9f)
            .pressedLens(1f)
        assertEquals(.5f, max.edgeShadow, 0f)
        assertEquals(2f, max.saturation, 0f)
        assertEquals(1f, max.light, 0f)
        assertEquals(48f, max.displacement, 0f)
        assertEquals(.22f, max.dispersion, 0f)
        val corrupt = max.copy(saturation = Float.NaN, edgeShadow = Float.POSITIVE_INFINITY).bounded()
        assertEquals(0f, corrupt.saturation, 0f)
        assertEquals(0f, corrupt.edgeShadow, 0f)
    }

    @Test
    fun copyingTheDraftLeavesTheSavedOverridesAlone() {
        val original = GlassLab()
            .withRecipe(GlassSurface.Composer, GlassRecipe(blur = 9f))
            .withRecipe(GlassSurface.Menu, GlassRecipe(blur = 10f))
        for (source in GlassSurface.entries) {
            val copied = original.applyToAll(source)
            for (part in GlassSurface.entries) assertEquals(original.resolve(source), copied.resolve(part))
            assertNull(copied.menu)
            assertTrue(copied.matchComposer)
            assertEquals(9f, original.resolve(GlassSurface.Composer).blur, 0f)
            assertEquals(10f, original.resolve(GlassSurface.Menu).blur, 0f)
        }
    }
}
