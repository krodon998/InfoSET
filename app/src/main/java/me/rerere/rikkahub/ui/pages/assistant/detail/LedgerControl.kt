package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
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
internal fun LedgerControl(library: String) = key(library) {
    val db = koinInject<AppDatabase>()
    val files = koinInject<MemoryRepository>()
    val service = koinInject<MemoryGalaxyService>()
    val github = koinInject<GitHubHomeGateway>()
    val nav = LocalNavController.current
    val scope = rememberCoroutineScope()
    val ledger = remember(db, files, service) { AireLedger(db, files, service) }
    val file by remember(files) { files.observeLedger(library) }.collectAsState(initial = null)
    val revision = file?.ledgerRevision()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val t = Infoset.type
    val p = Infoset.palette
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        IText("长期记忆账本", t.title)
        IText("Aire-memory  ·  main  ·  " + (revision?.take(8) ?: "未接入"), t.bodySmall, color = p.ink2)
        IText(AIRE_LEDGER_REMOTE, t.bodySmall, color = p.ink2)
        IText("按章节归入当前记忆库。整理窗口时优先复核账本差异，和其他待判断项共用 5% 的名额。只从 GitHub 读取。", t.bodySmall)
        if (library == MemoryRepository.GLOBAL_MEMORY_ID)
            IText("当前使用全局记忆，共用此库的助手都可召回。", t.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                modifier = Modifier.testTag("memory.ledger.pull"),
                enabled = !busy,
                onClick = {
                    busy = true
                    result = null
                    scope.launch {
                        try {
                            result = ledger.refresh(library, github, UniverseActor.User).summary()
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
                },
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (busy) "正在核对" else if (revision == null) "接入并归类" else "刷新账本")
            }
            if (revision != null) TextButton(
                onClick = { nav.navigate(Screen.MemoryFile(library, AIRE_LEDGER_LOCAL)) },
                enabled = !busy,
            ) { Text("查看原文") }
        }
        result?.let { IText(it, t.bodySmall, color = p.ink2) }
    }
}
