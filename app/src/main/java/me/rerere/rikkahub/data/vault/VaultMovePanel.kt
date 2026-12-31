package me.rerere.rikkahub.data.vault

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlin.uuid.Uuid
import kotlinx.coroutines.*
import me.rerere.rikkahub.ui.context.LocalSettings
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.datastore.getCurrentChatModel
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.narrationMain
import me.rerere.rikkahub.ui.hooks.readStringPreference

private class Transfer(val secret: String, val receiver: JournalReceiver, val count: Int, val manifest: String) {
    val expires = android.os.SystemClock.elapsedRealtime() + 300_000
    suspend fun fetch(offset: Int): kotlinx.serialization.json.JsonObject {
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                return receiver.open(AireVaultGateway.transfer(secret, receiver.request(offset, manifest)))
            } catch (e: java.io.IOException) {
                if (++attempt > 2) throw e
                delay(700L * attempt)
            }
        }
    }
}

@Composable
internal fun VaultMovePanel(close: () -> Unit) = VaultMovePanel(false, close)

@Composable
internal fun VaultMovePanel(diaryOnly: Boolean, close: () -> Unit) {
    val actor = LocalSettings.current.assistantId
    key(actor) { VaultMoveContent(actor, diaryOnly, close) }
}

@Composable
private fun VaultMoveContent(actor: Uuid, diaryOnly: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val binding = remember { VaultBrainBinding(actor, Uuid.random(), "local", "device") }
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<Transfer?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var total by remember { mutableStateOf<Int?>(null) }
    var processed by remember { mutableIntStateOf(0) }
    var inspect by remember { mutableStateOf(false) }
    val db = org.koin.compose.koinInject<me.rerere.rikkahub.data.db.AppDatabase>()
    val book = remember(actor) { me.rerere.rikkahub.data.repository.DiaryStore(context, actor, db.lifeDao()) }
    var portable by remember { mutableStateOf(diaryOnly) }
    suspend fun refresh() {
        status = withContext(Dispatchers.IO) {
            val store = DeviceJournal.open(context, binding)
            val stamps = store.stamps()
            val old = stamps.filter { it.imported }
            val counts = old.groupingBy { it.kind }.eachCount()
            "本机 ${stamps.size} 条  ·  旧库已存 ${old.size} 条\n" +
                "日记 ${counts["JRN"] ?: 0}    交接 ${counts["HOF"] ?: 0}    意图 ${counts["INT"] ?: 0}"
        }
    }
    LaunchedEffect(Unit) { runCatching { refresh() }.onFailure { message = "本机密钥暂不可用" } }
    LaunchedEffect(session) {
        val pending = session ?: return@LaunchedEffect
        delay((pending.expires - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
        if (!busy) {
            session = null
            message = "授权已过期"
        }
    }
    fun start(block: suspend () -> String) {
        if (busy) return
        busy = true
        processed = 0
        total = null
        message = "正在核验…"
        scope.launch {
            try {
                message = block()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                session = null
                val reason = when (error) {
                    is MigrationIssue -> error.reason
                    is VaultReturnIssue -> error.hint
                    is java.io.IOException -> "连接或文件读写中断"
                    is java.security.GeneralSecurityException -> "密钥或加密内容校验失败"
                    else -> if (portable) "请核对迁移口令和文件" else "未通过本机或传输校验"
                }
                val n = total
                message = when {
                    n == null -> reason
                    processed >= n -> "已核验 $processed 条，完成标记写入失败。$reason"
                    else -> "已核验 $processed / $n 条，第 ${processed + 1} 条起未完成。$reason。已存记录保留。"
                }
            } finally {
                DeviceJournal.changed()
                runCatching { refresh() }.onFailure { status = "无法读取本机目录，请保留原件" }
                busy = false
            }
        }
    }
    fun file(uri: Uri?, write: Boolean) {
        if (uri == null || busy) return
        val pass = password.toCharArray()
        password = ""
        confirmation = ""
        start {
            try {
                val n = withContext(Dispatchers.IO) {
                    if (write) {
                        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                            book.export(pass, it, diaryOnly)
                        }
                    } else {
                        requireNotNull(context.contentResolver.openInputStream(uri)).use {
                            book.restore(pass, it, diaryOnly)
                        }
                    }
                }
                if (write) "已导出 $n 条，请妥善保管口令" else "已核验并恢复 $n 条"
            } finally {
                pass.fill('\u0000')
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { file(it, true) }
    val read = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file(it, false) }
    if (inspect) {
        me.rerere.rikkahub.ui.pages.software.PrivatePages(actor, null) { inspect = false }
        return
    }
    me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOff),
        onDismissRequest = { if (!busy) close() },
        title = { Text(if (diaryOnly) "把日记带走" else "旧库迁入与备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (diaryOnly) Text("两个人的普通与私密日记一起加密，保留附件、原编号和开放期限。") else Text(status)
                if (!busy && !portable && session == null) {
                    PrivateIntentAccess(actor)
                    androidx.compose.material3.FilledTonalButton(onClick = { inspect = true }) { Text("逐条核对") }
                }
                val pending = session
                if (busy) {
                    val n = total
                    if (n != null && n > 0) {
                        LinearProgressIndicator(progress = { processed.toFloat() / n }, modifier = Modifier.fillMaxWidth())
                        Text("已核验 $processed / $n 条")
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                } else if (pending != null) {
                    Text("旧库共 ${pending.count} 条。仅迁入当前角色，远端原件保留。")
                    TextButton(enabled = !busy, onClick = {
                        start {
                            session = null
                            if (android.os.SystemClock.elapsedRealtime() >= pending.expires) throw MigrationIssue("授权已过期")
                            total = pending.count
                            withContext(Dispatchers.IO) {
                                receiveLegacy(DeviceJournal.open(context, binding), pending.manifest, pending.count, pending::fetch) { n ->
                                    withContext(Dispatchers.Main) { processed = n }
                                }
                            }
                            "已核验 ${pending.count} 条，旧库迁入完成"
                        }
                    }) { Text("开始迁入") }
                } else if (!portable) {
                    TextButton(enabled = !busy, onClick = {
                        start {
                            val token = VaultConsentActivity.ask(context, "transfer").secret ?: return@start "已取消"
                            session = withContext(Dispatchers.IO) {
                                val receiver = JournalReceiver()
                                val info = receiver.open(AireVaultGateway.transfer(token, receiver.request(-1, "")))
                                Transfer(token, receiver, info.field("count").toInt(), info.field("manifest"))
                            }
                            "授权仅限本次操作"
                        }
                    }) { Text("迁入旧 Aire Private Vault") }
                    Text("逐条核对迁入进度。日记正文请在合页中按作者的分享范围阅读。", style = MaterialTheme.typography.bodySmall)
                    TextButton(enabled = !busy, onClick = {
                        portable = true
                        message = ""
                    }) { Text("加密迁移包 · 导出与恢复") }
                } else {
                    Text("加密包包含回收站中的共享日记。导入后，这些日记仍在回收站。")
                    Text("独立口令至少 12 位，遗失无法找回。恢复到当前角色，同 ID 不覆盖。")
                    OutlinedTextField(
                        password,
                        { password = it },
                        label = { Text("迁移口令") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        enabled = !busy
                    )
                    OutlinedTextField(
                        confirmation,
                        { confirmation = it },
                        label = { Text("导出时再次输入") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        enabled = !busy
                    )
                    Row {
                        TextButton(
                            enabled = !busy && password.length >= 12 && password == confirmation,
                            onClick = { save.launch((if (diaryOnly) "Diary-" else "InfoSET-") + "${System.currentTimeMillis()}.airevault") }
                        ) { Text("加密导出") }
                        TextButton(
                            enabled = !busy && password.length >= 12,
                            onClick = { read.launch(arrayOf("*/*")) }
                        ) { Text("恢复迁移包") }
                    }
                }
                if (!busy && message.isNotBlank()) Text(message)
                if (portable && !busy && !diaryOnly) {
                    TextButton(onClick = {
                        portable = false
                        password = ""
                        confirmation = ""
                        message = ""
                    }) { Text("返回旧库迁入") }
                }
            }
        },
        confirmButton = { TextButton(onClick = close, enabled = !busy) { Text("关闭") } }
    )
}

@Composable
private fun PrivateIntentAccess(actor: Uuid) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val chats = org.koin.compose.koinInject<me.rerere.rikkahub.data.repository.ConversationRepository>()
    val availability = org.koin.compose.koinInject<me.rerere.rikkahub.data.runtime.ProviderAvailabilityRepository>()
    val model by produceState<me.rerere.ai.provider.Model?>(null, actor, settings) {
        val trusted = context.readStringPreference("infoset.primaryConversationIdV2.$actor")
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
        val main = narrationMain(actor, trusted, chats.observeBranchMetadata(actor).first())
        value = if (main == null) settings.getCurrentChatModel()
            else chats.getConversationById(main)?.takeIf { it.assistantId == actor }?.let { settings.getChatModelOf(it) }
    }
    val choices = remember(settings, model) { settings.vaultChoices { availability.status(it).ready } }
    val selected = choices.singleOrNull { it.model.id == model?.id }
    var consent by remember(actor) { mutableStateOf(IntentModelAccess.choice(context, actor)) }
    val approved = IntentModelAccess.pin(consent, settings.vaultModelPin)
    val active = approved?.let { pin -> choices.singleOrNull { it.pin == pin } }
    HorizontalDivider()
    Text("私密待办与交接", style = MaterialTheme.typography.titleSmall)
    Text(when {
        active != null -> "已授权 · " + active.label
        approved != null -> "原模型或接口有变化，请重新授权"
        else -> "尚未授权"
    }, style = MaterialTheme.typography.bodySmall)
    Text("允许当前助手在叙说和轻拍时，将自己的本机待办与交接正文发送到所选模型的独立会话。私下成果加密保存，正文不进入聊天记录。此授权不含日记。",
        style = MaterialTheme.typography.bodySmall)
    if (selected != null && (approved == null || approved != selected.pin)) {
        Text("当前叙说 · " + selected.label + (selected.problem?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall)
        TextButton(enabled = selected.pin != null, onClick = {
            IntentModelAccess.set(context, actor, checkNotNull(selected.pin))
            consent = IntentModelAccess.choice(context, actor)
        }) { Text("授权这个叙说模型") }
    }
    if (approved != null) {
        TextButton(onClick = {
            IntentModelAccess.set(context, actor, null)
            consent = IntentModelAccess.choice(context, actor)
        }) { Text("停止私下处理") }
    }
    HorizontalDivider()
}
