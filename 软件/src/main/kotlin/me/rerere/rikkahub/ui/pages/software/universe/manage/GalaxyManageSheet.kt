package me.rerere.rikkahub.ui.pages.software.universe.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.memory.universe.GalaxySplitGroup
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.StaleRevision
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.FolioAction
import me.rerere.rikkahub.ui.pages.software.universe.FolioDatum
import me.rerere.rikkahub.ui.pages.software.universe.FolioDialog
import me.rerere.rikkahub.ui.pages.software.universe.FolioField
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono

@Composable
internal fun GalaxyManageSheet(
    memoryId: String,
    galaxyId: String,
    snapshot: UniverseSnapshot,
    service: MemoryGalaxyService,
    onDismiss: () -> Unit,
    onOpenInspector: (String) -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val scope = rememberCoroutineScope()
    val galaxies = remember(snapshot.version) { allGalaxies(snapshot) }
    val galaxy = galaxies.firstOrNull { it.id == galaxyId }
    if (galaxy == null) {
        onDismiss()
        return
    }

    var editorOpen by remember(galaxy.id) { mutableStateOf(false) }
    var createOpen by remember(galaxy.id) { mutableStateOf(false) }
    var lockOpen by remember(galaxy.id) { mutableStateOf(false) }
    var mergeOpen by remember(galaxy.id) { mutableStateOf(false) }
    var splitOpen by remember(galaxy.id) { mutableStateOf(false) }
    var actionError by remember(galaxy.id) { mutableStateOf<String?>(null) }
    var busy by remember(galaxy.id) { mutableStateOf(false) }

    fun fail(error: Throwable) {
        actionError =
            if (error is StaleRevision) {
                "Galaxy 已更新，请按最新状态重新确认。"
            } else {
                error.message?.takeIf(String::isNotBlank) ?: "操作没有完成，请重试。"
            }
    }

    fun runAction(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        actionError = null
        scope.launch {
            runCatching { block() }
                .onFailure(::fail)
            busy = false
        }
    }

    FolioDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("memory.galaxy.manage"),
        title = { IText("管理 Galaxy", t.title, color = p.ink) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                IText(galaxy.name, t.title, color = p.ink)
                galaxy.description?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.ink2) }
                FolioDatum("${statusLabel(galaxy.status)} · ${lockLabel(galaxy.lockLevel)} · REV ${galaxy.revision}")
                if (galaxy.seedKey != null) {
                    IText("默认 Galaxy 改名后仍保留原来的角色，旧名可继续搜索", t.bodySmall, color = p.ink2)
                }
                actionError?.let { IText(it, t.bodySmall, color = p.signal) }
                FolioAction(
                    "编辑名称、说明与外观",
                    { editorOpen = true },
                    modifier = Modifier.testTag("memory.galaxy.manage.edit")
                )
                FolioAction("锁定方式", { lockOpen = true }, modifier = Modifier.testTag("memory.galaxy.manage.lock"))
                if (galaxy.status == "ACTIVE") {
                    FolioAction("合并到…", { mergeOpen = true }, modifier = Modifier.testTag("memory.galaxy.manage.merge"))
                    FolioAction(
                        "拆分 / 分出",
                        { splitOpen = true },
                        modifier = Modifier.testTag("memory.galaxy.manage.split")
                    )
                    FolioAction(
                        "归档",
                        {
                            runAction {
                                service.archive(
                                    library = memoryId,
                                    actor = UniverseActor.User,
                                    galaxyId = galaxy.id,
                                    expectedRevision = galaxy.revision,
                                    reason = "memory_universe_manage",
                                )
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.testTag("memory.galaxy.manage.archive"),
                    )
                }
                if (galaxy.status == "ARCHIVED") {
                    FolioAction(
                        "恢复",
                        {
                            runAction {
                                service.restore(
                                    library = memoryId,
                                    actor = UniverseActor.User,
                                    galaxyId = galaxy.id,
                                    expectedRevision = galaxy.revision,
                                    reason = "memory_universe_manage",
                                )
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.testTag("memory.galaxy.manage.restore"),
                    )
                }
                FolioAction(
                    "最近变化",
                    { onOpenInspector(galaxy.id) },
                    modifier = Modifier.testTag("memory.galaxy.manage.history")
                )
                FolioAction(
                    "新建 Galaxy",
                    { createOpen = true },
                    modifier = Modifier.testTag("memory.galaxy.manage.create")
                )
            }
        },
        confirmButton = { FolioAction("完成", onDismiss) },
    )

    if (editorOpen) {
        GalaxyEditorDialog(
            galaxy = galaxy,
            onDismiss = { editorOpen = false },
            onSave = { name, description, color, form ->
                runAction {
                    val first =
                        service.updateDetails(
                            library = memoryId,
                            actor = UniverseActor.User,
                            galaxyId = galaxy.id,
                            name = name,
                            description = description,
                            colorKey = color,
                            expectedRevision = galaxy.revision,
                            reason = "memory_universe_manage",
                        )
                    service.setVisual(
                        library = memoryId,
                        actor = UniverseActor.User,
                        galaxyId = galaxy.id,
                        colorKey = color,
                        formHint = form,
                        expectedRevision = first.revision,
                        reason = "memory_universe_manage",
                    )
                    editorOpen = false
                }
            },
        )
    }

    if (createOpen) {
        GalaxyCreateDialog(
            onDismiss = { createOpen = false },
            onCreate = { name, description, color, form ->
                runAction {
                    service.create(
                        library = memoryId,
                        actor = UniverseActor.User,
                        name = name,
                        description = description,
                        colorKey = color,
                        formHint = form,
                        reason = "memory_universe_manage_create",
                    )
                    createOpen = false
                }
            },
        )
    }

    if (lockOpen) {
        GalaxyLockDialog(
            currentLevel = galaxy.lockLevel,
            onDismiss = { lockOpen = false },
            onSelect = { level ->
                runAction {
                    if (level == "OPEN") {
                        service.unlock(
                            memoryId,
                            UniverseActor.User,
                            galaxy.id,
                            galaxy.revision,
                            "memory_universe_manage"
                        )
                    } else {
                        service.lock(
                            memoryId,
                            UniverseActor.User,
                            galaxy.id,
                            level,
                            galaxy.revision,
                            "memory_universe_manage"
                        )
                    }
                    lockOpen = false
                }
            },
        )
    }

    if (mergeOpen) {
        GalaxyMergeFlow(
            source = galaxy,
            snapshot = snapshot,
            onDismiss = { mergeOpen = false },
            onConfirm = { target ->
                runAction {
                    service.merge(
                        library = memoryId,
                        actor = UniverseActor.User,
                        sourceIds = listOf(galaxy.id),
                        targetId = target.id,
                        reason = "memory_universe_manage_merge",
                        expectedRevisions = mapOf(galaxy.id to galaxy.revision, target.id to target.revision),
                    )
                    mergeOpen = false
                }
            },
        )
    }

    if (splitOpen) {
        GalaxySplitFlow(
            source = galaxy,
            snapshot = snapshot,
            onDismiss = { splitOpen = false },
            onConfirm = { groups: List<GalaxySplitGroup>, retireSource: Boolean ->
                runAction {
                    service.split(
                        library = memoryId,
                        actor = UniverseActor.User,
                        galaxyId = galaxy.id,
                        groups = groups,
                        retireSource = retireSource,
                        reason = if (retireSource) "memory_universe_manage_split" else "memory_universe_manage_spin_off",
                        expectedRevision = galaxy.revision,
                    )
                    splitOpen = false
                }
            },
        )
    }
}

