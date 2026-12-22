package me.rerere.rikkahub.service

import me.rerere.rikkahub.data.datastore.AutonomousActivityKind
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.updateActivityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AireNudgeRuntimeTest {
    @Test fun disabledServicesAreNeverSuggestedDuringRotation() {
        val facts = AireNudgeStateFacts(2, 3, true, true, false)
        val options = (0..30).joinToString { turn ->
            heartbeatAgenda(AutonomousActivityKind.entries.toSet(), facts, false, turn,
                mailbox = false, memory = false, game = false, mcp = false)
        }
        for (hidden in listOf("信箱", "写一封信", "memory_", "星系", "MCP", "mcp")) assertFalse(hidden in options)
        for (shown in listOf("待办", "抽奖池", "收藏室", "书架", "续写", "日记", "此刻"))
            assertTrue(shown in options)
    }

    @Test fun wakeRotatesOnlyPermittedActionsAndKeepsDetailsPrivate() {
        val facts = AireNudgeStateFacts(11, 9, true, false, false)
        val create = heartbeatAgenda(setOf(AutonomousActivityKind.CREATE), facts, true, 3)
        assertTrue(create.startsWith("用 infoset_diary"))
        assertFalse(create.contains("待办"))
        val maintain = heartbeatAgenda(setOf(AutonomousActivityKind.MAINTAIN), facts, true, 0)
        assertTrue(maintain.contains("9 件"))
        assertFalse(maintain.contains("日记"))
        assertFalse(maintain == heartbeatAgenda(setOf(AutonomousActivityKind.MAINTAIN), facts, true, 1))
        assertEquals("", heartbeatAgenda(emptySet(), facts, true, 0))
    }

    @Test fun liveInboxOnlyAddsRoutingHintsToPermittedHeartbeats() {
        val facts = AireNudgeStateFacts(2, 3, false, false, false)
        for (kind in AutonomousActivityKind.entries) {
            val plan = heartbeatAgenda(setOf(kind), facts, false, 0, pendingInbox = true)
            assertTrue(plan.startsWith("用 infoset_event_inbox"))
            assertTrue(plan.contains("成功后"))
            assertFalse(heartbeatAgenda(setOf(kind), facts, false, 0).contains("infoset_event_inbox"))
        }
        assertEquals("", heartbeatAgenda(emptySet(), facts, false, 0, pendingInbox = true))
        assertTrue(heartbeatAgenda(setOf(AutonomousActivityKind.CREATE), facts, true, 0, true)
            .startsWith("用 infoset_diary"))
    }

    private fun gate(
        enabled: Boolean = true,
        paused: Boolean = false,
        minute: Int = 12 * 60,
        start: Int = 8 * 60,
        end: Int = 23 * 60,
        foreground: Boolean = false,
        powerSave: Boolean = false,
        busy: Boolean = false,
        duplicate: Boolean = false,
        completed: Int = 0,
        max: Int = 4,
    ) = decideAireNudgeGate(
        AireNudgeGateInput(enabled, paused, minute, start, end, foreground, powerSave, busy, duplicate, completed, max)
    )

    @Test fun disabledStopsBeforeRuntime() = assertEquals(AireNudgeGate.DISABLED, gate(enabled = false))
    @Test fun pausedStopsBeforeRuntime() = assertEquals(AireNudgeGate.PAUSED, gate(paused = true))
    @Test fun quietWindowSkips() = assertEquals(AireNudgeGate.QUIET, gate(minute = 2 * 60))
    @Test fun foregroundInteractionSkips() = assertEquals(AireNudgeGate.FOREGROUND, gate(foreground = true))
    @Test fun powerSaveSkips() = assertEquals(AireNudgeGate.POWER_SAVE, gate(powerSave = true))
    @Test fun activeRuntimeTaskSkipsInsteadOfDuplicatingWork() = assertEquals(AireNudgeGate.BUSY, gate(busy = true))
    @Test fun duplicateNudgeIsMerged() = assertEquals(AireNudgeGate.DUPLICATE, gate(duplicate = true))
    @Test fun completedDailyBudgetStopsNewAction() = assertEquals(AireNudgeGate.BUDGET_REACHED, gate(completed = 4, max = 4))

    @Test fun crossingMidnightWindowWorks() {
        assertTrue(isAireNudgeActiveMinute(23 * 60 + 30, 22 * 60, 7 * 60))
        assertTrue(isAireNudgeActiveMinute(6 * 60, 22 * 60, 7 * 60))
        assertFalse(isAireNudgeActiveMinute(12 * 60, 22 * 60, 7 * 60))
    }

    @Test fun emptyStateCanChooseNormalNoOp() {
        assertEquals(
            AireNudgeAction.REST,
            decideAireNudgeAction(
                AireNudgeStateFacts(0, 0, false, false, false),
                AutonomousActivityKind.entries.toSet(),
            )
        )
    }

    @Test fun unchangedRoomDoesNotRepeatLocalAction() {
        assertEquals(
            AireNudgeAction.ASK_MODEL,
            decideAireNudgeAction(
                AireNudgeStateFacts(3, 0, true, true, false),
                AutonomousActivityKind.entries.toSet(),
            )
        )
    }

    @Test fun roomCanUseLocalDeterministicReadOnlyAction() {
        assertEquals(
            AireNudgeAction.LOOK_ROOM,
            decideAireNudgeAction(
                AireNudgeStateFacts(3, 0, false, false, false),
                setOf(AutonomousActivityKind.ORGANIZE),
            )
        )
    }

    @Test fun pendingOwnTaskCanUseLocalReadOnlyAction() {
        assertEquals(
            AireNudgeAction.CHECK_TASKS,
            decideAireNudgeAction(
                AireNudgeStateFacts(0, 2, false, false, false),
                setOf(AutonomousActivityKind.MAINTAIN),
            )
        )
    }

    @Test fun modelCannotEscalateOutsideAllowedLocalActions() {
        val facts = AireNudgeStateFacts(4, 2, true, true, true)
        assertEquals(
            AireNudgeAction.REST,
            normalizeAireNudgeModelChoice("LOOK_ROOM", facts, setOf(AutonomousActivityKind.MAINTAIN))
        )
        assertEquals(
            AireNudgeAction.CHECK_TASKS,
            normalizeAireNudgeModelChoice("CHECK_TASKS", facts, setOf(AutonomousActivityKind.MAINTAIN))
        )
    }

    @Test fun scheduleUsesSamePersistedPolicyAndStopsWhenPaused() {
        val base = Settings()
        val enabled = base.updateActivityPolicy(base.assistantId) {
            it.copy(enabled = true, paused = false, heartbeatIntervalMinutes = 90)
        }
        val schedules = desiredAireNudgeSchedules(enabled)
        assertEquals(1, schedules.size)
        assertEquals(90, schedules.single().intervalMinutes)

        val paused = enabled.updateActivityPolicy(enabled.assistantId) { it.copy(paused = true) }
        assertTrue(desiredAireNudgeSchedules(paused).isEmpty())

        val resumed = paused.updateActivityPolicy(paused.assistantId) { it.copy(paused = false) }
        assertEquals(schedules, desiredAireNudgeSchedules(resumed))
    }
}
