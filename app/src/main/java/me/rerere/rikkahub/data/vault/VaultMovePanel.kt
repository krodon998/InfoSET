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
import kotlinx.coroutines.*
import me.rerere.rikkahub.ui.context.LocalSettings
import kotlin.uuid.Uuid

private class Transfer(val secret: String, val receiver: JournalReceiver, val count: Int, val manifest: String) {
    val expires = android.os.SystemClock.elapsedRealtime() + 300_000
    suspend fun fetch(offset: Int) = receiver.open(AireVaultGateway.transfer(secret, receiver.request(offset,manifest)))
}

@Composable
internal fun VaultMovePanel(close: () -> Unit) {
    val actor = LocalSettings.current.assistantId
    key(actor) { VaultMoveContent(actor, close) }
}

@Composable
private fun VaultMoveContent(actor: Uuid, close: () -> Unit) {
    val context = LocalContext.current
    val binding = remember { VaultBrainBinding(actor, Uuid.random(),"local","device") }
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<Transfer?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var processed by remember { mutableIntStateOf(0) }
    var portable by remember { mutableStateOf(false) }
    suspend fun refresh() {
        status = withContext(Dispatchers.IO) { DeviceJournal.open(context,binding).status() }
    }
    LaunchedEffect(Unit) { runCatching { refresh() }.onFailure { message = "本机密钥暂不可用" } }
    LaunchedEffect(session) {
        val pending = session ?: return@LaunchedEffect
        delay((pending.expires - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
        if (!busy) { session = null; message = "授权已过期" }
    }
    fun start(block: suspend () -> String) {
        if (busy) return
        busy = true
        processed = 0
        message = "正在核验…"
        scope.launch {
            try {
                message = block()
                refresh()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                session = null
                message = if (processed > 0) "已核验 $processed 条，第 ${processed + 1} 条起未完成。可重新授权续接。"
                    else "操作未完成，请检查授权、网络、文件或口令。已有记录会保留。"
            } finally { busy = false }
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
                    val journal = DeviceJournal.open(context,binding)
                    if (write) requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use {
                        JournalPack.write(journal,pass,it)
                    } else requireNotNull(context.contentResolver.openInputStream(uri)).use {
                        JournalPack.restore(journal,pass,it)
                    }
                }
                if (write) "已导出 $n 条，请妥善保管口令" else "已核验并恢复 $n 条"
            } finally { pass.fill('\u0000') }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { file(it,true) }
    val read = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file(it,false) }
    me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = { if (!busy) close() },
        title = { Text("私密连续性") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(status)
                val pending = session
                if (pending != null) {
                    Text("旧库共 ${pending.count} 条。仅迁入当前角色，远端原件保留。")
                    TextButton(enabled = !busy, onClick = {
                        start {
                            session = null
                            check(android.os.SystemClock.elapsedRealtime() < pending.expires)
                            withContext(Dispatchers.IO) {
                                receiveLegacy(DeviceJournal.open(context,binding),pending.manifest,pending.count,pending::fetch) {
                                    n -> withContext(Dispatchers.Main) { processed = n }
                                }
                            }
                            "已核验 ${pending.count} 条，旧库迁入完成"
                        }
                    }) { Text("开始迁入") }
                } else if (!portable) {
                    TextButton(enabled = !busy,onClick = {
                        start {
                            val token = VaultConsentActivity.ask(context,"transfer").secret ?: return@start "已取消"
                            session = withContext(Dispatchers.IO) {
                                val receiver = JournalReceiver()
                                val info = receiver.open(AireVaultGateway.transfer(token,receiver.request(-1,"")))
                                Transfer(token,receiver,info.field("count").toInt(),info.field("manifest"))
                            }
                            "授权仅限本次操作"
                        }
                    }) { Text("迁入旧 Aire Private Vault") }
                    TextButton(enabled = !busy,onClick = { portable = true }) { Text("加密迁移包 · 导出与恢复") }
                } else {
                    Text("独立口令至少 12 位，遗失无法找回。恢复到当前角色，同 ID 不覆盖。")
                    OutlinedTextField(password,{password=it},label={Text("迁移口令")}, singleLine=true,
                        visualTransformation=PasswordVisualTransformation(),enabled=!busy)
                    OutlinedTextField(confirmation,{confirmation=it},label={Text("导出时再次输入")}, singleLine=true,
                        visualTransformation=PasswordVisualTransformation(),enabled=!busy)
                    Row {
                        TextButton(enabled=!busy && password.length>=12 && password==confirmation,
                            onClick={save.launch("Aire-${System.currentTimeMillis()}.airevault")}) { Text("加密导出") }
                        TextButton(enabled=!busy && password.length>=12,
                            onClick={read.launch(arrayOf("*/*"))}) { Text("恢复迁移包") }
                    }
                }
                if (busy) LinearProgressIndicator()
                Text(if (busy && processed>0) "已核验 $processed 条" else message)
            }
        }, confirmButton = { TextButton(onClick=close,enabled=!busy) { Text("关闭") } }
    )
}
