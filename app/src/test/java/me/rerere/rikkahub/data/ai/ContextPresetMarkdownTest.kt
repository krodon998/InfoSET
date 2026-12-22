package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import java.io.StringWriter

class ContextPresetMarkdownTest {
    private val json = Json { encodeDefaults = true }

    private fun config(vararg slots: ContextSlot): ContextConfiguration {
        val states = slots.map { ContextPresetSlotState(it.id, it.enabled, it.order, it.tokenBudget, it.maxTokens) }
        return ContextConfiguration(
            slots = slots.toList(),
            presets = listOf(ContextPreset("selected", "审计", states)),
        )
    }

    private fun String.details() = substringAfter("\n## 插槽详情\n")
    private fun String.firstMetadata() = Json.parseToJsonElement(
        details().substringAfter("```json\n").substringBefore("\n```\n")
    ).jsonObject

    @Test fun adultFictionExportsEveryFieldOfThePressedPresetWithoutMutatingAnything() {
        val prompt = "  第一行，保持中文。\r\n\n# 标题\n| 甲 | 乙 |\n|---|---|\n| A | B |\n" +
            "```kotlin\nprintln(\"中文 | & < > 🌕\")\n```\n末尾保留空格  \n\n"
        val mode = ContextSlot(
            id = "prompt-injection:mode", name = "Adult Fiction Mode", enabled = true,
            content = prompt, sourceType = ContextSlotSourceType.MODE_INJECTION,
            role = ContextSlotRole.DEVELOPER, insertionPoint = ContextInsertionPoint.BEFORE_MESSAGE_DEPTH,
            depth = 8, order = 900, priority = 823, dropPriority = 456, tokenBudget = 120,
            maxTokens = 100, managedBy = ContextSlotManager.MIGRATION, editable = true, locked = false,
            version = 42, cachePolicy = ContextCachePolicy.NO_CACHE,
            activationCondition = ContextActivationCondition(ContextActivationKind.CURRENT_MODE, "fiction"),
        )
        val scope = ContextSlotScope(false, "a", "c", "p", "fiction", "provider", "model", true)
        val saved = ContextPresetSlotState(mode.id, false, -3, 2, 1, scope)
        val other = ContextSlot("other", "其他预设", content = "unselected-body")
        val active = ContextPreset("active", "使用中", listOf(ContextPresetSlotState(other.id, true, 1)))
        val pressed = ContextPreset("selected", "测试", listOf(saved))
        val original = ContextConfiguration(
            slots = listOf(other, mode), presets = listOf(active, pressed), activePresetId = active.id, version = 19
        )
        val before = json.encodeToJsonElement(original)
        val file = original.presetDocument(pressed.id, original.version)
        val md = file.markdown
        val expected = mode.copy(enabled = false, order = -3, scope = scope, tokenBudget = 2, maxTokens = 1)
        val fields = json.encodeToJsonElement(expected).jsonObject - setOf("createdAt", "updatedAt", "content")
        assertEquals(JsonObject(fields), md.firstMetadata())
        assertEquals(JsonPrimitive("DEVELOPER"), md.firstMetadata()["role"])
        assertEquals(JsonPrimitive("BEFORE_MESSAGE_DEPTH"), md.firstMetadata()["insertionPoint"])
        assertTrue(md.contains("| -3 | Adult Fiction Mode | 关闭 | 2 | 1 |"))
        assertTrue(md.indexOf("| 顺序 |") < md.indexOf("## 插槽详情"))
        assertTrue(md.contains("unselected-body"))
        assertEquals(prompt, md.substringAfter("````text\n").substringBefore("\n````\n"))
        assertEquals(md, StringWriter().also { file.writeTo(it) }.toString())
        assertEquals(before, json.encodeToJsonElement(original))
        assertSame(active, original.presets.first())
        assertEquals(md, original.presetDocument(pressed.id, 19).markdown)
    }

    @Test fun longStaticContentAndNestedFencesRoundTripWithoutBudgetOrLengthClipping() {
        val ticks = "`".repeat(19)
        val body = "  \n" + "中文👩‍💻\t".repeat(45_000) + "\n~~~\n```\n$ticks\n\n最后一段 \r"
        val md = config(ContextSlot("long", "长文", content = body, tokenBudget = 1, maxTokens = 1))
            .presetDocument("selected", 1).markdown
        val fence = ticks + "`"
        val actual = md.substringAfter(fence + "text\n").substringBefore("\n$fence\n")
        assertArrayEquals(body.toByteArray(), actual.toByteArray())
    }

