package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.ui.pages.software.MemoryDisplayMode
import me.rerere.rikkahub.ui.pages.software.universe.ArchiveToolbar
import me.rerere.rikkahub.ui.pages.software.universe.UniverseAmbientRotationEffect
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSemanticItem
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSemanticKind
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSemanticsLayer
import me.rerere.rikkahub.ui.pages.software.universe.UniverseToolbar
import me.rerere.rikkahub.ui.pages.software.visual.InfosetEnv
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.SurfaceSettingsButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP8ComposeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun u11_reducedMotionStartsZeroAmbientFrameCallbacks() {
        var frames = 0

        compose.setContent {
            InfosetVisualTheme(
                night = true,
                env =
                InfosetEnv(
                    active = true,
                    reducedMotion = true,
                ),
            ) {
                UniverseAmbientRotationEffect(
                    enabled = true,
                    moving = false,
                    interactionEpoch = 0,
                    onFrame = { frames += 1 },
                )
            }
        }

        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(0, frames)
        }
    }

    @Test
    fun u12_semanticsOnlyCanEnterGalaxyThenOpenAtom() {
        var focused by mutableStateOf(false)
        var atomOpened = false

        compose.setContent {
            InfosetVisualTheme(night = true) {
                val items =
                    if (!focused) {
                        listOf(
                            UniverseSemanticItem(
                                kind = UniverseSemanticKind.GALAXY,
                                id = "g",
                                description = "星系 测试星系",
                                priority = 1L,
                            )
                        )
                    } else {
                        listOf(
                            UniverseSemanticItem(
                                kind = UniverseSemanticKind.ATOM,
                                id = "a",
                                description = "记忆 测试记忆",
                                priority = 1L,
                            )
                        )
                    }
                UniverseSemanticsLayer(
                    items = items,
                    onActivate = { item ->
                        when (item.kind) {
                            UniverseSemanticKind.GALAXY -> focused = true
                            UniverseSemanticKind.ATOM -> atomOpened = true
                        }
                    },
                )
            }
        }

        compose
            .onNodeWithContentDescription("星系 测试星系")
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            runCatching {
                compose
                    .onNodeWithContentDescription("记忆 测试记忆")
                    .fetchSemanticsNode()
            }.isSuccess
        }
        compose
            .onNodeWithContentDescription("记忆 测试记忆")
            .performSemanticsAction(SemanticsActions.OnClick)

        compose.runOnIdle {
            assertTrue(focused)
            assertTrue(atomOpened)
        }
    }

    @Test
    fun atlasToolbarKeepsHostActionsModeAndFocusedTitleApartAt360dp() {
        var scale by mutableStateOf(1f)
        var inside by mutableStateOf(true)
        compose.setContent {
            val density = Density(LocalDensity.current.density, scale)
            CompositionLocalProvider(LocalDensity provides density) {
                InfosetVisualTheme(night = true, env = InfosetEnv(reducedMotion = true, fontScale = scale)) {
                    Box(Modifier.width(360.dp)) {
                        UniverseToolbar(
                            mode = MemoryDisplayMode.SKY,
                            changeMode = {},
                            focused = inside,
                            name = "关于隐和那些跨越许多年仍然记得的事",
                            onOverview = {},
                            onInfo = {},
                            onSearch = {},
                            searchButton = remember { FocusRequester() },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                RoundBack({}, "离开星图")
                                SurfaceSettingsButton("设置", {}, Modifier.testTag("memory.galaxy.settings"))
                            }
                        }
                    }
                }
            }
        }
        for (fontScale in listOf(1f, 2f)) {
            for (enter in listOf(false, true)) {
                compose.runOnIdle {
                    scale = fontScale
                    inside = enter
                }
                compose.waitForIdle()
                val tags = if (enter) {
                    listOf(
                        "memory.mode.archive",
                        "memory.universe.search",
                        "memory.galaxy.focused.name",
                        "memory.galaxy.focused.info"
                    )
                } else {
                    listOf("memory.mode.archive", "memory.universe.search", "memory.galaxy.settings")
                }
                val back = if (enter) "返回全部星系" else "离开星图"
                compose.onNodeWithContentDescription(if (enter) "离开星图" else "返回全部星系").assertDoesNotExist()
                val targets = tags.map { compose.onNodeWithTag(it) } + compose.onNodeWithContentDescription(back)
                val bounds = targets.map { it.fetchSemanticsNode().boundsInRoot }
                val minimum = with(compose.density) { 48.dp.roundToPx() } - 1
                bounds.forEachIndexed { index, rect ->
                    assertTrue("small target $index at $fontScale", rect.width >= minimum && rect.height >= minimum)
                    bounds.drop(index + 1).forEach { other ->
                        assertFalse("overlap at $fontScale: $rect / $other", rect.overlaps(other))
                    }
                }
            }
        }
    }

    @Test
    fun compactArchiveAndSkyShareOneSwitchAndSearchIsStillReachable() {
        var sky by mutableStateOf(false)
        compose.setContent {
            val density = Density(LocalDensity.current.density, 2f)
            CompositionLocalProvider(LocalDensity provides density) {
                InfosetVisualTheme(night = true, env = InfosetEnv(reducedMotion = true, fontScale = 2f)) {
                    Box(Modifier.width(320.dp)) {
                        if (sky) {
                            UniverseToolbar(
                                mode = MemoryDisplayMode.SKY,
                                changeMode = { sky = it == MemoryDisplayMode.SKY },
                                focused = false,
                                name = null,
                                onOverview = {},
                                onInfo = {},
                                onSearch = {},
                                searchButton = remember { FocusRequester() },
                                chrome = {},
                            )
                        } else {
                            ArchiveToolbar("", {}, 3, onSky = { sky = true })
                        }
                    }
                }
            }
        }
        val dock = compose.onNodeWithTag("memory.mode.dock")
        val modes = dock.fetchSemanticsNode().boundsInRoot
        val capture = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("captureWalkthrough") == "true"
        if (capture) captureJourneyWindow("atlas-compact-archive.png")
        val search = compose.onNodeWithTag("memory.archive.search.open")
        assertFalse(modes.overlaps(search.fetchSemanticsNode().boundsInRoot))
        if (atlasBefore) compose.onNodeWithTag("memory.mode.archive").assertIsSelected()
        else compose.onNodeWithTag("memory.mode.archive").assertDoesNotExist()
        compose.onNodeWithTag("memory.mode.sky").performClick()
        if (atlasBefore) compose.onNodeWithTag("memory.mode.sky").assertIsSelected()
        else compose.onNodeWithTag("memory.mode.sky").assertDoesNotExist()
        assertEquals(modes, dock.fetchSemanticsNode().boundsInRoot)
        if (capture) captureJourneyWindow("atlas-compact-sky.png")
        compose.onNodeWithTag("memory.mode.archive").performClick()
        search.performClick()
        compose.onNodeWithTag("memory.archive.search").assertExists()
        dock.assertDoesNotExist()
        compose.onNodeWithTag("memory.archive.search.close").performClick()
        if (atlasBefore) compose.onNodeWithTag("memory.mode.archive").assertIsSelected()
        else compose.onNodeWithTag("memory.mode.archive").assertDoesNotExist()
    }
}
