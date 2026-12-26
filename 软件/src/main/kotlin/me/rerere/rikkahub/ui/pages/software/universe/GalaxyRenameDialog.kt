package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.StaleRevision
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

/** Title edits use the very same service, actor, revision checks and history as the manage screen. */
@Composable
internal fun GalaxyRenameDialog(
    galaxy: UniverseGalaxy,
    snapshot: UniverseSnapshot,
    service: MemoryGalaxyService,
    onDismiss: () -> Unit,
) {
    val p = Infoset.palette
    val scope = rememberCoroutineScope()
    var name by remember(galaxy.id) { mutableStateOf(galaxy.name) }
    val expectedRevision = remember(galaxy.id) { galaxy.revision }
    var busy by remember(galaxy.id) { mutableStateOf(false) }
    var error by remember(galaxy.id) { mutableStateOf<String?>(null) }
    val duplicate = (snapshot.activeGalaxies + snapshot.reviewGalaxies).any {
        it.id != galaxy.id && MemoryGalaxyService.aliasKey(it.name) == MemoryGalaxyService.aliasKey(name)
    }
    FolioDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        modifier = Modifier.testTag("memory.galaxy.rename"),
        title = { IText("星系名称", Infoset.type.title) },
        text = {
            Column {
                FolioField(
                    name, { if (!busy) { name = it; error = null } }, "名称",
                    Modifier.testTag("memory.galaxy.rename.input")
                        .then(if (duplicate || error != null) Modifier.border(1.dp, p.signal, RoundedCornerShape(4.dp)) else Modifier),
                    singleLine = true,
                )
                (if (duplicate) "这个名字已有星系" else error)?.let {
                    IText(it, Infoset.type.bodySmall, color = p.signal)
                }
            }
        },
        dismissButton = { FolioAction("取消", onDismiss, enabled = !busy) },
        confirmButton = {
            FolioAction("保存", {
                if (name.trim() == galaxy.name) {
                    onDismiss()
                } else if (!busy && name.isNotBlank() && !duplicate) {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            service.rename(galaxy.memoryId, UniverseActor.User, galaxy.id, name.trim(),
                                expectedRevision, "memory_record_rename")
                            onDismiss()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = if (failure is StaleRevision) "星系已有更新，请关闭后重试" else "名称未保存，请重试"
                        } finally {
                            busy = false
                        }
                    }
                }
            }, Modifier.testTag("memory.galaxy.rename.save"), enabled = !busy && name.isNotBlank() && !duplicate)
        },
    )
}
