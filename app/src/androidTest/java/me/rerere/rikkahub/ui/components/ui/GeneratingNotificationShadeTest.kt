package me.rerere.rikkahub.ui.components.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlin.uuid.Uuid
import me.rerere.rikkahub.R
import me.rerere.rikkahub.service.ChatGenerationForegroundService
import me.rerere.rikkahub.ui.software.captureJourneyWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt-in, disposable emulator only. The real foreground service needs no chat, model or account. */
class GeneratingNotificationShadeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun activeGenerationInSystemShade() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        assumeTrue(ctx.packageName.endsWith(".debug"))
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.FINGERPRINT.startsWith("generic"))
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureSoftwareHome") == "true")
        compose.setContent { /* Foreground test activity; no account or conversation is opened. */ }
        compose.waitForIdle()
        val device = UiDevice.getInstance(inst)
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val id = Uuid.random()
        if (Build.VERSION.SDK_INT >= 33) {
            inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        try {
            assertTrue(ChatGenerationForegroundService.acquire(ctx, id, Uuid.random()))
            val deadline = SystemClock.elapsedRealtime() + 25_000
            fun current() = manager.activeNotifications.firstOrNull {
                it.id == ChatGenerationForegroundService.NOTIFICATION_ID
            }?.notification
            while (current() == null && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(150)
            val n = requireNotNull(current()) { "Real generating notification was not posted" }
            assertTrue((n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0)
            assertEquals(R.drawable.ic_stat_infoset, n.smallIcon.resId)
            assertNull(n.getLargeIcon())
            val label = ctx.getString(R.string.notification_live_update_title)
            assertEquals(label, n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
            assertTrue(device.openNotification())
            // Reject a screenshot of the app/launcher, an empty shade, or a different notification.
            assertNotNull("System UI did not display the generating card",
                device.wait(Until.findObject(By.pkg("com.android.systemui").text(label)), 20_000))
            captureJourneyWindow("v84-generating-notification-shade.png")
        } finally {
            device.executeShellCommand("cmd statusbar collapse")
            ChatGenerationForegroundService.release(ctx, id)
        }
    }
}
