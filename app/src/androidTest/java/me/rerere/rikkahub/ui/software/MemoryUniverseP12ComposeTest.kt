package me.rerere.rikkahub.ui.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.software.universe.NebulaInfoSheet
import me.rerere.rikkahub.ui.pages.software.universe.NebulaVisual
import me.rerere.rikkahub.ui.pages.software.universe.inspector.EventDetailScreen
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaFramePolicy
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaInspectorRoute
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaPresentation
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaSourceKind
import me.rerere.rikkahub.ui.pages.software.universe.events.RecentPhenomenaSheet
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP12ComposeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun u11_reducedMotionHasZeroEventClockAndRecentListStillOpensDetail() {
        assertFalse(
            PhenomenaFramePolicy.allowed(
                active = true,
                reducedMotion = true,
                eventsEnabled = true,
                eventAnimationAllowed = true,
                hasPlaying = true,
                cameraMoving = false,
                skyVisible = true,
                detailOpen = false,
            )
        )
        compose.setContent {
            var selected by remember { mutableStateOf<PhenomenaPresentation?>(null) }
            InfosetVisualTheme(night = true) {
                val item = presentation()
                if (selected == null) {
                    RecentPhenomenaSheet(
                        items = listOf(item),
                        onDismiss = {},
                        onOpen = { selected = it },
                    )
                } else {
                    EventDetailScreen(
                        event = selected!!,
                        onBack = { selected = null },
                        onOpenAtom = {},
                    )
                }
            }
        }
        compose.onNodeWithText("彗星回归").assertIsDisplayed()
        compose.onNodeWithTag("memory.phenomena.item.event").performClick()
        compose.onNodeWithTag("memory.phenomena.detail").assertIsDisplayed()
        compose.onNodeWithText("为什么发生").assertIsDisplayed()
    }

    @Test
    fun eventsDisabledStillKeepsRecentListReachable() {
        assertFalse(
            PhenomenaFramePolicy.allowed(
                active = true,
                reducedMotion = false,
                eventsEnabled = false,
                eventAnimationAllowed = true,
                hasPlaying = true,
                cameraMoving = false,
                skyVisible = true,
                detailOpen = false,
            )
        )
        compose.setContent {
            InfosetVisualTheme(night = true) {
                RecentPhenomenaSheet(listOf(presentation()), onDismiss = {}, onOpen = {})
            }
        }
        compose.onNodeWithTag("memory.phenomena.sheet").assertIsDisplayed()
        compose.onNodeWithText("彗星回归").assertIsDisplayed()
    }

    @Test
    fun pendingBirthNebulaOffersExistingProposalInboxEntry() {
        var opened = false
        compose.setContent {
            InfosetVisualTheme(night = true) {
                NebulaInfoSheet(
                    nebula =
                        NebulaVisual(
                            fingerprint = "fp",
                            memberIds = listOf("a", "b", "c"),
                            cohesion = .82,
                            days = 4,
                            sources = 3,
                            persistence = 3,
                            proposalId = "proposal",
                            anchorGalaxyIds = listOf("g"),
                        ),
                    onDismiss = {},
                    onEstablishGalaxy = { opened = true },
                )
            }
        }
        compose.onNodeWithText("这些记忆最近经常一起出现").assertIsDisplayed()
        compose.onNodeWithTag("memory.nebula.establish").performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    private fun presentation() =
        PhenomenaPresentation(
            eventId = "event",
            kind = UniverseEventKind.COMET,
            kindLabel = "彗星回归",
            occurredAt = 1L,
            subjectLabel = "成都的记忆",
            seen = false,
            summary = "因为一句话重新被想起。",
            facts = listOf("Recall：浮现"),
            route = PhenomenaInspectorRoute(PhenomenaSourceKind.TRACE, "trace"),
            technicalFacts = listOf("source id · trace", "event id · event"),
        )
}
