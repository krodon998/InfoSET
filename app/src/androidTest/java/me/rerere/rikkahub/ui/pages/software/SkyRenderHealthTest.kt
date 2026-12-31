package me.rerere.rikkahub.ui.pages.software

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SkyRenderHealthTest {
    @Test
    fun u13_twoUnfinishedEntriesFallbackThenRetryAndRenderedRecover() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences(SkyRenderHealth.PREFERENCES_NAME, 0).edit().clear().commit()
        val health = SkyRenderHealth(context)

        assertEquals(0, health.consecutiveUnfinishedCount())
        assertFalse(shouldStartMemoryArchive(false, health.consecutiveUnfinishedCount()))

        health.markPending()
        assertEquals(1, health.consecutiveUnfinishedCount())
        assertFalse(shouldStartMemoryArchive(false, health.consecutiveUnfinishedCount()))

        // Simulate a second entry after the previous SKY never reached markRendered().
        health.markPending()
        assertEquals(2, health.consecutiveUnfinishedCount())
        assertTrue(shouldStartMemoryArchive(false, health.consecutiveUnfinishedCount()))
        assertTrue(shouldStartMemoryArchive(true, 0))
        assertEquals("星图上次没能正常打开，先用档案查看", SAFE_FALLBACK_MESSAGE)

        // The UI's "重试星图" action calls this before switching back to SKY.
        health.clearForRetry()
        assertEquals(0, health.consecutiveUnfinishedCount())
        assertFalse(shouldStartMemoryArchive(false, health.consecutiveUnfinishedCount()))

        health.markPending()
        health.markRendered()
        assertEquals(0, health.consecutiveUnfinishedCount())
        assertFalse(shouldStartMemoryArchive(false, health.consecutiveUnfinishedCount()))
    }
}
