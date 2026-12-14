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
}
