package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.util.Base64
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.RequirePasscode
import me.rerere.rikkahub.ui.pages.setting.hashPasscode
import org.koin.core.context.GlobalContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity

@RunWith(AndroidJUnit4::class)
class ConverterJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun firstWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            firstWebView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun script(activity: ActivityScenario<RouteActivity>, expression: String): String? {
        val done = CountDownLatch(1)
        var result: String? = null
        activity.onActivity { host ->
            val web = firstWebView(host.window.decorView)
            if (web == null) done.countDown()
            else web.evaluateJavascript(expression) { result = it; done.countDown() }
        }
        done.await(2, TimeUnit.SECONDS)
        return result
    }

    private fun awaitNode(matcher: SemanticsMatcher) {
        compose.waitUntil(20_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun converterHandsOffToBothShellsAndReturnsThroughTheLock() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val places = listOf("lodge", "tide", "coast", "duplex", "villa", "garden", "studio", "glass", "train", "roof")
        places.forEach { place ->
            ctx.assets.open("converter/models/$place.bin").use { model ->
                org.junit.Assert.assertEquals("packaged model $place", 0x1f, model.read())
                org.junit.Assert.assertEquals("gzip header $place", 0x8b, model.read())
            }
        }
        val intent = Intent(ctx, RouteActivity::class.java).setAction(Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val unlock = hasContentDescription(ctx.getString(R.string.infoset_lock_swipe_up))
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            fun mark(step: String) { android.util.Log.i("ConverterJourney", step) }
            fun ready() = compose.waitUntil(60_000) {
                script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") == "true"
            }
            fun back() = activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            ready()
            org.junit.Assert.assertEquals("The converter top is level in scene coordinates", "true", script(activity, """
                (() => {
                    const top = stage.prism.children[4], vertices = top.geometry.attributes.position
                    const heights = Array.from({length:vertices.count}, (_, i) =>
                        top.localToWorld(stage.target.clone().fromBufferAttribute(vertices, i)).y)
                    return Math.max(...heights) - Math.min(...heights) < 0.00001
                })()
            """.trimIndent()))
            script(activity, "window.initialView = stage.camera.position.clone()")
            script(activity, "dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowRight'}))")
            compose.waitUntil(10_000) {
                script(activity, "stage.camera.position.distanceTo(window.initialView) > 0.25") == "true"
            }
            mark("world")
            script(activity, "activateFace()")
            compose.waitUntil(10_000) { script(activity, "phase === 'landing' && route === 'face'") == "true" }
            back()
            ready()
            script(activity, "dispatchEvent(new KeyboardEvent('keydown',{key:'p'}))")
            awaitNode(unlock)
            mark("desktop")
            compose.onNode(unlock).performClick()
            awaitNode(hasTestTag("infoset.desktop.root"))
            back()
            awaitNode(unlock)
            back()
            ready()
            script(activity, "dispatchEvent(new KeyboardEvent('keydown',{key:'l'}))")
            awaitNode(hasTestTag("software.timeline"))
            awaitNode(hasText("对 Aire 说…"))
            mark("habitat from home")
            compose.onNode(hasText("栖所")).performClick()
            awaitNode(hasText("保险箱 · Aire 的私密记录"))
            back()
            awaitNode(hasTestTag("software.timeline"))
            mark("mailbox from home")
            compose.onNode(hasText("信箱")).performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("software.timeline")).fetchSemanticsNodes().isEmpty() }
            back()
            awaitNode(hasTestTag("software.timeline"))
            back()
            awaitNode(unlock)

            mark("password gate")
            val store = GlobalContext.get().get<SettingsStore>()
            val old = runBlocking { store.awaitLoaded().infoOsSettings }
            val salt = ByteArray(16) { it.toByte() }
            try {
                runBlocking {
                    store.update { it.copy(infoOsSettings = it.infoOsSettings.copy(
                        passcodeSalt = Base64.encodeToString(salt, Base64.NO_WRAP),
                        passcodeHash = hashPasscode("241305", salt),
                        requirePasscode = RequirePasscode.IMMEDIATELY,
                        fingerprintEnabled = false,
                    )) }
                }
                back()
                ready()
                script(activity, "dispatchEvent(new KeyboardEvent('keydown',{key:'l'}))")
                awaitNode(hasText(ctx.getString(R.string.infoos_lock_enter_password)))
                compose.onNode(hasTestTag("software.timeline")).assertDoesNotExist()
                val submit = hasContentDescription(ctx.getString(R.string.infoos_lock_unlock))
                compose.onNode(submit).performClick()
                awaitNode(hasText(ctx.getString(R.string.infoos_lock_wrong_password)))
                for (digit in "241305") compose.onNode(hasContentDescription(digit.toString())).performClick()
                compose.onNode(submit).performClick()
                awaitNode(hasTestTag("software.timeline"))
            } finally {
                runBlocking { store.update { it.copy(infoOsSettings = old) } }
            }
        }
    }
}
