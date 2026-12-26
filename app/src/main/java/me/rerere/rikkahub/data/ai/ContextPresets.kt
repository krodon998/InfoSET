package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

internal class PresetProblem(val code: String) : IllegalArgumentException(code)

internal fun ContextConfiguration.requirePreset(id: String, expectedVersion: Int): ContextPreset {
    if (expectedVersion != version) throw PresetProblem("STALE_VERSION")
    return presets.singleOrNull { it.id == id && id.isNotBlank() } ?: throw PresetProblem("PRESET_NOT_FOUND")
}

/** Named presets contain overrides only. Deleting an active preset restores the untouched base. */
internal fun ContextConfiguration.editPreset(
    id: String, expectedVersion: Int, actor: String, newName: String?, reason: String? = null,
): ContextConfiguration {
    val old = requirePreset(id, expectedVersion)
    val name = newName?.trim()
    if (name != null) {
        if (name.isBlank() || name.length > 80 || name.any(Char::isISOControl)) {
            throw PresetProblem("INVALID_NAME")
        }
        if (name == old.name) return this
    }
    return changed(
        actor = actor, preset = id,
        reason = reason ?: if (name == null) "删除上下文预设" else "重命名上下文预设",
        source = if (name == null) "context_preset_delete" else "context_preset_rename",
    ) { current ->
        if (name == null) {
            current.copy(
                presets = current.presets.filterNot { it.id == id },
                activePresetId = current.activePresetId?.takeUnless { it == id },
            )
        } else {
            current.copy(presets = current.presets.map {
                if (it.id == id) it.copy(name = name, updatedAt = System.currentTimeMillis()) else it
            })
        }
    }
}

/** Only apply the confirmed preset operation to an open workbench. Keep unsaved slot edits local. */
internal fun ContextConfiguration.afterPresetEdit(saved: ContextConfiguration): ContextConfiguration {
    val event = saved.history.lastOrNull() ?: return saved
    val id = event.preset ?: return saved
    if (presets.none { it.id == id }) return saved
    if (saved.version != version + 1 || event.before.version != version || event.version != saved.version) return saved
    val edited = when (event.source) {
        "context_preset_delete" -> copy(
            presets = presets.filterNot { it.id == id },
            activePresetId = activePresetId?.takeUnless { it == id },
        )
        "context_preset_rename" -> {
            val renamed = saved.presets.singleOrNull { it.id == id } ?: return saved
            copy(presets = presets.map {
                if (it.id == id) it.copy(name = renamed.name, updatedAt = maxOf(renamed.updatedAt, it.updatedAt)) else it
            })
        }
        else -> return saved
    }
    return edited.copy(history = saved.history, version = saved.version)
}

/** Save the visible controls as a new preset without mutating previously saved presets.
 * The underlying shared slot definitions keep their edits, but their base controls remain intact.
 */
internal fun ContextConfiguration.saveControlsAsPreset(
    saved: ContextConfiguration,
    name: String,
): ContextConfiguration {
    check(version == saved.version) { "Context configuration changed" }
    check(saved.presets.size < 100) { "Preset limit reached" }
    val savedSlots = saved.slots.associateBy(ContextSlot::id)
    val base = slots.map { slot ->
        val previous = savedSlots[slot.id] ?: return@map slot
        if (previous.locked) previous else slot.copy(
            enabled = previous.enabled,
            order = previous.order,
            tokenBudget = previous.tokenBudget,
            maxTokens = previous.maxTokens,
            scope = previous.scope,
            cachePolicy = previous.cachePolicy,
        )
    }
    val baseById = base.associateBy(ContextSlot::id)
    val next = ContextPreset(name = name, slots = previewSlots().map { slot ->
        ContextPresetSlotState(
            slot.id, slot.enabled, slot.order, slot.tokenBudget, slot.maxTokens,
            slot.scope.takeIf { it != baseById[slot.id]?.scope },
            slot.cachePolicy.takeIf { it != baseById[slot.id]?.cachePolicy },
        )
    })
    return copy(slots = base, presets = saved.presets + next, activePresetId = next.id)
}

/** The picker holds only immutable export entries. Stream long prompts on the IO dispatcher. */
internal class PresetDocument(val fileName: String, private val render: Appendable.() -> Unit) {
    fun writeTo(output: Appendable) = output.render()
    val markdown: String get() = buildString { writeTo(this) }
}

private fun String.cell(): String = buildString {
    for (c in this@cell) when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '\\', '|', '`', '*', '_', '[', ']', '~' -> append('\\').append(c)
        else -> append(if (c.isISOControl() || c == '\u2028' || c == '\u2029') ' ' else c)
    }
}

private fun ContextSlotScope.label(): String = buildList {
    assistantId?.let { add("助手 $it") }
    conversationId?.let { add("会话 $it") }
    projectId?.let { add("项目 $it") }
    modeId?.let { add("模式 $it") }
    providerId?.let { add("服务商 $it") }
    modelId?.let { add("模型 $it") }
    if (once) add("仅一次")
    if (isEmpty()) add(if (global) "全局" else "未指定")
}.joinToString(" · ")

private val presetJson = Json { prettyPrint = true; encodeDefaults = true }

private class ExportEntry(val state: ContextPresetSlotState, val slot: ContextSlot?) {
    // Dynamic slots can carry previews. Never use displayContent, live blocks or transport roles.
    val body = when (slot?.sourceType) {
        ContextSlotSourceType.CORE_IDENTITY, ContextSlotSourceType.CORE_BOND,
        ContextSlotSourceType.CUSTOM_PROMPT, ContextSlotSourceType.MODE_INJECTION,
        ContextSlotSourceType.WORLDBOOK -> slot.content
        ContextSlotSourceType.ADULT_PERMISSION -> PERMISSION_TEXT
        else -> ""
    }

