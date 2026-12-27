package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.pages.setting.GlassLabEntry
import me.rerere.rikkahub.ui.pages.software.AxisRail
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.pages.software.SetAxis
import me.rerere.rikkahub.ui.pages.software.visual.skyLoupe
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsControlsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun glassSampleMovesAndChangesSpeakerWithoutSavingUntilApply() {
        val original = DisplaySetting(liquidGlassBubbles = false)
        val saved = mutableListOf<DisplaySetting>()
        compose.setContent {
            CompositionLocalProvider(LocalDarkMode provides false, LocalSoftwareSurface provides true) {
                MaterialTheme { GlassLabEntry(original) { saved.add(it) } }
            }
        }
        val entry = compose.onNodeWithTag("settings.glass.lab")
        entry.performClick()
        val piece = compose.onNodeWithTag("settings.glass.piece")
        val start = piece.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val frame = compose.onNodeWithTag("settings.glass.preview")
        frame.performTouchInput { swipe(center, Offset(width - 1f, center.y), 270L) }
        val moved = piece.fetchSemanticsNode().boundsInRoot
        assertTrue(moved.left > start.left)
        assertTrue(moved.right <= frame.fetchSemanticsNode().boundsInRoot.right + 1f)
        compose.onNodeWithTag("settings.glass.speaker").performScrollTo().performClick()
        compose.onNodeWithText("一起看星星吧。").assertIsDisplayed()
        compose.onNodeWithText("柔雾").performScrollTo().performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(saved.isEmpty()) }
        entry.performClick()
        compose.onNodeWithText("应用").assertIsNotEnabled()
        compose.onNodeWithText("清透").performScrollTo().performClick()
        compose.onNodeWithText("应用").performClick()
        compose.runOnIdle {
            val updated = saved.single()
            assertTrue(updated.liquidGlassBubbles)
            assertEquals(original.glassLab.rail, updated.glassLab.rail)
            assertEquals(1.5f, updated.glassLab.message.blur, 0f)
        }
    }

    @Test
    fun dockLensSettlesFromTheFingerWithoutMovingOrDuplicatingButtons() {
        var selected by mutableStateOf(SetAxis.HOME)
        val visits = mutableListOf<SetAxis>()
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1f),
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                Box(Modifier.width(320.dp).testTag("test.rail")) {
                    AxisRail(selected, {
                        selected = it
                        visits.add(it)
                    }, wide = false)
                }
            }
        }
        fun x() = compose.onNodeWithTag("software.axis.lens").fetchSemanticsNode().boundsInRoot.center.x
        val home = x()
        val rail = compose.onNodeWithTag("test.rail")
        compose.mainClock.autoAdvance = false
        try {
            rail.performTouchInput {
                down(Offset(40f, 30f))
                moveTo(Offset(143f, 30f))
            }
            compose.mainClock.advanceTimeBy(250L)
            val held = x()
            assertTrue(held > home + 70f)
            assertTrue(visits.isEmpty())
            rail.performTouchInput { up() }
            compose.mainClock.advanceTimeByFrame()
            assertTrue(kotlin.math.abs(x() - held) < 7f)
            compose.mainClock.advanceTimeBy(650L)
            assertTrue(x() > held + 9f)
            assertEquals(listOf(SetAxis.MEMORY), visits)
            compose.onNodeWithTag("software.axis.memory").assertIsSelected()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun orbitInspectionDoesNotActivateTheUnderlyingShortcutOnRelease() {
        var visits = 0
        compose.setContent {
            Box(Modifier.size(260.dp).testTag("test.orbit").skyLoupe(0f)) {
                Box(Modifier.size(260.dp).clickable { visits++ })
            }
        }
        val sky = compose.onNodeWithTag("test.orbit")
        sky.performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(0, visits) }
        sky.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, visits) }
    }

    @Test
    fun reversingAndCancellingADockDragCannotVisitIntermediateTabs() {
        var selected by mutableStateOf(SetAxis.HOME)
        val visits = mutableListOf<SetAxis>()
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1f),
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                Box(Modifier.width(320.dp).testTag("test.rail")) {
                    AxisRail(selected, {
                        visits.add(it)
                        selected = it
                    }, wide = false)
                }
            }
        }
        val rail = compose.onNodeWithTag("test.rail")
        rail.performTouchInput {
            down(Offset(40f, 30f))
            moveTo(Offset(249f, 32f))
            moveTo(Offset(227f, -20f))
            moveTo(Offset(151f, 33f))
            up()
        }
        rail.performTouchInput {
            down(0, Offset(40f, 30f))
            moveTo(0, Offset(198f, 31f))
            down(1, Offset(60f, 32f))
            up(1)
            up(0)
        }
        rail.performTouchInput {
            down(Offset(40f, 30f))
            moveTo(Offset(255f, 30f))
            cancel()
        }
        compose.runOnIdle { assertTrue(visits.isEmpty()) }
        rail.performTouchInput {
            down(Offset(40f, 30f))
            moveTo(Offset(260f, 32f))
            moveTo(Offset(145f, 41f))
            up()
        }
        compose.runOnIdle { assertEquals(listOf(SetAxis.MEMORY), visits) }
    }

    @Test
    fun tappingDistantDockSlotCarriesOneLensAcrossOnlyOneNavigation() {
        var selected by mutableStateOf(SetAxis.HOME)
        val visits = mutableListOf<SetAxis>()
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1f),
                LocalLayoutDirection provides LayoutDirection.Ltr
            ) {
                Box(Modifier.width(320.dp)) {
                    AxisRail(selected, {
                        selected = it
                        visits.add(it)
                    }, wide = false)
                }
            }
        }
        fun centre(tag: String) = compose.onNodeWithTag("software.axis.$tag").fetchSemanticsNode().boundsInRoot.center.x
        val origin = centre("lens")
        val target = centre("armillary")
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("software.axis.armillary").performClick()
            compose.mainClock.advanceTimeBy(112L)
            val inFlight = centre("lens")
            assertTrue(inFlight > origin + 4f && inFlight < target - 4f)
            compose.mainClock.advanceTimeBy(850L)
            assertEquals(target, centre("lens"), 1.5f)
            assertEquals(listOf(SetAxis.ARMILLARY), visits)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun thumbTogglesOnceLabelIsInertAndAccessibilityRespectsDisabledState() {
        var checked by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var changes = 0
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1f),
                LocalLayoutDirection provides LayoutDirection.Ltr,
                LocalSoftwareSurface provides true,
            ) {
                MaterialTheme {
                    CardGroup(Modifier.width(270.dp)) {
                        switchItem(
                            checked = checked,
                            enabled = enabled,
                            onCheckedChange = {
                                changes++
                                checked = it
                            },
                            headlineContent = { Text("头像") },
                        )
                    }
                }
            }
        }
        val row = compose.onNodeWithText("头像")
        row.assertIsOff().performTouchInput { click(Offset(width - 42f, center.y)) }
        compose.runOnIdle { assertEquals(1, changes) }
        row.assertIsOn().performTouchInput { click(Offset(32f, center.y)) }
        row.assertIsOn()
        compose.runOnIdle { assertEquals(1, changes) }
        // Direct touches have a single target. TalkBack can operate the labelled semantic row.
        row.performSemanticsAction(SemanticsActions.OnClick).assertIsOff()
        row.performTouchInput { click(Offset(width - 42f, center.y)) }.assertIsOn()
        compose.runOnIdle {
            assertEquals(3, changes)
            enabled = false
        }
        row.assertIsNotEnabled().performTouchInput { click(Offset(width - 42f, center.y)) }
        row.assertIsOn()
        compose.runOnIdle { assertEquals(3, changes) }
    }

    @Test
    fun threeModeTargetsStayStillAndStackForLargeText() {
        val labels = listOf("关闭", "前端自动", "Aire 主动")
        var choice by mutableStateOf(labels.first())
        var scale by mutableStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                MaterialTheme {
                    Box(Modifier.width(248.dp)) {
                        ConnectedChoiceButtons(labels, choice, onSelect = { choice = it }) { option, _ ->
                            Text(option)
                        }
                    }
                }
            }
        }
        fun bounds() = labels.map { compose.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        val before = bounds()
        assertTrue(before.all { it.height >= 48f && it.width >= 48f })
        compose.onNodeWithText(labels.last()).performClick().assertIsSelected()
        assertEquals(before, bounds())
        compose.runOnIdle { scale = 2f }
        assertTrue(bounds().zipWithNext().all { (a, b) -> a.bottom <= b.top })
        compose.onNodeWithText(labels[1]).performClick().assertIsSelected()
    }

    @Test
    fun railTravelsAcrossTabsAndCommitsOnlyOnRelease() {
        var current by mutableStateOf(SetAxis.HOME)
        val visits = mutableListOf<SetAxis>()
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1f),
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                Box(Modifier.width(320.dp).testTag("test.rail")) {
                    AxisRail(selected = current, select = {
                        current = it
                        visits.add(it)
                    }, wide = false)
                }
            }
        }
        val origin = compose.onNodeWithTag("software.axis.home")
        val before = origin.assertIsSelected().fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("test.rail").performTouchInput {
            swipe(Offset(40f, 30f), Offset(280f, 30f), 320L)
        }
        compose.onNodeWithTag("software.axis.armillary").assertIsSelected()
        compose.runOnIdle { assertEquals(listOf(SetAxis.ARMILLARY), visits) }
        assertEquals(before, origin.fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun choiceScrubReversesAndCancelsWithoutIntermediateWrites() {
        val labels = listOf("关闭", "前端自动", "Aire 主动")
        var choice by mutableStateOf(labels.first())
        val writes = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1f),
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                MaterialTheme {
                    Box(Modifier.width(270.dp).testTag("choices")) {
                        ConnectedChoiceButtons(labels, choice, onSelect = {
                            choice = it
                            writes.add(it)
                        }) { option, _ -> Text(option) }
                    }
                }
            }
        }
        val group = compose.onNodeWithTag("choices")
        group.performTouchInput {
            down(Offset(45f, center.y))
            moveTo(Offset(224f, center.y))
            moveTo(Offset(130f, center.y))
        }
        compose.runOnIdle { assertTrue(writes.isEmpty()) }
        group.performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf(labels[1]), writes) }
        group.performTouchInput {
            down(Offset(130f, center.y))
            moveTo(Offset(225f, center.y))
            moveTo(Offset(310f, center.y))
            up()
        }
        compose.onNodeWithText(labels[1]).assertIsSelected()
        compose.runOnIdle { assertEquals(1, writes.size) }
    }
}
