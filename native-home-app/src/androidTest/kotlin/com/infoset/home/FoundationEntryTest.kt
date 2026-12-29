package com.infoset.home

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.SystemClock
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class FoundationEntryTest {
    @Test(timeout = 180000)
    fun actualLauncherCompletesNativeRoundTripWithNoNetworkOrOldDependency() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        assertEquals("com.infoset.home", context.packageName)
        val info = context.packageManager.getPackageInfo(context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS)
        assertFalse(info.requestedPermissions.orEmpty().contains("android.permission.INTERNET"))
        assertTrue(info.services.isNullOrEmpty())
        assertTrue(info.receivers.isNullOrEmpty())
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: error("Native home launcher not installed")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrument.startActivitySync(intent) as FoundationActivity
        try {
            instrument.waitForIdleSync()
            val button = findText(activity.window.decorView, "运行原生写入与两次恢复")
                ?: error("Actual proof entry absent")
            instrument.runOnMainSync { assertTrue(button.performClick()) }
            val deadline = SystemClock.elapsedRealtime() + 150000
            var passed = false
            while (SystemClock.elapsedRealtime() < deadline) {
                instrument.runOnMainSync {
                    if (activity.isDestroyed) fail("Actual launched Activity destroyed during proof: ${activity.proofWatchdog()}")
                    val diagnostic = activity.proofFailureDiagnostic ?: "diagnostic unavailable"
                    assertNull("Proof failed: $diagnostic",
                        findText(activity.window.decorView, "验证失败 · 未确认结果"))
                    passed = findText(activity.window.decorView, "验证通过 · 2 次恢复") != null
                }
                if (passed) break
                SystemClock.sleep(100)
            }
            if (!passed) {
                // Preserve the actual failure screen and worker evidence before finish.
                val failedScreen = instrument.uiAutomation.takeScreenshot()
                failedScreen?.let {
                    try { File(context.cacheDir, "native-home-foundation-timeout.png").outputStream().use { out ->
                        it.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } } finally { it.recycle() }
                }
            }
            assertTrue("Actual native A/B/C generation round trip did not finish: ${activity.proofWatchdog()}", passed)
            instrument.waitForIdleSync()
            val screenshot = instrument.uiAutomation.takeScreenshot()
                ?: error("Actual emulator screenshot unavailable")
            try {
                val file = File(context.cacheDir, "native-home-foundation-entry.png")
                file.outputStream().use { assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                assertTrue(file.length() > 500)
            } finally {
                screenshot.recycle()
            }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private fun findText(view: android.view.View, label: String): TextView? {
        if (view is TextView && view.text.toString() == label) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findText(view.getChildAt(i), label)?.let { return it }
            }
        }
        return null
    }
}
