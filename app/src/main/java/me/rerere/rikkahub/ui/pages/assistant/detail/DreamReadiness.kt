package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.enabledModelCandidates
import me.rerere.rikkahub.data.datastore.routingForTaskProfile
import me.rerere.rikkahub.data.model.Assistant

/** The night job's actual stages, not just a legacy fallback model dropdown.
 * Static routing readiness cannot promise credentials/provider health; Runtime
 * still checks those and the spending gate before an actual request. */
internal fun dreamMissingRequirements(settings: Settings, actor: Assistant): List<String> = buildList {
    if (actor.isSecretary) add("秘书不使用主时间线做梦")
    if (!actor.enableMemory) add("基础设置：开启记忆")
    if (!actor.atomizationEnabled || !actor.atomizationModelEnabled) add("原子提取的窗口列表：开启模型处理")
    val stages = listOf(TaskModelKey.ATOM_EXTRACT to "原子提取", TaskModelKey.DREAM to "做梦整理",
        TaskModelKey.GALAXY_LEDGER to "星系账本", TaskModelKey.MEMORY_DECISION to "记忆决策")
    val unavailable = stages.filter { (key, _) ->
        settings.routingForTaskProfile(actor.id, key.operation, key.name, "")
            .enabledModelCandidates(key.operation).isEmpty()
    }.map { it.second }
    if (unavailable.isNotEmpty()) add("记忆模型与提示词：配置可用的" + unavailable.joinToString("、") + "模型")
}

internal fun dreamLinked(actor: Assistant, window: String): Boolean =
    actor.autoConsolidateMemory && actor.atomizationTrigger == "idle_main" && actor.atomizationWindow == window

internal fun Assistant.withDreamWindow(id: String, on: Boolean): Assistant =
    copy(atomizationTrigger = if (on) "idle_main" else "manual",
        atomizationWindow = if (on) id else null, autoConsolidateMemory = on)
