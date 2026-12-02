package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.os.Process
import android.util.Log
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class VivoOrbitProcessTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun persistedShapeIsVisibleAfterAColdSoftwareEntry() {
        val step = requireNotNull(InstrumentationRegistry.getArguments().getString("orbitStep"))
        require(step in setOf("expand", "fold", "verify-folded"))
        val before = step == "fold"
        val after = step == "expand"
        val store = GlobalContext.get().get<SettingsStore>()
        fun savedShape() = runBlocking { store.awaitLoaded() }.infoOsSettings.armillaryExpanded
        fun await(matcher: SemanticsMatcher) {
            compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        }
        fun shape(expanded: Boolean) = hasStateDescription(if (expanded) "分离圆环" else "同心圆")
        assertEquals("shape read from disk by a fresh app process", before, savedShape())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use {
            val software = hasText("打开 Infoset 软件")
            await(software)
            compose.onNode(software).performClick()
            val axis = hasTestTag("software.axis.armillary")
            await(axis)
            compose.onNode(axis).performClick()
            await(shape(before))
            if (before != after) {
                compose.onNode(hasTestTag("software.armillary.instrument")).performTouchInput {
                    if (after) swipeUp() else swipeDown()
                }
                await(shape(after))
                compose.waitUntil(10_000) { savedShape() == after }
            }
            Log.i("VivoOrbitCold", "step=$step pid=" + Process.myPid() + " restored=$before visible=$after")
        }
    }
}
