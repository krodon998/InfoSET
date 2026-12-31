package me.rerere.rikkahub.service

import me.rerere.rikkahub.data.datastore.AutonomousActivityKind
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.updateActivityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AireNudgeRuntimeTest {
    @Test fun activityWindowIsStablePerOwnerAndNeverNarration() {
        val a = kotlin.uuid.Uuid.random()
        val b = kotlin.uuid.Uuid.random()
        val first = me.rerere.rikkahub.data.model.activityConversationId(a)
        assertEquals(first, me.rerere.rikkahub.data.model.activityConversationId(a))
        assertFalse(first == me.rerere.rikkahub.data.model.activityConversationId(b))
        assertFalse(first == me.rerere.rikkahub.data.model.softwarePrimaryConversationId(a))
    }

    private val tools = setOf(
        "infoset_shared_state", "infoset_now_manage", "infoset_now_interact", "infoset_now_post",
        "infoset_diary", "infoset_reading", "infoset_add_prize", "mailbox_query", "mailbox_write_letter",
        "mailbox_draft", "mailbox_open_letter", "memory_atom_find", "memory_dream_sweep", "memory_ledger",
        "memory_segment", "memory_regenerate_segment", "memory_galaxy_transfer", "memory_atom_commit",
        "infoset_habitat_room", "infoset_favorites", "infoset_tasks", "infoset_agenda", "infoset_vault_intent",
        "github_project_files", "mcp__garden__turn", "mcp__files__save", "infoset_event_inbox", "activity_journal",
    )
    private val all = AutonomousActivityKind.entries.toSet()

    @Test fun memoryPublishingIsOfferedOnlyWithTheLiveGalaxyToolAndOrganizingAccess() {
        val options = setOf("memory_review", "memory_galaxy_manage")
        val organizing = setOf(AutonomousActivityKind.ORGANIZE)
        assertEquals("memory_review", heartbeatAgenda(organizing, options, false, 0).preferred)
        assertEquals("", heartbeatAgenda(organizing, options - "memory_galaxy_manage", false, 0).prompt)
        assertFalse("memory_review" in heartbeatAgenda(setOf(AutonomousActivityKind.PLAY), options, false, 0).prompt)
    }

    @Test fun disabledServicesAreNeverSuggestedDuringRotation() {
        val limited = tools.filterNot { it.startsWith("mailbox_") || it.startsWith("memory_") || it.startsWith("mcp__") }.toSet()
        val options = (0..30).joinToString { heartbeatAgenda(all, limited, false, it).prompt }
        for (hidden in listOf("信箱", "写一封信", "memory_", "星系", "MCP", "mcp")) assertFalse(hidden in options)
        for (shown in listOf("待办", "抽奖池", "收藏室", "书架", "续写", "日记", "此刻")) assertTrue(shown in options)
    }

    @Test fun wakeRotatesOnlyPermittedActionsAndKeepsDetailsPrivate() {
        val create = heartbeatAgenda(setOf(AutonomousActivityKind.CREATE), tools, true, 3)
        assertTrue(create.prompt.startsWith("用 infoset_diary"))
        assertEquals("infoset_diary", create.preferred)
        assertFalse(create.prompt.contains("待办"))
        val maintenance = setOf(AutonomousActivityKind.MAINTAIN)
        val maintain = heartbeatAgenda(maintenance, tools, true, 0, taskCount = 9)
        assertTrue(maintain.prompt.contains("9 件"))
        assertFalse(maintain.prompt.contains("日记"))
        assertFalse(maintain == heartbeatAgenda(maintenance, tools, true, 1, taskCount = 9))
        assertEquals("", heartbeatAgenda(emptySet(), tools, true, 0).prompt)
    }

    @Test fun liveInboxOnlyAddsRoutingHintsToPermittedHeartbeats() {
        for (kind in all) {
            val plan = heartbeatAgenda(setOf(kind), tools, false, 0, pendingInbox = true)
            assertTrue(plan.prompt.startsWith("用 infoset_event_inbox"))
            assertEquals("infoset_event_inbox", plan.preferred)
            assertTrue(plan.prompt.contains("成功后"))
            assertFalse(heartbeatAgenda(setOf(kind), tools, false, 0).prompt.contains("infoset_event_inbox"))
        }
        assertEquals("", heartbeatAgenda(emptySet(), tools, false, 0, true).prompt)
        assertEquals("infoset_diary", heartbeatAgenda(setOf(AutonomousActivityKind.CREATE), tools, true, 0, true).preferred)
        assertEquals("infoset_agenda", heartbeatAgenda(setOf(AutonomousActivityKind.MAINTAIN),
            setOf("infoset_agenda"), true, 0, true).preferred)
    }

    @Test fun allAreasAreVisibleEvenWhenTwoInboxEventsTakePriority() {
        val plan = heartbeatAgenda(all, tools, true, 2, true)
        for (word in listOf("叙说", "此刻状态", "动态", "日记", "信箱", "写信", "小说创作", "共读", "抽奖池",
            "游戏 MCP", "其他 MCP", "GitHub", "记忆片段", "星系", "栖所", "收藏室", "日历", "待办")) {
            assertTrue(word, word in plan.prompt)
        }
        assertTrue(plan.prompt.length < 420)
        assertFalse("mcp__garden__turn" in plan.prompt)
        assertFalse("mcp__files__save" in plan.prompt)
    }

    @Test fun noUnregisteredToolsOrPartialRecipesAreSuggested() {
        val reduced = tools - setOf("memory_dream_sweep", "memory_regenerate_segment", "mailbox_query", "infoset_now_interact")
        for (turn in 0..40) {
            val plan = heartbeatAgenda(all, reduced, false, turn)
            assertTrue(plan.preferred == null || plan.preferred in reduced)
            for (word in listOf("memory_dream_sweep", "重写", "拆阅", "写信", "点赞或回复")) {
                assertFalse(word in plan.prompt)
            }
        }
        val single = heartbeatAgenda(setOf(AutonomousActivityKind.PLAY), tools, false, 0).prompt
        assertTrue("游戏 MCP" in single)
        for (hidden in listOf("其他 MCP", "GitHub", "日记", "小说创作", "记忆", "待办")) assertFalse(hidden in single)
    }

    @Test fun independentReadActionsRemainAvailableWithoutTheirCompanionMutationTool() {
        val create = setOf(AutonomousActivityKind.CREATE)
        val options = setOf("infoset_now_manage", "mailbox_query")
        val plans = (0..5).joinToString { heartbeatAgenda(create, options, false, it).prompt }
        assertTrue(plans.contains("查看已有动态和未读互动"))
        assertTrue(plans.contains("查看信件的到期状态"))
        assertFalse(plans.contains("点赞或回复"))
        assertFalse(plans.contains("拆阅"))
        val play = heartbeatAgenda(setOf(AutonomousActivityKind.PLAY), setOf("mcp__Galatea__list"), false, 0)
        assertTrue("游戏 MCP" !in play.prompt || "查存档" in play.prompt)
        assertTrue("查存档" in play.prompt)
        assertFalse("其他 MCP" in play.prompt)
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