    @Test fun stableOrderNullsInheritedScopeAndLockedControlsMatchTheOverview() {
        val first = ContextSlot("one", "一", order = 7, content = "静态一", role = ContextSlotRole.ASSISTANT,
            scope = ContextSlotScope(global = false, projectId = "project-1"), tokenBudget = 12)
        val second = ContextSlot("two", "二", order = 1, role = ContextSlotRole.USER, locked = true)
        val third = ContextSlot("three", "三", order = 12, role = ContextSlotRole.SYSTEM)
        val state = ContextPreset("selected", "一", listOf(
            ContextPresetSlotState(first.id, true, 8),
            ContextPresetSlotState(third.id, true, 8),
            ContextPresetSlotState(second.id, false, 900, 34, 23, ContextSlotScope(once = true)),
            ContextPresetSlotState("orphan", true, 10),
        ))
        val md = ContextConfiguration(listOf(first, second, third), listOf(state))
            .presetDocument("selected", 1).markdown
        assertTrue(md.contains("| 1 | 二 | 开启 | 跟随全局 | 未设 | 全局 |"))
        assertTrue(md.contains("继承 · 项目 project-1"))
        assertTrue(md.contains("| 8 | 一 | 开启 | 跟随全局 | 未设 |"))
        val sections = md.details().split("\n### ").drop(1)
        assertEquals(listOf("1. 二", "2. 一", "3. 三", "4. 已失效"), sections.map { it.substringBefore('\n') })
        assertEquals(JsonPrimitive("USER"), sections[0].firstMetadata()["role"])
        assertEquals(JsonPrimitive("ASSISTANT"), sections[1].firstMetadata()["role"])
        assertEquals(JsonPrimitive("SYSTEM"), sections[2].firstMetadata()["role"])
        assertEquals(JsonPrimitive("orphan"), sections[3].firstMetadata()["id"])
        assertEquals(JsonPrimitive("project-1"), sections[1].firstMetadata().getValue("scope").jsonObject["projectId"])
        assertEquals(JsonPrimitive(null), sections[1].firstMetadata()["tokenBudget"])
    }

    @Test fun dynamicSlotsNeverExportRuntimeTextAndEmptyBodiesAreExplicit() {
        val dynamic = ContextSlotSourceType.entries.filterNot { it in setOf(
            ContextSlotSourceType.CORE_IDENTITY, ContextSlotSourceType.CORE_BOND,
            ContextSlotSourceType.MODE_INJECTION, ContextSlotSourceType.WORLDBOOK,
            ContextSlotSourceType.CUSTOM_PROMPT, ContextSlotSourceType.ADULT_PERMISSION,
            ContextSlotSourceType.ADULT_PERMISSION_ANCHOR,
        ) }
        val slots = dynamic.map {
            ContextSlot(it.name, it.name, sourceType = it, content = "private-runtime-$it")
        } + ContextSlot("empty", "空白")
        val md = config(*slots.toTypedArray()).presetDocument("selected", 1).markdown
        assertFalse(md.contains("private-runtime-"))
        assertEquals(slots.size, md.lineSequence().count { it == "无静态正文 / 运行时动态生成" })
        assertFalse(md.contains("```text"))
    }

    @Test fun adultPermissionBuiltinsExportTheirAuditableStaticBodies() {
        val core = defaultContextSlots().single { it.id == PERMISSION_SLOT }
        val anchor = defaultContextSlots().single { it.id == PERMISSION_ANCHOR_SLOT }
        val md = config(core, anchor).presetDocument("selected", 1).markdown
        assertTrue(md.contains(PERMISSION_TEXT))
        assertTrue(md.contains(PERMISSION_ANCHOR_TEXT))
    }

    @Test fun staticSourcesPreserveSpecialCharactersAndWhitespace() {
        val types = listOf(ContextSlotSourceType.CORE_BOND, ContextSlotSourceType.CORE_IDENTITY,
            ContextSlotSourceType.CUSTOM_PROMPT, ContextSlotSourceType.WORLDBOOK)
        val inputs = types.map { ContextSlot(it.name, "a|\n<&>", sourceType = it, content = "  $it & | > 🪐\n\t") }
        val md = config(*inputs.toTypedArray()).presetDocument("selected", 1).markdown
        inputs.forEach { assertTrue(md.contains("```text\n" + it.content + "\n```")) }
        assertEquals(JsonPrimitive("a|\n<&>"), md.firstMetadata()["name"])
    }

    @Test fun pastedCredentialsAbortBeforeAFileIsIssuedWithoutEchoingTheSecret() {
        for (sensitive in listOf("Authorization: Bearer " + "z".repeat(20), "api_key=" + "x".repeat(22),
            "-----BEGIN PRIVATE KEY-----", "sk-" + "t".repeat(32))) {
            val failure = runCatching {
                config(ContextSlot(content = sensitive)).presetDocument("selected", 1)
            }.exceptionOrNull()
            assertEquals("CREDENTIAL_IN_PRESET", (failure as PresetProblem).code)
            assertFalse(failure.toString().contains(sensitive))
        }
    }
}
