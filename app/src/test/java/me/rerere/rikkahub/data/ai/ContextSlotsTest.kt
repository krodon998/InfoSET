package me.rerere.rikkahub.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextSlotsTest {
    @Test fun deletingCustomSlotRemovesPresetReferencesAndSupportsRollback() {
        val slot = ContextSlot(id = "fixture", name = "fixture")
        val state = ContextPresetSlotState(slot.id, true, 3)
        val config = ContextConfiguration(slots = listOf(slot), presets = listOf(ContextPreset(name = "p", slots = listOf(state))))
        val removed = config.changed(actor = "test", reason = "delete", source = "test") { it.removeEditableSlot(slot.id) }
        assertTrue(removed.slots.none { it.id == slot.id })
        assertTrue(removed.presets.single().slots.isEmpty())
        val restored = removed.rollbackLast("test")
        assertTrue(restored.slots.any { it.id == slot.id })
        assertEquals(listOf(state), restored.presets.single().slots)
        assertTrue(runCatching { config.copy(slots = listOf(slot.copy(locked = true))).removeEditableSlot(slot.id) }.isFailure)
    }

    @Test fun customSlotImportIsVersionedIdempotentAndRejectsSystemSlots() {
        val config = ContextConfiguration()
        val slot = ContextSlot(id = "portable", name = "提示", content = "test")
        val changed = config.importCustomSlots(listOf(slot), config.version, "fixture")
        assertEquals(changed, changed.importCustomSlots(listOf(slot), changed.version, "fixture"))
        assertTrue(runCatching { changed.importCustomSlots(listOf(slot), config.version, "fixture") }.isFailure)
        assertTrue(runCatching { config.importCustomSlots(listOf(slot.copy(id = "current_user_message")), config.version, "fixture") }.isFailure)
        assertFalse(changed.rollbackLast().slots.any { it.id == slot.id })
    }

    private val environment = ContextSlotEnvironment(
        assistantId = "assistant-a",
        conversationId = "conversation-a",
        projectId = "project-a",
        modeIds = setOf("mode-a"),
        providerId = "provider-a",
        modelId = "model-a",
        activeToolNames = setOf("search"),
        memoryRecallHappened = true,
    )

    @Test
    fun `restored scope and preset cannot suppress current user message`() {
        val id = "current_user_message"
        val other = ContextSlotScope(conversationId = "another-conversation")
        val stored = ContextSlot(id = id, enabled = false, scope = other, maxTokens = 1,
            activationCondition = ContextActivationCondition(ContextActivationKind.CURRENT_MODEL, "old-model"))
        val preset = ContextPreset(name = "old", slots = listOf(
            ContextPresetSlotState(id, enabled = false, order = -1, maxTokens = 1, scopeOverride = other),
        ))
        val config = ContextConfiguration(slots = listOf(stored), presets = listOf(preset),
            activePresetId = preset.id, minimalMode = true)
        val current = config.effectiveSlots(environment).single { it.id == id }
        assertTrue(current.locked && current.enabled)
        assertEquals(ContextSlotRole.USER, current.role)
        assertEquals(null, current.maxTokens)
    }

    @Test
    fun `minimal mode retains only core recent and current user`() {
        val config = ContextConfiguration(minimalMode = true)

        val sources = config.effectiveSlots(environment).map(ContextSlot::sourceType).toSet()

        assertEquals(
            setOf(
                ContextSlotSourceType.CORE_IDENTITY,
                ContextSlotSourceType.CORE_BOND,
                ContextSlotSourceType.RECENT_RAW,
                ContextSlotSourceType.CURRENT_USER_MESSAGE,
            ),
            sources,
        )
    }

    @Test
    fun `minimal mode removes a four thousand token optional prompt`() {
        val optional = ContextSlot(id = "long-template", content = "x".repeat(16_000))
        val full = ContextConfiguration(slots = defaultContextSlots() + optional)
        val minimal = full.copy(minimalMode = true)

        fun ContextConfiguration.estimatedEditableTokens() = effectiveSlots(environment)
            .sumOf { slot -> (slot.content.length + 3) / 4 }

        assertEquals(4_000, full.estimatedEditableTokens() - minimal.estimatedEditableTokens())
    }

    @Test
    fun `preset changes switches order and budget without copying content`() {
        val custom = ContextSlot(id = "custom", content = "keep me", order = 50)
        val preset = ContextPreset(
            id = "preset",
            name = "省钱聊天",
            slots = listOf(ContextPresetSlotState("custom", enabled = false, order = 5, maxTokens = 12)),
        )
        val config = ContextConfiguration(
            slots = defaultContextSlots() + custom,
            presets = listOf(preset),
            activePresetId = preset.id,
        )

        val resolved = config.resolvedSlots(environment).single { it.id == "custom" }

        assertFalse(resolved.enabled)
        assertEquals(5, resolved.order)
        assertEquals(12, resolved.maxTokens)
        assertEquals("keep me", resolved.content)
    }

    @Test
    fun `scope and activation are both required`() {
        val matching = ContextSlot(
            id = "matching",
            scope = ContextSlotScope(global = false, projectId = "project-a"),
            activationCondition = ContextActivationCondition(ContextActivationKind.TOOL_ACTIVE, "search"),
        )
        val wrongProject = matching.copy(id = "wrong", scope = ContextSlotScope(global = false, projectId = "other"))
        val config = ContextConfiguration(slots = defaultContextSlots() + matching + wrongProject)

        val ids = config.effectiveSlots(environment).map(ContextSlot::id)

        assertTrue("matching" in ids)
        assertFalse("wrong" in ids)
    }

    @Test
    fun `history records change and rollback restores content`() {
        val before = ContextConfiguration()
        val changed = before.changed("Aire", "调整人格", "self_maintenance") { config ->
            config.copy(slots = config.slots.map { if (it.id == "core_identity") it.copy(content = "new") else it })
        }

        assertEquals("new", changed.slots.single { it.id == "core_identity" }.content)
        assertEquals(1, changed.history.size)

        val rolled = changed.rollbackLast("Aire")
        assertEquals("", rolled.slots.single { it.id == "core_identity" }.content)
        assertTrue(rolled.reloadGeneration > changed.reloadGeneration)
    }

    @Test
    fun `current user slot cannot be removed or disabled by restored configuration`() {
        val unsafe = ContextConfiguration(
            slots = listOf(
                ContextSlot(
                    id = "current_user_message",
                    sourceType = ContextSlotSourceType.CURRENT_USER_MESSAGE,
                    enabled = false,
                    locked = false,
                )
            )
        ).withRequiredDefaults()

        val current = unsafe.slots.single { it.id == "current_user_message" }
        assertTrue(current.enabled)
        assertTrue(current.locked)
        assertFalse(current.editable)
    }

    @Test fun renameIsByIdPreservesControlsAndDoesNotCommitAnOpenDraft() {
        val slot = ContextSlot(id = "prompt", content = "keep", order = 30)
        val state = ContextPresetSlotState("prompt", enabled = true, order = 20, tokenBudget = 600)
        val first = ContextPreset("p1", "同名", listOf(state))
        val second = first.copy(id = "p2")
        val live = ContextConfiguration(listOf(slot), listOf(first, second), activePresetId = "p1")
        val draft = live.copy(minimalMode = true, activePresetId = "p2")
            .applySlotEdits(listOf(slot.copy(order = 1, tokenBudget = 40)))
        val saved = live.editPreset("p2", live.version, "user", "  读书时  ")
        assertEquals("p1", saved.activePresetId)
        assertEquals(first, saved.presets.first())
        assertEquals("读书时", saved.presets.last().name)
        assertEquals(second.slots, saved.presets.last().slots)
        assertEquals("p2", saved.history.single().preset)
        assertEquals("keep", saved.slots.single().content)
        val merged = draft.afterPresetEdit(saved)
        assertEquals(40, merged.previewSlots().single().tokenBudget)
        assertTrue(merged.minimalMode)
        assertFalse(saved.minimalMode)
        assertEquals(saved.version, merged.version)
        assertEquals("读书时", merged.presets.last().name)
        assertEquals(live.presets, saved.rollbackLast().presets)
    }

    @Test fun presetDeletionOnlyRemovesTheSelectedOverridesAndCanBeReversed() {
        val slot = ContextSlot(id = "prompt", content = "keep", enabled = true)
        val one = ContextPreset("one", "一", listOf(ContextPresetSlotState("prompt", false, 10)))
        val two = one.copy(id = "two", name = "二")
        val config = ContextConfiguration(listOf(slot), listOf(one, two), activePresetId = one.id)
        assertFalse(config.previewSlots().single().enabled)
        val inactive = config.editPreset(two.id, 1, "user", null)
        assertEquals("one", inactive.activePresetId)
        assertFalse(inactive.previewSlots().single().enabled)
        val deleted = config.editPreset(one.id, 1, "user", null)
        assertEquals(null, deleted.activePresetId)
        assertEquals(listOf(two), deleted.presets)
        assertEquals(listOf(slot), deleted.previewSlots())
        assertEquals(deleted, config.afterPresetEdit(deleted))
        val restored = deleted.rollbackLast()
        assertEquals(one.id, restored.activePresetId)
        assertEquals(config.presets, restored.presets)
        assertFalse(restored.previewSlots().single().enabled)
    }

    @Test fun saveAsPreservesPreviouslySavedControlsAndBase() {
        val slot = ContextSlot(id = "reading-note", content = "shared note", order = 30, tokenBudget = 500)
        val first = ContextPreset("old", "阅读", listOf(ContextPresetSlotState(slot.id, true, 10, 150)))
        val other = ContextPreset("other", "学习", listOf(ContextPresetSlotState(slot.id, false, 20, 200)))
        val saved = ContextConfiguration(listOf(slot), listOf(first, other), activePresetId = first.id)
        val draft = saved.applySlotEdits(listOf(saved.previewSlots().single().copy(enabled = false, order = 42, tokenBudget = 70)))
        val fork = draft.saveControlsAsPreset(saved, "另存")
        assertEquals(saved.presets, fork.presets.dropLast(1))
        assertEquals(slot, fork.slots.single())
        assertFalse(fork.previewSlots().single().enabled)
        assertEquals(42, fork.previewSlots().single().order)
        assertEquals(70, fork.previewSlots().single().tokenBudget)
        assertTrue(fork.copy(activePresetId = first.id).previewSlots().single().enabled)
        assertEquals(150, fork.copy(activePresetId = first.id).previewSlots().single().tokenBudget)
        assertEquals(500, fork.copy(activePresetId = null).previewSlots().single().tokenBudget)
        val baseDraft = saved.copy(activePresetId = null).applySlotEdits(listOf(slot.copy(enabled = false, tokenBudget = 25)))
        val baseFork = baseDraft.saveControlsAsPreset(saved, "另存基础")
        assertEquals(25, baseFork.previewSlots().single().tokenBudget)
        assertEquals(slot, baseFork.copy(activePresetId = null).previewSlots().single())
    }

    @Test fun presetVersionGuardRejectsStaleOrInvalidActions() {
        val one = ContextPreset("one", "晚间", emptyList())
        val config = ContextConfiguration(presets = listOf(one), version = 10)
        for (bad in listOf("   ", "x".repeat(81), "x\ny")) {
            assertTrue(runCatching { config.editPreset("one", 10, "user", bad) }.isFailure)
        }
        assertTrue(runCatching { config.editPreset("one", 9, "user", null) }.isFailure)
        assertTrue(runCatching { config.editPreset("one", 9, "user", "new") }.isFailure)
        assertTrue(runCatching { config.presetDocument("other", 10) }.isFailure)
        assertTrue(runCatching { config.presetDocument("one", 9) }.isFailure)
        assertEquals(config, config.editPreset("one", 10, "user", "晚间"))
        val exported = config.presetDocument("one", 10).markdown
        assertFalse(exported.contains("尚未保存插槽"))
        assertTrue(exported.contains("Adult Permission Core"))
    }

    @Test fun exportIncludesSelectedStaticPromptsInOrderButNeverChatBodies() {
        val second = ContextPreset("two", "晚间 / 阅读", listOf(
            ContextPresetSlotState("b", true, 42, maxTokens = 200),
            ContextPresetSlotState("a", false, 9, tokenBudget = 800, scopeOverride = ContextSlotScope(modeId = "read")),
            ContextPresetSlotState("old", true, 90),
        ))
        val config = ContextConfiguration(
            slots = listOf(
                ContextSlot("a", "角色|偏好\n新行", content = "selected-static-prompt"),
                ContextSlot("b", "<动态>", content = "secret-chat", sourceType = ContextSlotSourceType.RECENT_RAW),
            ),
            presets = listOf(ContextPreset("one", "另一个", emptyList()), second),
            activePresetId = "one",
        )
        val md = config.presetDocument("two", 1)
        assertEquals("晚间 _ 阅读.md", md.fileName)
        assertTrue(md.markdown.startsWith("# 晚间 / 阅读"))
        assertTrue(md.markdown.contains("角色\\|偏好 新行 | 关闭 | 800"))
        assertTrue(md.markdown.contains("模式 read"))
        assertTrue(md.markdown.contains("&lt;动态&gt;"))
        assertTrue(md.markdown.contains("已失效"))
        assertTrue(md.markdown.indexOf("| 9 |") < md.markdown.indexOf("| 42 |"))
        assertFalse(md.markdown.contains("另一个"))
        assertTrue(md.markdown.contains("selected-static-prompt"))
        assertFalse(md.markdown.contains("secret-chat"))
        assertEquals("one", config.activePresetId)
    }
}
