package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.primaryMemoryGalaxies
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import org.koin.compose.koinInject

@Composable
internal fun MemoryGalaxyHeader(
    memoryId: String,
    atoms: List<MemoryAtom>,
    repository: MemoryGalaxyRepository = koinInject(),
    service: MemoryGalaxyService = koinInject(),
) {
    val galaxies by remember(repository, memoryId) { repository.observe(memoryId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    LaunchedEffect(service, memoryId) {
        service.ensureUniverseBootstrap(memoryId)
    }
    val primaryGalaxies = remember(galaxies) { primaryMemoryGalaxies(galaxies) }
    val assigned = remember(primaryGalaxies) {
        primaryGalaxies.flatMapTo(linkedSetOf()) { it.atomIds }
    }
    val unassigned = atoms.count { it.id !in assigned }
    var managerOpen by remember { mutableStateOf(false) }
    var editorOpen by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var colorKey by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Mono("主题星系 · ${primaryGalaxies.size}/6 · 游离星 $unassigned", micro = true)
        QuietAction("管理星系", { managerOpen = true })
    }

    fun openEditor(galaxy: MemoryGalaxy?) {
        editingId = galaxy?.id
        name = galaxy?.name.orEmpty()
        description = galaxy?.description.orEmpty()
        colorKey = galaxy?.colorKey.orEmpty()
        failed = false
        managerOpen = false
        editorOpen = true
    }

    if (managerOpen) {
        SoftwareAlertDialog(
            onDismissRequest = { managerOpen = false },
            containerColor = Infoset.palette.paper,
            title = { IText("记忆星系", Infoset.type.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (primaryGalaxies.isEmpty()) {
                        IText("六个主题星系正在建立。", Infoset.type.bodySmall)
                    } else {
                        primaryGalaxies.forEach { galaxy ->
                            QuietAction(
                                "${galaxy.name} · ${galaxy.atomIds.size} 星",
                                { openEditor(galaxy) },
                            )
                        }
                    }
                }
            },
            confirmButton = { QuietAction("关闭", { managerOpen = false }) },
        )
    }

    if (editorOpen) {
        SoftwareAlertDialog(
            onDismissRequest = { editorOpen = false },
            containerColor = Infoset.palette.paper,
            title = { IText("编辑星系", Infoset.type.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    IText(name, Infoset.type.title)
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { IText("说明", Infoset.type.bodySmall) },
                        minLines = 2,
                        maxLines = 4,
                    )
                    OutlinedTextField(
                        value = colorKey,
                        onValueChange = { colorKey = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { IText("颜色标记（可空）", Infoset.type.bodySmall) },
                        singleLine = true,
                    )
                    if (failed) IText("没有保存，请重试。", Infoset.type.bodySmall)
                }
            },
            confirmButton = {
                QuietAction(
                    "保存",
                    {
                        editingId?.let { currentId ->
                            scope.launch {
                                runCatching {
                                    val current = galaxies.first { it.id == currentId }
                                    service.updateDetails(
                                        library = memoryId,
                                        actor = UniverseActor.User,
                                        galaxyId = currentId,
                                        name = name,
                                        description = description,
                                        colorKey = colorKey,
                                        expectedRevision = current.revision,
                                    )
                                }.onSuccess {
                                    editorOpen = false
                                }.onFailure {
                                    failed = true
                                }
                            }
                        }
                    },
                    enabled = editingId != null,
                )
            },
            dismissButton = { QuietAction("取消", { editorOpen = false }) },
        )
    }
}

@Composable
internal fun MemoryGalaxyMembershipEditor(
    memoryId: String,
    atom: MemoryAtom,
    modifier: Modifier = Modifier,
    primaryOnly: Boolean = false,
    repository: MemoryGalaxyRepository = koinInject(),
    service: MemoryGalaxyService = koinInject(),
) {
    val galaxies by remember(repository, memoryId) { repository.observe(memoryId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    LaunchedEffect(service, memoryId) {
        service.ensureUniverseBootstrap(memoryId)
    }
    val selectableGalaxies = remember(galaxies, primaryOnly) {
        if (primaryOnly) primaryMemoryGalaxies(galaxies) else galaxies
    }
    val selectableIds = remember(selectableGalaxies) { selectableGalaxies.mapTo(linkedSetOf()) { it.id } }
    val currentIds = remember(selectableGalaxies, atom.id) {
        selectableGalaxies.filter { atom.id in it.atomIds }.mapTo(linkedSetOf()) { it.id }
    }
    val preservedIds = remember(galaxies, selectableIds, atom.id, primaryOnly) {
        if (!primaryOnly) {
            emptySet()
        } else {
            galaxies
                .filter { it.id !in selectableIds && atom.id in it.atomIds }
                .mapTo(linkedSetOf()) { it.id }
        }
    }
    val currentNames = remember(selectableGalaxies, currentIds) {
        selectableGalaxies.filter { it.id in currentIds }.map { it.name }
    }
    var open by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<Set<String>>(emptySet()) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    QuietAction(
        if (currentNames.isEmpty()) "游离星 · 选择星系" else currentNames.joinToString(" · "),
        {
            draft = currentIds
            failed = false
            open = true
        },
        modifier = modifier,
    )

    if (open) {
        SoftwareAlertDialog(
            onDismissRequest = { open = false },
            containerColor = Infoset.palette.paper,
            title = { IText("星系归属", Infoset.type.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (selectableGalaxies.isEmpty()) {
                        IText("六个主题星系正在建立。", Infoset.type.bodySmall)
                    } else {
                        selectableGalaxies.forEach { galaxy ->
                            val selected = galaxy.id in draft
                            QuietAction(
                                (if (selected) "✓ " else "○ ") + galaxy.name,
                                {
                                    draft = if (selected) {
                                        draft - galaxy.id
                                    } else {
                                        draft + galaxy.id
                                    }
                                },
                            )
                        }
                    }
                    if (failed) IText("星系归属没有保存，请重试。", Infoset.type.bodySmall)
                }
            },
            confirmButton = {
                QuietAction(
                    "保存",
                    {
                        scope.launch {
                            runCatching {
                                service.setMemberships(
                                    library = memoryId,
                                    actor = UniverseActor.User,
                                    atomId = atom.id,
                                    galaxyIds = preservedIds + draft,
                                    expectedRevisions = galaxies.associate { it.id to it.revision },
                                )
                            }.onSuccess {
                                open = false
                            }.onFailure {
                                failed = true
                            }
                        }
                    },
                )
            },
            dismissButton = { QuietAction("取消", { open = false }) },
        )
    }
}
