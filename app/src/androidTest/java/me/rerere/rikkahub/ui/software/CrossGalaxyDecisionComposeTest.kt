package me.rerere.rikkahub.ui.software

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.CrossGalaxyDecisionGroup
import me.rerere.rikkahub.data.repository.CrossGalaxyDecisionPlan
import me.rerere.rikkahub.ui.pages.assistant.detail.CrossGalaxyCandidateDialog
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CrossGalaxyDecisionComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun candidatesCannotBeSelectedBeforeInspectionAndDecisionRemainsSeparate() = preview(false)
    @Test fun complementaryFactsAreLabeledAndStillRequireASeparateChoice() = preview(true)

    private fun preview(complementary: Boolean) {
        val group = CrossGalaxyDecisionGroup("g", setOf("a", "b"), "阅读 × 生活", setOf("one", "two"), complementary = complementary)
        val report = CrossGalaxyDecisionPlan(groups = listOf(group), completedGalaxies = 7,
            eligibleAtoms = 26, candidatePairs = 1, scheduledPairs = 1, basis = "fixture")
        var applied = emptySet<String>()
        var decisions = 0
        var inspected = 0
        val items = if (complementary) listOf("我读纸书时会在页边写批注","我读电子书时会导出批注") else List(2) { "阅读时喜欢纸质书" }
        val atoms = listOf("one", "two").zip(items).map { (id,text) -> MemoryAtom(id, "fixture", text,
            sourceExcerpt = "隐：「$text」", createdAt = 1, updatedAt = 1) }
        compose.setContent {
            var checked by remember { mutableStateOf<Map<String, List<MemoryAtom>>>(emptyMap()) }
            var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
            InfosetVisualTheme(night = true) {
                CrossGalaxyCandidateDialog(report, checked, selected, false, true, "",
                    inspect = { inspected++; checked = mapOf(it to atoms) },
                    choose = { id, chosen -> selected = if (chosen) selected + id else selected - id },
                    openAtom = { _, _ -> }, rescan = { checked = emptyMap(); selected = emptySet() },
                    apply = { applied = selected }, proceed = { decisions++ }, dismiss = {})
            }
        }
        compose.onNodeWithTag("memory.crossGalaxy.check/g").assertIsNotEnabled().assertIsOff()
        compose.onNodeWithTag("memory.crossGalaxy.apply").assertDoesNotExist()
        compose.onNodeWithTag("memory.crossGalaxy.inspect/g").performClick()
        if (complementary) {
            compose.onNodeWithText("同主题并列 · 阅读 × 生活").assertExists()
            compose.onNodeWithText("确认后，两条完整事实并列保留；保留各自来源和原星系。").assertExists()
            val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "v85-review-frames")
            check(dir.exists() || dir.mkdirs())
            File(dir, "InfoSET-cross-theme-facts.png").outputStream().use { output ->
                check(compose.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, output))
            }
        }
        compose.onNodeWithTag("memory.crossGalaxy.check/g").assertIsEnabled().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("memory.crossGalaxy.apply").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, inspected); assertEquals(setOf("g"), applied); assertEquals(0, decisions) }
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "v85-review-frames")
        check(folder.exists() || folder.mkdirs())
        File(folder, "InfoSET-cross-galaxy-confirmation.png").outputStream().use { output ->
            check(compose.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, output))
        }
        compose.onNodeWithTag("memory.crossGalaxy.keepAndDecide").performClick()
        compose.runOnIdle { assertEquals(1, decisions) }
    }
}
