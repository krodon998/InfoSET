package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Link01
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import kotlin.uuid.Uuid
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.updateMemorySync
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import org.koin.compose.koinInject

@Composable
internal fun LedgerControl(library: String, owner: Uuid? = null) = key(library, owner) {
    val db = koinInject<AppDatabase>()
    val context = LocalContext.current
    val files = koinInject<MemoryRepository>()
    val service = koinInject<MemoryGalaxyService>()
    val github = koinInject<GitHubHomeGateway>()
    val store = koinInject<SettingsStore>()
    val canonical = koinInject<CanonicalLedgerSync>()
    val settings by store.settingsFlow.collectAsState()
    val syncEnabled = settings.memorySync[library]?.canonicalWriteEnabled == true
    var confirmSync by remember { mutableStateOf(false) }
    val nav = LocalNavController.current
    val scope = rememberCoroutineScope()
    val ledger = remember(db, files, service) { AireLedger(db, files, service) }
    val file by remember(files) { files.observeLedger(library) }.collectAsState(initial = null)
    val revision = file?.ledgerRevision()
    val daydream = if (owner == null) null else {
        val work by remember(db, library, owner) { db.daddyHomeDao().observeDaydreamReceipt(library, owner.toString()) }
            .collectAsState(initial = null)
        work
    }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var confirmPull by remember(library, owner) { mutableStateOf(false) }
    if (confirmPull) SoftwareAlertDialog(
        onDismissRequest = { confirmPull = false },
        title = { Text(if (revision == null) "接入并归类？" else "刷新账本？") },
        text = { Text("从 Aire-memory 读取总账本，并在当前记忆库归类。此次操作不会向 GitHub 写入内容。") },
        dismissButton = { TextButton(onClick = { confirmPull = false }) { Text("取消") } },
        confirmButton = { TextButton(enabled = !busy, onClick = {
                    confirmPull = false
                    busy = true
                    result = null
                    scope.launch {
                        try {
                            val receipt = ledger.refresh(library, github, UniverseActor.User, owner)
                            result = receipt.summary()
                            owner?.let { enqueueLedgerDaydream(context, library, it) }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (e: Exception) {
                            result = when (e) {
                                is GitHubHttpFailure -> "GitHub 读取失败（" + e.status + "），请检查仓库绑定和读取权限"
                                is GitHubTextUnavailable -> "请检查账本是否为 UTF-8 文本"
                                else -> e.message?.takeIf {
                                    it.startsWith("账本") || it.startsWith("请在星核") ||
                                        it.startsWith("本机") || it.startsWith("没有找到完整") || it.startsWith("仓库绑定")
                                } ?: "接入未完成，原记忆保留。请检查星核中的 GitHub 账号、仓库绑定和读取权限。"
                            }
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("确认读取") } }
    )
    val t = Infoset.type
    val p = Infoset.palette
    me.rerere.rikkahub.ui.components.ui.CardGroup {
        formItem {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            IText("GitHub · 长期记忆账本", t.title)
        IText("Aire-memory  ·  main  ·  " + (revision?.take(8) ?: "未接入"), t.bodySmall, color = p.ink2)
        IText(AIRE_LEDGER_REMOTE, t.bodySmall, color = p.ink2)
        if (library == MemoryRepository.GLOBAL_MEMORY_ID)
            IText("当前使用全局记忆，共用此库的助手都可召回。", t.bodySmall)
          }
            androidx.compose.material3.IconButton(
                modifier = Modifier.testTag("memory.ledger.pull"),
                enabled = !busy,
                onClick = { confirmPull = true },
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else androidx.compose.material3.Icon(HugeIcons.Link01,
                    if (revision == null) "接入并归类" else "刷新账本")
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (revision != null) TextButton(
                onClick = { nav.navigate(Screen.MemoryFile(library, AIRE_LEDGER_LOCAL)) },
                enabled = !busy,
            ) { Text("查看原文") }
        }
        }
        formItem {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                IText("整理完成后同步总账本", t.title)
                IText("仅同步长期记忆账本，保留原文和冲突版本；需要已有 GitHub 写入授权。", t.bodySmall, color = p.ink2)
            }
            SetGlassSwitch(syncEnabled, { enabled ->
                if (enabled) confirmSync = true
                else scope.launch { store.update { it.updateMemorySync(library) { policy -> policy.copy(canonicalWriteEnabled = false) } } }
            }, enabled = !busy)
        }
        if (syncEnabled && revision != null) TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try { result = canonical.synchronize(library) }
                catch (cancel: CancellationException) { throw cancel }
                catch (e: Exception) {
                    result = e.message?.takeIf { it.startsWith("账本") || it.startsWith("总账本") ||
                        it.startsWith("星系") || it.startsWith("决策") || it.startsWith("请先") }
                        ?: "同步未完成，原有账本保留，请核对权限与连接。"
                } finally { busy = false }
            }
        }) { Text("同步已整理账本") }
        }
        if (daydream != null) formItem {
            val work = daydream
            val status = when (work.result) {
                "PENDING" -> "白日梦 · 待处理变更"
                "RUNNING" -> "白日梦 · 整理变更中（中断后须核对）"
                "WAITING" -> "白日梦 · 等待重试"
                "SUCCEEDED" -> "白日梦 · 变更已整理"
                else -> null
            }
            if (status != null) IText(status, t.bodySmall, color = p.ink2)
            if (work.result in setOf("WAITING", "RUNNING", "PENDING") && owner != null) TextButton(
                enabled = !busy, onClick = { enqueueLedgerDaydream(context, library, owner, retry = true) }) {
                Text("继续白日梦")
            }
        }
    }
        MemoryNotice(result.orEmpty()) { result = null }
        if (confirmSync) SoftwareAlertDialog(onDismissRequest = { confirmSync = false },
            title = { Text("启用总账本写回？") },
            text = { Text("允许记忆整理完成后，将符合权限的长期记忆同步到绑定仓库的唯一账本。不上传聊天原文、原子文件、星系归属或私密数据。") },
            confirmButton = { TextButton(onClick = {
                confirmSync = false
                scope.launch { store.update { it.updateMemorySync(library) { policy -> policy.copy(canonicalWriteEnabled = true) } } }
            }) { Text("启用") } },
            dismissButton = { TextButton(onClick = { confirmSync = false }) { Text("取消") } },
        )
}
