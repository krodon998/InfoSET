package me.rerere.rikkahub.ui.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.ui.pages.software.universe.UniverseAmbientRotationEffect
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSemanticItem
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSemanticKind
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSemanticsLayer
import me.rerere.rikkahub.ui.pages.software.visual.InfosetEnv
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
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
                                description = "星系 测试星系，1 条记忆",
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
            .onNodeWithContentDescription("星系 测试星系，1 条记忆")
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
}
