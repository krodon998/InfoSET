package me.rerere.rikkahub.ui.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import me.rerere.rikkahub.data.memory.universe.ChangeActorFilter
import me.rerere.rikkahub.data.memory.universe.InspectorChangeItem
import me.rerere.rikkahub.data.memory.universe.InspectorChangePage
import me.rerere.rikkahub.data.memory.universe.InspectorGalaxyState
import me.rerere.rikkahub.data.memory.universe.ProposalInboxItem
import me.rerere.rikkahub.data.memory.universe.ProposalInboxKind
import me.rerere.rikkahub.data.memory.universe.SyncConflictItem
import me.rerere.rikkahub.data.memory.universe.UndoPreviewUiModel
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncConflictChoice
import me.rerere.rikkahub.ui.pages.software.universe.inspector.ChangeDetailScreen
import me.rerere.rikkahub.ui.pages.software.universe.inspector.ChangeListScreen
import me.rerere.rikkahub.ui.pages.software.universe.inspector.ProposalInbox
import me.rerere.rikkahub.ui.pages.software.universe.inspector.SyncConflictScreen
import me.rerere.rikkahub.ui.pages.software.universe.inspector.UndoPreview
import org.junit.Rule
import org.junit.Test

class MemoryUniverseP14GovernanceTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun capture() {
        val shots = P14Capture(compose)
        val day = P14Window(night = false)
        val before = InspectorGalaxyState("g0", "旧手记", "雨季的桥与河。", "NONE", "ACTIVE")
        val after = before.copy(name = "河岸手记")
        val change = InspectorChangeItem(
            id = "change", kind = "RENAME", actorKind = "USER", actorId = "test",
            headline = "把「旧手记」改名为「河岸手记」", actorLabel = "隐", executionSource = "手动整理",
            reason = "按地点整理手稿。", basisLines = listOf("两次沿河散步的记录"),
            affectedAtomCount = 2, createdAt = P14Fixture.NOW, undoable = true, undone = false,
            beforeGalaxies = listOf(before), afterGalaxies = listOf(after), addedAtomIds = emptyList(),
            removedAtomIds = emptyList(), lineage = emptyList(), conversationIds = listOf("thread"),
            technicalInfo = mapOf("revision" to "7", "galaxyId" to "g0"),
        )
        var opened by mutableStateOf<InspectorChangeItem?>(null)
        shots.show(day) {
            val entry = opened
            if (entry == null) {
                ChangeListScreen(
                    InspectorChangePage(0, listOf(change), false), ChangeActorFilter.ALL, 1, 1, 1,
                    onBack = {
                    }, onFilterChange = {}, onOpenChange = { opened = it }, onUndoRequested = {}, onLoadMore = {},
                )
            } else {
                ChangeDetailScreen(entry, { opened = null }, {}, {}, {})
            }
        }
        shots.frame("P14-ledger", "memory.inspector.list")
        val open = "memory.inspector.change.open"
        compose.reveal(open)
        compose.onNodeWithTag(open).performClick()
        compose.runOnIdle { check(opened == change) }
        shots.frame("P14-change", "memory.inspector.detail")
        revealDetails("memory.inspector.detail.technical")
        shots.frame("P14-change-facts", "memory.inspector.detail.technical")

        val names = listOf(after.name)
        val later = change.copy(id = "later", headline = "补充了一段河岸素描")
        val previews = mapOf(
            "direct" to UndoPreviewUiModel.Direct(change.id, names, 2),
            "cascade" to UndoPreviewUiModel.CascadeRequired(change.id, names, 2, listOf(later)),
            "manual" to UndoPreviewUiModel.Unavailable(change.id, names, 2, "缺少之前的快照，请手动恢复。"),
        )
        for ((kind, preview) in previews) {
            var dismissed by mutableStateOf(false)
            shots.show(day) {
                ChangeDetailScreen(change, {}, {}, {}, {})
                if (!dismissed) {
                    UndoPreview(
                        preview,
                        { dismissed = true },
                        { error("undo") },
                        { error("cascade") },
                        { error("restore") }
                    )
                }
            }
            shots.frame("P14-undo-$kind", "memory.inspector.undo.$kind", dialog = true)
            compose.onNodeWithText("取消").performClick()
            compose.runOnIdle { check(dismissed) }
        }
        proposals(shots)
        conflicts(shots)
    }

    private fun revealDetails(tag: String) {
        compose.reveal("$tag.toggle")
        compose.onNodeWithTag("$tag.toggle").performClick()
        compose.reveal(tag)
    }

    private fun proposals(shots: P14Capture) {
        val proposal = ProposalInboxItem(
            "proposal", "CREATE_GALAXY", ProposalInboxKind.ANALYZER, "三篇手稿都写到了同一条河。",
            listOf("有两处共同地名", "连续三次观测"), .92, 3, P14Fixture.NOW, P14Fixture.NOW, null, listOf("河岸手记"), 3,
        )
        var rejected by mutableStateOf(false)
        shots.show {
            ProposalInbox(
                listOf(proposal),
                {},
                { error("accept") },
                { rejected = it == proposal },
                actionError = if (rejected) "提议已更新，请重新查看。" else null,
            )
        }
        shots.frame("P14-proposal", "memory.proposals.card")
        compose.runOnIdle { check(!rejected) }
        compose.reveal("memory.proposals.reject")
        compose.onNodeWithTag("memory.proposals.reject").performClick()
        compose.runOnIdle { check(rejected) }
        shots.frame("P14-proposal-error", "memory.proposals.inbox")
    }

    private fun conflicts(shots: P14Capture) {
        val conflict = SyncConflictItem(
            "diff", "手稿", listOf("名称与记忆归属不同"), "河岸手记 · 五月的雨和旧桥", "桥下那条河 · 回到老城的那一天",
            "五月的第一场雨。", "补入一段散步记录。", "ACTIVE", "ACTIVE", "NONE", "NONE", 3, 4,
            listOf("旧手记"), listOf("河岸"), mapOf("revision" to "7", "remoteRevision" to "9"),
        )
        val actions = mapOf(
            "keep-local" to GalaxySyncConflictChoice.KEEP_LOCAL,
            "take-remote" to GalaxySyncConflictChoice.TAKE_REMOTE,
            "union" to GalaxySyncConflictChoice.UNION_MEMBERSHIPS,
        )
        for ((action, expected) in actions) {
            var choice: GalaxySyncConflictChoice? = null
            val w = if (action == "union") P14Window(scale = 2f, reduced = true) else P14Window(night = false)
            shots.show(w) {
                SyncConflictScreen(listOf(conflict), {}, { item, pick ->
                    check(choice == null && item == conflict)
                    choice = pick
                })
            }
            if (action == "union") {
                shots.frame("P14-conflict-large", "memory.sync-conflicts")
                revealDetails("memory.sync-conflicts.technical")
                shots.frame("P14-conflict-facts", "memory.sync-conflicts.technical")
            } else if (action == "keep-local") {
                shots.frame("P14-conflict", "memory.sync-conflicts")
            }
            compose.reveal("memory.sync-conflicts.$action")
            compose.runOnIdle { check(choice == null) }
            compose.onNodeWithTag("memory.sync-conflicts.$action").performClick()
            compose.runOnIdle { check(choice == expected) }
        }
    }
}
