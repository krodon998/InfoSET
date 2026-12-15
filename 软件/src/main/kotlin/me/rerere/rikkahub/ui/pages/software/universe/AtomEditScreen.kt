package me.rerere.rikkahub.ui.pages.software.universe

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.memory.MemoryAtomEditDraft
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.PrimaryCapsule
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll
import org.koin.compose.koinInject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun AtomEditScreen(
    atom: MemoryAtom,
    onBack: () -> Unit,
    onSaved: (MemoryAtom) -> Unit,
    modifier: Modifier = Modifier,
    service: MemoryAtomEditService = koinInject(),
) {
    val p = Infoset.palette
    val t = Infoset.type
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    var expectedUpdatedAt by remember(atom.id) { mutableLongStateOf(atom.updatedAt) }
    var topic by remember(atom.id) { mutableStateOf(atom.topic.orEmpty()) }
    var statement by remember(atom.id) { mutableStateOf(atom.statement) }
    var occurredAt by remember(atom.id) { mutableStateOf(atom.occurredAt) }
    var pinned by remember(atom.id) { mutableStateOf(atom.pinned) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var conflict by remember { mutableStateOf<MemoryAtomEditResult.Conflict?>(null) }
    val scope = rememberCoroutineScope()

    fun draft() =
        MemoryAtomEditDraft.from(atom).copy(
            statement = statement,
            topic = topic.trim().takeIf(String::isNotEmpty),
            occurredAt = occurredAt,
            pinned = pinned,
        )

    Column(
        modifier
            .fillMaxSize()
            .cataloguePaper(p)
            .imePadding()
            .testTag("memory.atom.edit/${atom.id}"),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("memory.atom.edit.topbar"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundBack(onBack = onBack, label = "返回记忆详情")
            Spacer(Modifier.weight(1f))
            SpecimenMark(null, pinned)
            IText("编辑记忆", t.title, Modifier.padding(start = 8.dp), color = p.ink)
        }
        HorizontalDivider(color = p.lineFaint)

        if (conflict != null) {
            AtomEditConflict(
                conflict = checkNotNull(conflict),
                onUseCurrent = { current ->
                    expectedUpdatedAt = current.updatedAt
                    topic = current.topic.orEmpty()
                    statement = current.statement
                    occurredAt = current.occurredAt
                    pinned = current.pinned
                    conflict = null
                    failure = null
                },
                onKeepMine = { current ->
                    expectedUpdatedAt = current.updatedAt
                    conflict = null
                    failure = null
                },
                modifier =
                Modifier
                    .weight(1f)
                    .testTag("memory.atom.edit.conflict"),
            )
        } else {
            Column(
                Modifier
                    .weight(1f)
                    .fadingScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FolioField(
                    value = topic,
                    onValueChange = { topic = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = "标题 / 主题",
                    singleLine = true,
                )
                FolioField(
                    value = statement,
                    onValueChange = { statement = it },
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 350.dp)
                        .testTag("memory.atom.edit.statement"),
                    label = "正文",
                    minLines = 6,
                    maxLines = 12,
                )
                FolioAction(
                    occurredAt?.let {
                        "发生日期 · " +
                            Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString()
                    } ?: "发生日期 · 未知",
                    {
                        val seed =
                            occurredAt
                                ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                                ?: LocalDate.now(zone)
                        DatePickerDialog(
                            context,
                            { _, year, month, day ->
                                occurredAt =
                                    LocalDate.of(year, month + 1, day)
                                        .atStartOfDay(zone)
                                        .toInstant()
                                        .toEpochMilli()
                            },
                            seed.year,
                            seed.monthValue - 1,
                            seed.dayOfMonth,
                        ).show()
                    },
                )
                if (occurredAt != null) {
                    FolioAction("清除发生日期", { occurredAt = null })
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Checkbox(checked = pinned, onCheckedChange = { pinned = it })
                    IText("置顶", t.bodySmall, color = p.ink)
                }
                failure?.let {
                    IText(it, t.bodySmall, color = p.signal)
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        HorizontalDivider(color = p.lineFaint)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("memory.atom.edit.actions"),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FolioAction("取消", onBack)
            PrimaryCapsule(
                label = if (saving) "保存中" else "保存",
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("memory.atom.edit.save"),
                enabled = !saving && statement.isNotBlank() && conflict == null,
                onClick = {
                    if (saving || statement.isBlank()) return@PrimaryCapsule
                    saving = true
                    failure = null
                    val attempted = draft()
                    scope.launch {
                        runCatching {
                            service.update(
                                memoryId = atom.memoryId,
                                atomId = atom.id,
                                expectedUpdatedAt = expectedUpdatedAt,
                                draft = attempted,
                            )
                        }.onSuccess { result ->
                            when (result) {
                                is MemoryAtomEditResult.Success -> onSaved(result.atom)
                                is MemoryAtomEditResult.Conflict -> conflict = result
                            }
                        }.onFailure {
                            failure = it.message ?: "保存失败"
                        }
                        saving = false
                    }
                },
            )
        }
    }
}

@Composable
private fun AtomEditConflict(
    conflict: MemoryAtomEditResult.Conflict,
    onUseCurrent: (MemoryAtom) -> Unit,
    onKeepMine: (MemoryAtom) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        modifier
            .fadingScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IText("这条记忆刚刚在其它位置改过", t.title, color = p.signal)
        PlatePair(
            first = {
                IText("数据库当前内容", t.label, color = p.accent)
                IText(conflict.current.statement, t.body, color = p.ink)
            },
            second = {
                IText("你正在编辑的内容", t.label, color = p.accent)
                IText(conflict.attempted.statement, t.body, color = p.ink)
            },
        )
        FolioAction(
            "使用数据库当前内容",
            { onUseCurrent(conflict.current) },
            modifier = Modifier.testTag("memory.atom.edit.conflict.current"),
        )
        FolioAction(
            "保留我的内容继续编辑",
            { onKeepMine(conflict.current) },
            modifier = Modifier.testTag("memory.atom.edit.conflict.mine"),
        )
    }
}