    val enabled = slot?.enabled ?: state.enabled
    val order = slot?.order ?: state.order
    val budget = if (slot == null) state.tokenBudget else slot.tokenBudget
    val limit = if (slot == null) state.maxTokens else slot.maxTokens
    val metadata = presetJson.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("name", slot?.name)
        put("id", state.slotId)
        put("enabled", enabled)
        put("sourceType", slot?.sourceType?.name)
        put("role", slot?.role?.name)
        put("insertionPoint", slot?.insertionPoint?.name)
        put("depth", slot?.depth)
        put("order", order)
        put("priority", slot?.priority)
        put("dropPriority", slot?.dropPriority)
        put("tokenBudget", budget)
        put("maxTokens", limit)
        put("scope", presetJson.encodeToJsonElement(slot?.scope ?: state.scopeOverride))
        put("activationCondition", presetJson.encodeToJsonElement(slot?.activationCondition))
        put("cachePolicy", (slot?.cachePolicy ?: state.cachePolicyOverride)?.name)
        put("managedBy", slot?.managedBy?.name)
        put("editable", slot?.editable)
        put("locked", slot?.locked)
        put("version", slot?.version)
    })
}

// Refuse a pasted credential before opening the picker, rather than silently editing a prompt.
private val credential = Regex(
    """-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----|\b(?:sk-[\w-]{18,}|gh[pousr]_\w{20,}|github_pat_\w{20,})""" +
        """|\b(?:bearer|basic)\s+[a-z0-9_./+=-]{12,}""" +
        """|\b(?:api[_-]?key|(?:access[_-]?|refresh[_-]?|auth[_-]?)?token|(?:client[_-]?)?secret|password|密码|密钥)["']?\s*[:=]\s*["']?[^\s"'<>{}]{8,}""",
    RegexOption.IGNORE_CASE,
)

private fun Appendable.fenced(value: String, language: String) {
    var longest = 2
    var run = 0
    for (c in value) {
        run = if (c == '`') run + 1 else 0
        if (run > longest) longest = run
    }
    val fence = "`".repeat(longest + 1)
    append(fence).appendLine(language)
    // One separator newline on either side, even for bodies ending in CR, LF or blank lines.
    append(value).append('\n')
    appendLine(fence)
}

/** Export the complete effective preset plus orphaned overrides for audit. Never activate it. */
internal fun ContextConfiguration.presetDocument(id: String, expectedVersion: Int): PresetDocument {
    val preset = requirePreset(id, expectedVersion)
    val safeName = preset.name.map {
        if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it
    }.joinToString("").trim(' ', '.').take(72).trimEnd { it.isHighSurrogate() }.ifBlank { "上下文预设" }
    val effectiveSlots = copy(activePresetId = id).previewSlots()
    val states = preset.slots.associateBy { it.slotId }
    val effectiveIds = effectiveSlots.mapTo(hashSetOf()) { it.id }
    val entries = buildList {
        effectiveSlots.forEach { slot ->
            val state = states[slot.id] ?: ContextPresetSlotState(
                slotId = slot.id,
                enabled = slot.enabled,
                order = slot.order,
                tokenBudget = slot.tokenBudget,
                maxTokens = slot.maxTokens,
            )
            add(ExportEntry(state, slot))
        }
        preset.slots.filter { it.slotId !in effectiveIds }.forEach { add(ExportEntry(it, null)) }
    }.sortedBy { it.order }
    if (credential.containsMatchIn(preset.name) || credential.containsMatchIn(id) ||
        entries.any { credential.containsMatchIn(it.body) || credential.containsMatchIn(it.metadata) }) {
        throw PresetProblem("CREDENTIAL_IN_PRESET")
    }
    val title = preset.name.cell()
    val configVersion = version
    return PresetDocument("$safeName.md") {
        appendLine("# $title")
        appendLine()
        appendLine("InfoSET 上下文预设 · ${entries.size} 个插槽 · 配置版本 $configVersion")
        appendLine()
        appendLine("预设编号  ${id.cell()}")
        appendLine()
        appendLine("预算单位为 token。作用范围标注「继承」时，使用对应插槽的基础设置。")
        appendLine()
        if (entries.isEmpty()) {
            appendLine("这份预设尚未保存插槽。")
        } else {
            appendLine("| 顺序 | 插槽 | 开关 | 分层预算 | 单项上限 | 作用范围 | 插槽编号 |")
            appendLine("| ---: | --- | --- | ---: | ---: | --- | --- |")
            for (entry in entries) {
                val slot = entry.slot
                val label = slot?.name?.cell() ?: "已失效"
                val enabled = if (entry.enabled) "开启" else "关闭"
                val scope = when {
                    slot?.locked == true -> slot.scope.label()
                    entry.state.scopeOverride != null -> entry.state.scopeOverride.label()
                    slot != null -> "继承 · ${slot.scope.label()}"
                    else -> "继承"
                }
                append("| ${entry.order} | $label | $enabled | ${entry.budget ?: "跟随全局"} | ")
                appendLine("${entry.limit ?: "未设"} | ${scope.cell()} | ${entry.state.slotId.cell()} |")
            }
            appendLine()
            appendLine("## 插槽详情")
            entries.forEachIndexed { i, entry ->
                appendLine()
                appendLine("### ${i + 1}. ${entry.slot?.name?.cell() ?: "已失效"}")
                appendLine()
                fenced(entry.metadata, "json")
                appendLine()
                appendLine("#### content")
                appendLine()
                if (entry.body.isEmpty()) appendLine("无静态正文 / 运行时动态生成")
                else fenced(entry.body, "text")
            }
        }
    }
}