@Composable
private fun GalaxyEditorDialog(
    galaxy: UniverseGalaxy,
    onDismiss: () -> Unit,
    onSave: (String, String?, String?, String?) -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    var name by remember(galaxy.id, galaxy.revision) { mutableStateOf(galaxy.name) }
    var description by remember(galaxy.id, galaxy.revision) { mutableStateOf(galaxy.description.orEmpty()) }
    var color by remember(galaxy.id, galaxy.revision) { mutableStateOf(galaxy.colorKey.orEmpty()) }
    var form by remember(galaxy.id, galaxy.revision) { mutableStateOf(galaxy.formHint.orEmpty()) }
    FolioDialog(
        onDismissRequest = onDismiss,
        title = { IText("编辑 Galaxy", t.title, color = p.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                FolioField(
                    name,
                    { name = it },
                    label = "名称",
                    singleLine = true,
                    modifier = Modifier.testTag("memory.galaxy.manage.name")
                )
                FolioField(
                    description,
                    { description = it },
                    label = "说明",
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.testTag("memory.galaxy.manage.description")
                )
                FolioField(
                    color,
                    { color = it },
                    label = "颜色",
                    singleLine = true,
                    modifier = Modifier.testTag("memory.galaxy.manage.color")
                )
                FolioField(
                    form,
                    { form = it },
                    label = "形态 form",
                    singleLine = true,
                    modifier = Modifier.testTag("memory.galaxy.manage.form")
                )
            }
        },
        confirmButton = {
            FolioAction(
                "保存",
                {
                    onSave(
                        name.trim(),
                        description.trim().takeIf(String::isNotEmpty),
                        color.trim().takeIf(String::isNotEmpty),
                        form.trim().takeIf(String::isNotEmpty)
                    )
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("memory.galaxy.manage.save"),
            )
        },
        dismissButton = { FolioAction("取消", onDismiss) },
    )
}

@Composable
private fun GalaxyCreateDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String?, String?, String?) -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var color by remember { mutableStateOf("") }
    var form by remember { mutableStateOf("") }
    FolioDialog(
        onDismissRequest = onDismiss,
        title = { IText("新建 Galaxy", t.title, color = p.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                FolioField(
                    name,
                    { name = it },
                    label = "名称",
                    singleLine = true,
                    modifier = Modifier.testTag("memory.galaxy.create.name")
                )
                FolioField(description, { description = it }, label = "说明", minLines = 2, maxLines = 4)
                FolioField(color, { color = it }, label = "颜色", singleLine = true)
                FolioField(form, { form = it }, label = "形态 form", singleLine = true)
                IText("由隐新建的 Galaxy 默认采用「需要确认」。", t.bodySmall, color = p.ink2)
            }
        },
        confirmButton = {
            FolioAction(
                "建立",
                {
                    onCreate(
                        name.trim(),
                        description.trim().takeIf(String::isNotEmpty),
                        color.trim().takeIf(String::isNotEmpty),
                        form.trim().takeIf(String::isNotEmpty)
                    )
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("memory.galaxy.create.confirm"),
            )
        },
        dismissButton = { FolioAction("取消", onDismiss) },
    )
}

private fun allGalaxies(snapshot: UniverseSnapshot): List<UniverseGalaxy> =
    snapshot.activeGalaxies + snapshot.reviewGalaxies + snapshot.archivedGalaxies + snapshot.mergedGalaxies +
        snapshot.splitGalaxies

private fun statusLabel(value: String): String = when (value) {
    "ACTIVE" -> "使用中"
    "REVIEW" -> "待整理"
    "ARCHIVED" -> "已归档"
    "MERGED" -> "已并入"
    "SPLIT" -> "已拆分"
    else -> value
}

private fun lockLabel(value: String): String = when (value) {
    "FIXED" -> "固定结构"
    "CONFIRM" -> "需要确认"
    else -> "开放整理"
}
