package me.rerere.rikkahub.ui.software

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveControls
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveFilter
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.memory.universe.buildArchiveUiState
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.ArchiveScreen
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP10LargeDataTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun u9_5000AtomsArchiveSearchFilterSelectionStayResponsive() {
        val snapshot = fixture()
        val searchStarted = SystemClock.elapsedRealtimeNanos()
        val searched =
            buildArchiveUiState(
                snapshot = snapshot,
                controls = ArchiveControls(searchQuery = UNIQUE_QUERY),
                nowMillis = NOW,
            )
        val searchMs =
            (SystemClock.elapsedRealtimeNanos() - searchStarted) / 1_000_000.0
        Log.i(
            "P10ArchivePerf",
            "P10_U9_SEARCH_MS=$searchMs environment=androidTest_api35_or_local_emulator atoms=5000",
        )
        assertEquals(listOf(TARGET_ID), searched.searchResultIds)
        assertTrue(searchMs < 2_000.0)

        var controls by mutableStateOf(ArchiveControls())
        compose.setContent {
            InfosetVisualTheme(night = true) {
                ArchiveScreen(
                    state =
                    buildArchiveUiState(
                        snapshot = snapshot,
                        controls = controls,
                        nowMillis = NOW,
                    ),
                    onSearchQueryChange = {
                        controls = controls.copy(searchQuery = it)
                    },
                    onFilterChange = {
                        controls = controls.copy(currentFilter = it)
                    },
                    onSelectAtom = {},
                    onToggleSelection = { row ->
                        val next = controls.selectedAtomIds.toMutableSet()
                        if (!next.add(row.atom.id)) next.remove(row.atom.id)
                        controls =
                            controls.copy(
                                selectedAtomIds = next,
                                currentGalaxyGroupContext =
                                controls.currentGalaxyGroupContext
                                    ?: row.groupGalaxyId,
                            )
                    },
                    onSelectAllVisible = {
                        val visible =
                            buildArchiveUiState(snapshot, controls, NOW)
                                .visibleAtomIds
                                .toSet()
                        controls = controls.copy(selectedAtomIds = visible)
                    },
                    onClearSelection = {
                        controls =
                            controls.copy(
                                selectedAtomIds = emptySet(),
                                currentGalaxyGroupContext = null,
                            )
                    },
                    onAssignSelection = {},
                    onUnassignSelection = {},
                    onSetPrimarySelection = {},
                    onCreateGalaxyFromSelection = { _, _, _ -> },
                    onPinSelection = {},
                    onDeleteSelection = {},
                    onRestoreArchivedGalaxy = {},
                    actionError = null,
                )
            }
        }

        compose.onNodeWithTag("memory.archive.list").fetchSemanticsNode()
        compose
            .onNodeWithTag("memory.archive.filter/by_galaxy")
            .performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory.archive.search.open").performClick()
        compose
            .onNodeWithTag("memory.archive.search")
            .performTextInput(MULTI_QUERY)
        compose.waitForIdle()

        compose
            .onAllNodesWithTag("memory.archive.atom/$MULTI_ID")
            .onFirst()
            .performTouchInput { longClick() }
        compose.onNodeWithTag("memory.archive.selection.bar").fetchSemanticsNode()
        compose.runOnIdle {
            assertEquals(setOf(MULTI_ID), controls.selectedAtomIds)
            assertEquals(ArchiveFilter.BY_GALAXY, controls.currentFilter)
        }

        compose.onNodeWithTag("memory.archive.selection.exit").performClick()
        compose
            .onNodeWithTag("memory.archive.search")
            .performTextReplacement(UNIQUE_QUERY)
        compose.waitForIdle()
        compose
            .onAllNodesWithTag("memory.archive.atom/$TARGET_ID")
            .onFirst()
            .fetchSemanticsNode()
    }

    private fun fixture(): UniverseSnapshot {
        val atoms =
            List(5_000) { index ->
                MemoryAtom(
                    id = atomId(index),
                    memoryId = LIBRARY,
                    statement =
                    if (index == TARGET_INDEX) {
                        "U9 $UNIQUE_QUERY"
                    } else {
                        "U9 synthetic archive atom $index sector ${index % 6}"
                    },
                    topic = "U9 topic ${index % 31}",
                    tags = listOf("u9-tag-${index % 17}"),
                    people =
                    if (index % 13 == 0) {
                        listOf("U9 person")
                    } else {
                        emptyList()
                    },
                    createdAt = NOW - index,
                    updatedAt = NOW - index,
                )
            }
        val galaxies =
            List(6) { index ->
                MemoryGalaxyEntity(
                    id = galaxyId(index),
                    memoryId = LIBRARY,
                    name = "U9 Galaxy $index",
                    createdByActorId = "test",
                    createdAt = NOW - 10_000L + index,
                    updatedAt = NOW,
                    status = "ACTIVE",
                    revision = 1,
                )
            }
        val memberships =
            buildList {
                repeat(5_000) { index ->
                    val primary = index % 6
                    add(
                        MemoryGalaxyMembershipEntity(
                            galaxyId = galaxyId(primary),
                            atomId = atomId(index),
                            addedByActorId = "test",
                            createdAt = NOW,
                            role = if (index % 41 == 0) "ANCHOR" else "MEMBER",
                        )
                    )
                    if (index % 11 == 0) {
                        add(
                            MemoryGalaxyMembershipEntity(
                                galaxyId = galaxyId((primary + 1) % 6),
                                atomId = atomId(index),
                                addedByActorId = "test",
                                createdAt = NOW + 1L,
                                role = "MEMBER",
                            )
                        )
                    }
                }
            }
        return buildUniverseSnapshot(
            memoryId = LIBRARY,
            atoms = atoms,
            galaxies = galaxies,
            memberships = memberships,
            events = emptyList(),
            proposals = emptyList(),
        )
    }

    private fun atomId(index: Int) = "$LIBRARY:atom:$index"

    private fun galaxyId(index: Int) = "$LIBRARY:galaxy:$index"

    private companion object {
        const val LIBRARY = "test:p10-u9"
        const val NOW = 1_900_000_000_000L
        const val TARGET_INDEX = 4_999
        const val UNIQUE_QUERY = "unique-p10-target-4999"
        const val MULTI_QUERY = "U9 synthetic archive atom 0 sector 0"
        const val TARGET_ID = "$LIBRARY:atom:$TARGET_INDEX"
        const val MULTI_ID = "$LIBRARY:atom:0"
    }
}
