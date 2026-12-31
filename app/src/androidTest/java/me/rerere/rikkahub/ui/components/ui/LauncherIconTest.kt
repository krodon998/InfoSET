package me.rerere.rikkahub.ui.components.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.rikkahub.R
import me.rerere.rikkahub.utils.NotificationConfig
import me.rerere.rikkahub.utils.NotificationUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherIconTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun launcher(): AdaptiveIconDrawable {
        assertEquals(R.mipmap.infoset_planet, context.applicationInfo.icon)
        return context.getDrawable(R.mipmap.infoset_planet) as AdaptiveIconDrawable
    }

    private fun Drawable.renderLayer(): Bitmap {
        val pixels = Bitmap.createBitmap(216, 216, Bitmap.Config.ARGB_8888)
        setBounds(0, 0, pixels.width, pixels.height)
        draw(Canvas(pixels))
        return pixels
    }

    @Test fun memorySkyFillsTheVisibleMarginWithStarsOnEverySide() {
        val sky = requireNotNull(launcher().background).renderLayer()
        val stars = IntArray(4)
        var dark = 0
        for (y in 0 until sky.height) for (x in 0 until sky.width) {
            val dx = x - 108
            val dy = y - 108
            if (dx * dx + dy * dy !in (44 * 44)..(66 * 66)) continue
            val pixel = sky.getPixel(x, y)
            assertEquals(255, Color.alpha(pixel))
            if (Color.red(pixel) < 48 && Color.green(pixel) < 66) dark++
            if (Color.green(pixel) > 106) {
                stars[(if (dy < 0) 0 else 2) + (if (dx < 0) 0 else 1)]++
            }
        }
        assertTrue(dark > 5500)
        for (count in stars) assertTrue("Visible stars in each quadrant: $count", count >= 5)
    }

    @Test fun bothEndsOfTheGoldRingSurviveTheCircularSafeZone() {
        val pixels = requireNotNull(launcher().foreground).renderLayer()
        val center = pixels.getPixel(108, 108)
        assertTrue(Color.red(center) > 240 && Color.green(center) > 240 && Color.blue(center) > 240)
        for (side in listOf(-1, 1)) {
            var gold = 0
            for (dx in 43..65) for (dy in -65..65) {
                if (dx * dx + dy * dy > 66 * 66) continue
                val c = pixels.getPixel(108 + side * dx, 108 + dy)
                if (Color.alpha(c) > 180 && Color.red(c) - Color.blue(c) > 32) gold++
            }
            assertTrue("Only $gold gold pixels on side $side", gold > 30)
        }
    }

    @Test fun themedIconKeepsTheStarCutoutAndTransparentOuterMargin() {
        val layer = if (Build.VERSION.SDK_INT >= 33) launcher().monochrome
            else context.getDrawable(R.drawable.infoset_launcher_monochrome)
        val mask = requireNotNull(layer).renderLayer()
        assertEquals(0, Color.alpha(mask.getPixel(108, 108)))
        assertEquals(255, Color.alpha(mask.getPixel(88, 88)))
        for (y in 0 until mask.height) for (x in 0 until mask.width) {
            val dx = x - 108
            val dy = y - 108
            if (dx * dx + dy * dy > 68 * 68) assertEquals(0, Color.alpha(mask.getPixel(x, y)))
        }
    }
    @Test fun notificationUsesAPlanetAlphaMaskInsteadOfTheOldDiamond() {
        val bitmap = requireNotNull(context.getDrawable(R.drawable.ic_stat_infoset)).renderLayer()
        assertEquals(0, Color.alpha(bitmap.getPixel(108, 108)))
        assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
        var opaque = 0
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            val color = bitmap.getPixel(x, y)
            if (Color.alpha(color) == 255) {
                assertEquals(Color.WHITE, color)
                opaque++
            }
        }
        assertTrue(opaque > 1000)
    }
    @Test fun oauthNotificationResolvesToTheSamePlanetMask() {
        val appMask = requireNotNull(context.getDrawable(R.drawable.ic_stat_infoset)).renderLayer()
        val oauthMask = requireNotNull(context.getDrawable(me.rerere.oauth.R.drawable.oauth_ic_notification)).renderLayer()
        assertTrue(appMask.sameAs(oauthMask))
    }

    @Test fun systemAppAndLauncherActivityExposeTheSamePlanet() {
        val pm = context.packageManager
        val launch = requireNotNull(pm.getLaunchIntentForPackage(context.packageName))
        val activity = pm.getActivityInfo(requireNotNull(launch.component), 0)
        assertEquals(R.mipmap.infoset_planet, activity.iconResource)
        val expected = launcher().renderLayer()
        assertTrue(pm.getApplicationIcon(context.packageName).renderLayer().sameAs(expected))
        assertTrue(activity.loadIcon(pm).renderLayer().sameAs(expected))
        assertTrue(requireNotNull(context.getDrawable(R.mipmap.ic_launcher)).renderLayer().sameAs(expected))
    }

    @Test fun systemNotificationsHaveOnlyTheStatusMaskAndNoTrailingArtwork() {
        val notification = NotificationUtil.buildNotification(context, "icon-test", NotificationConfig()).build()
        val status = requireNotNull(notification.smallIcon?.loadDrawable(context)).renderLayer()
        assertTrue(status.sameAs(requireNotNull(context.getDrawable(R.drawable.ic_stat_infoset)).renderLayer()))
        assertNull(notification.getLargeIcon())
        assertTrue(status.sameAs(requireNotNull(context.getDrawable(R.drawable.ic_stat_rikkahub)).renderLayer()))
    }
}
