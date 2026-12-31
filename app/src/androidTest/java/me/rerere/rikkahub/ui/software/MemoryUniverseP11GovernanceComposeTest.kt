package me.rerere.rikkahub.ui.software

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.data.memory.universe.InspectorChangeItem
import me.rerere.rikkahub.data.memory.universe.ProposalInboxItem
import me.rerere.rikkahub.data.memory.universe.ProposalInboxKind
import me.rerere.rikkahub.data.memory.universe.SyncConflictItem
import me.rerere.rikkahub.data.memory.universe.UndoPreviewUiModel
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncConflictChoice
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseMembership
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.AtomDetailScreen
import me.rerere.rikkahub.ui.pages.software.universe.inspector.ProposalInbox
import me.rerere.rikkahub.ui.pages.software.universe.inspector.SyncConflictScreen
import me.rerere.rikkahub.ui.pages.software.universe.inspector.UndoPreview
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP11GovernanceComposeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun u7_undoPreviewDirectExecutesOnlyAfterConfirmation() {
        var requested: String? = null
        compose.setContent {
            InfosetVisualTheme(night = true) {
                UndoPreview(
                    preview = UndoPreviewUiModel.Direct("direct", listOf("当前关注"), 3),
                    onDismiss = {},
                    onUndoDirect = { requested = it },
                    onUndoCascade = {},
                    onManualRestore = {},
                )
            }
        }
        compose.onNodeWithText("撤销后会恢复到这次变化之前的 Galaxy 与归属状态。").assertIsDisplayed()
        compose.onNodeWithTag("memory.inspector.undo.direct").performClick()
        compose.runOnIdle { assertEquals("direct", requested) }
    }

    @Test
    fun u7_undoPreviewCascadeListsDependentChanges() {
        var requested: String? = null
        compose.setContent {
            InfosetVisualTheme(night = true) {
                UndoPreview(
                    preview =
                    UndoPreviewUiModel.CascadeRequired(
                        changeId = "root",
                        galaxyNames = listOf("关于隐"),
                        affectedAtomCount = 1,
                        laterChanges = listOf(change("later-a", "后来又改了名称"), change("later-b", "后来调整了归属")),
                    ),
                    onDismiss = {},
                    onUndoDirect = {},
                    onUndoCascade = { requested = it },
                    onManualRestore = {},
                )
            }
        }
        compose.onNodeWithText("之后还有 2 次改动依赖这次变化。").assertIsDisplayed()
        compose.onNodeWithText("· 后来又改了名称").assertIsDisplayed()
        compose.onNodeWithTag("memory.inspector.undo.cascade").performClick()
        compose.runOnIdle { assertEquals("root", requested) }
    }

    @Test
    fun u7_undoPreviewUnavailableOffersManualRestoreSeam() {
        var requested: String? = null
        compose.setContent {
            InfosetVisualTheme(night = true) {
                UndoPreview(
                    preview = UndoPreviewUiModel.Unavailable("blocked", listOf("学习"), 1, "涉及已删除的记忆，当前无法安全直接还原。"),
                    onDismiss = {},
                    onUndoDirect = {},
                    onUndoCascade = {},
                    onManualRestore = { requested = it },
                )
            }
        }
        compose.onNodeWithText("涉及已删除的记忆，当前无法安全直接还原。").assertIsDisplayed()
        compose.onNodeWithTag("memory.inspector.undo.manual").performClick()
        compose.runOnIdle { assertEquals("blocked", requested) }
    }

    @Test
    fun whyHereOffersInspectorEntry() {
        val atom = MemoryAtom(
            id = "why-here-atom",
            memoryId = "test:why-here",
            statement = "来自真实归属关系的记忆。",
            createdAt = 1L,
            updatedAt = 1L,
        )
        val galaxy = UniverseGalaxy(
            id = "focus", memoryId = atom.memoryId, name = "当前关注",
            description = null, colorKey = null, createdAt = 1L, updatedAt = 1L,
            seedKey = null, origin = "USER", status = "ACTIVE",
            redirectToId = null, formHint = null, revision = 1,
        )
        val snapshot = UniverseSnapshot.empty(atom.memoryId).copy(
            atoms = listOf(atom),
            activeGalaxies = listOf(galaxy),
            membersByGalaxy = mapOf(galaxy.id to listOf(atom.id)),
            activeMembershipsByAtom = mapOf(atom.id to listOf(
                UniverseMembership(galaxy.id, atom.id, "ANCHOR", "USER", false, 1.0),
            )),
            anchorByAtom = mapOf(atom.id to galaxy.id),
            version = 1L,
        )
        var openedAtom: String? = null
        compose.setContent {
            InfosetVisualTheme(night = true) {
                AtomDetailScreen(
                    memoryId = atom.memoryId,
                    atom = atom,
                    snapshot = snapshot,
                    focusedGalaxyId = galaxy.id,
                    coreResult = null,
                    onBack = {},
                    onEdit = {},
                    onDelete = {},
                    onLocateInGalaxy = {},
                    onOpenMarkdownSource = { _, _ -> },
                    onOpenChatSource = { _, _ -> },
                    onOpenInspectorForAtom = { openedAtom = it },
                )
            }
        }
        compose.onNodeWithText("主归属是「当前关注」").performScrollTo().assertIsDisplayed()
        // A single, accessible clock icon now lives in the persistent top bar.
        compose.onNodeWithTag("memory.atom.why-here.inspector").assertDoesNotExist()
        compose.onNodeWithContentDescription("变化记录").assertIsDisplayed()
        compose.runOnIdle { assertEquals(null, openedAtom) }
        compose.onNodeWithTag("memory.atom.history").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(atom.id, openedAtom) }
    }

    @Test
    fun proposalInboxShowsUserDecisionActions() {
        var accepted = false
        var rejected = false
        compose.setContent {
            InfosetVisualTheme(night = true) {
                ProposalInbox(
                    proposals =
                    listOf(
                        ProposalInboxItem(
                            id = "proposal",
                            kind = "MERGE",
                            category = ProposalInboxKind.AIRE_REQUEST,
                            reason = "长期主题重叠",
                            basisLines = listOf("重叠度：82%"),
                            score = 0.82,
                            runsObserved = 3,
                            firstSeenAt = 1L,
                            lastSeenAt = 2L,
                            expiresAt = null,
                            targetNames = listOf("学习"),
                            atomCount = 2,
                        )
                    ),
                    onBack = {},
                    onAccept = { accepted = true },
                    onReject = { rejected = true },
                )
            }
        }
        compose.onNodeWithTag("memory.proposals.accept").performClick()
        compose.onNodeWithTag("memory.proposals.reject").performClick()
        compose.runOnIdle {
            assertTrue(accepted)
            assertTrue(rejected)
        }
    }

    @Test
    fun syncConflictKeepsTechnicalInfoFoldedAndUsesDedicatedChoices() {
        var choice: GalaxySyncConflictChoice? = null
        compose.setContent {
            InfosetVisualTheme(night = true) {
                SyncConflictScreen(
                    conflicts =
                    listOf(
                        SyncConflictItem(
                            proposalId = "sync",
                            galaxyName = "当前关注",
                            diffLines = listOf("名称：本机「当前关注」→ 远端「Focus」"),
                            localName = "当前关注",
                            remoteName = "Focus",
                            localDescription = null,
                            remoteDescription = null,
                            localStatus = "ACTIVE",
                            remoteStatus = "ACTIVE",
                            localLock = "CONFIRM",
                            remoteLock = "CONFIRM",
                            localMembershipCount = 2,
                            remoteMembershipCount = 3,
                            localAliases = emptyList(),
                            remoteAliases = emptyList(),
                            technicalInfo = mapOf("remoteHash" to "secret-hash"),
                        )
                    ),
                    onBack = {},
                    onResolve = { _, value -> choice = value },
                )
            }
        }
        assertFalse(compose.onAllNodesWithTag("memory.sync-conflicts.technical").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("memory.sync-conflicts.union").performClick()
        compose.runOnIdle { assertEquals(GalaxySyncConflictChoice.UNION_MEMBERSHIPS, choice) }
    }

    private fun change(id: String, headline: String) =
        InspectorChangeItem(
            id = id,
            kind = "RENAME",
            actorKind = "USER",
            actorId = "user:self",
            headline = headline,
            actorLabel = "隐",
            executionSource = "InfoSET",
            reason = null,
            basisLines = emptyList(),
            affectedAtomCount = 0,
            createdAt = 1L,
            undoable = true,
            undone = false,
            beforeGalaxies = emptyList(),
            afterGalaxies = emptyList(),
            addedAtomIds = emptyList(),
            removedAtomIds = emptyList(),
            lineage = emptyList(),
            conversationIds = emptyList(),
            technicalInfo = emptyMap(),
        )
}
