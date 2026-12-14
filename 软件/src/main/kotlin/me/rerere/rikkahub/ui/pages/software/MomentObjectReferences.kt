package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.InfoSetObjectTypes
import me.rerere.rikkahub.data.repository.ObjectAvailability
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.data.repository.ObjectResolution
import me.rerere.rikkahub.data.repository.sourceRef
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import org.koin.compose.koinInject

internal const val MOMENT_OBJECT_REF_KIND = "OBJECT_REF"

internal fun parseMomentObjectRef(key: String): ObjectRef? {
    val parts = key.split("/", limit = 3)
    if (parts.size != 3 || parts.any { it.isBlank() }) return null
    return runCatching { ObjectRef(parts[0], parts[1], parts[2]) }.getOrNull()
}

@Composable
internal fun MomentObjectReferencePicker(
    selected: List<String>,
    enabled: Boolean,
    toggle: (String) -> Unit,
) {
    val repo = koinInject<ObjectReferenceRepository>()
    val database = koinInject<AppDatabase>()
    val edges by remember(repo) { repo.observeAllEdges() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val openedLetters by remember(database) {
        database.mailboxLetterDao().observeArchived()
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val refs = remember(edges, openedLetters) {
        (
            edges.map { it.sourceRef() } +
                openedLetters.map {
                    ObjectRef(
                        sourceAppId = InfoSetObjectTypes.MAILBOX_APP,
                        objectType = InfoSetObjectTypes.MAILBOX_LETTER,
                        objectId = it.id,
                    )
                }
            ).distinctBy { it.stableKey }
    }
    var open by rememberSaveable { mutableStateOf(false) }

    QuietAction(
        if (selected.isEmpty()) "添加其他附件" else "其他附件 · ${selected.size}",
        { open = true },
        enabled = enabled,
    )
    if (!open) return

    AlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = { open = false },
        title = { IText("选择跨 App 附件", Infoset.type.title) },
        text = {
            if (refs.isEmpty()) {
                IText("还没有可选择的跨 App 对象。", Infoset.type.bodySmall)
            } else {
                FadingColumn(Modifier.heightIn(max = 420.dp)) {
                    items(refs, key = { it.stableKey }) { ref ->
                        MomentReferenceChoice(
                            repo = repo,
                            ref = ref,
                            selected = ref.stableKey in selected,
                            toggle = { toggle(ref.stableKey) },
                        )
                    }
                }
            }
        },
        confirmButton = { QuietAction("完成", { open = false }) },
    )
}

@Composable
private fun MomentReferenceChoice(
    repo: ObjectReferenceRepository,
    ref: ObjectRef,
    selected: Boolean,
    toggle: () -> Unit,
) {
    val resolution by produceState<ObjectResolution?>(initialValue = null, repo, ref.stableKey) {
        value = runCatching { repo.resolve(ref, INFOSET_USER_ACTOR_ID) }.getOrNull()
    }
    val current = resolution
    Column {
        when {
            current == null -> IText("正在读取附件…", Infoset.type.bodySmall)
            current.availability == ObjectAvailability.AVAILABLE -> {
                QuietAction((if (selected) "✓ " else "") + current.title, toggle)
                current.summary?.takeIf(String::isNotBlank)?.let {
                    IText(it, Infoset.type.bodySmall, maxLines = 2)
                }
                Mono(ref.stableKey, micro = true)
            }
            else -> {
                IText("附件暂不可用", Infoset.type.bodySmall)
                Mono(ref.stableKey, micro = true)
            }
        }
    }
}

@Composable
internal fun MomentObjectReferenceMembers(objects: List<DynamicPostObjectEntity>) {
    val repo = koinInject<ObjectReferenceRepository>()
    objects.filter { it.kind == MOMENT_OBJECT_REF_KIND }.forEach { member ->
        androidx.compose.runtime.key(member.id) {
            val ref = remember(member.ref) { parseMomentObjectRef(member.ref) }
            val resolution by produceState<ObjectResolution?>(initialValue = null, repo, member.ref) {
                value = ref?.let { runCatching { repo.resolve(it, INFOSET_USER_ACTOR_ID) }.getOrNull() }
            }
            val current = resolution
            when {
                ref == null -> IText("附件暂不可用", Infoset.type.bodySmall)
                current == null -> IText("正在读取附件…", Infoset.type.bodySmall)
                current.availability == ObjectAvailability.AVAILABLE -> {
                    Column {
                        Mono("ATTACHMENT", micro = true)
                        IText(current.title, Infoset.type.body)
                        current.summary?.takeIf(String::isNotBlank)?.let {
                            IText(it, Infoset.type.bodySmall, maxLines = 3)
                        }
                    }
                }
                else -> IText("附件暂不可用", Infoset.type.bodySmall)
            }
        }
    }
}
