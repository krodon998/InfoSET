package me.rerere.rikkahub.data.ai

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

internal data class PresetDocument(val fileName: String, val markdown: String)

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

/** Export just the requested preset. Never render a live prompt, memory, chat or history into the file. */
internal fun ContextConfiguration.presetDocument(id: String, expectedVersion: Int): PresetDocument {
    val preset = requirePreset(id, expectedVersion)
    val safeName = preset.name.map {
        if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it
    }.joinToString("").trim(' ', '.').take(72).trimEnd { it.isHighSurrogate() }.ifBlank { "上下文预设" }
    val index = slots.associateBy { it.id }
    val entries = preset.slots.sortedBy { it.order }
    val text = buildString {
        appendLine("# ${preset.name.cell()}")
        appendLine()
        appendLine("InfoSET 上下文预设 · ${entries.size} 个插槽 · 配置版本 $version")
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
            for (state in entries) {
                val slot = index[state.slotId]
                val label = slot?.name?.cell() ?: "已失效"
                val enabled = if (state.enabled) "开启" else "关闭"
                val scope = state.scopeOverride?.label() ?: slot?.let { "继承 · ${it.scope.label()}" } ?: "继承"
                append("| ${state.order} | $label | $enabled | ${state.tokenBudget ?: "跟随全局"} | ")
                appendLine("${state.maxTokens ?: "未设"} | ${scope.cell()} | ${state.slotId.cell()} |")
            }
        }
    }
    return PresetDocument("$safeName.md", text)
}
