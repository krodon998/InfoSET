package me.rerere.rikkahub.ui.pages.backup.components

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import me.rerere.rikkahub.data.sync.BackupRecoveryCode
import me.rerere.rikkahub.data.sync.BackupRecoveryKeyStore
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog

private enum class CodeAction { CHOOSE, SAVE_NEW, ENTER_EXISTING, VIEW }

@Composable
internal fun BackupRecoveryControl(promptWhenMissing: Boolean = true) {
    val context = LocalContext.current
    val keys = remember(context) { BackupRecoveryKeyStore(context) }
    var configured by remember(keys) { mutableStateOf(keys.exists()) }
    var action by remember {
        mutableStateOf<CodeAction?>(if (!configured &&
            promptWhenMissing) {
            CodeAction.CHOOSE
        } else {
            null
        })
    }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    fun close() {
        code = ""
        error = false
        action = null
    }

    TextButton(onClick = {
        error = false
        action = CodeAction.CHOOSE
    }) {
        Text(if (configured) "管理备份恢复码" else "设置备份恢复码")
    }
    if (action == null) return
    SoftwareAlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = ::close,
        title = { Text("备份恢复码") },
        text = {
            Column {
                when (action) {
                    CodeAction.CHOOSE -> {
                        Text("新备份会加密。请把恢复码单独存进密码管理器，换机时用它打开备份。恢复后需要重新填写服务密钥或登录账号。")
                        TextButton(onClick = {
                            try {
                                code = if (configured) keys.read() else BackupRecoveryCode.generate()
                                action = if (configured) CodeAction.VIEW else CodeAction.SAVE_NEW
                            } catch (_: Exception) {
                                error = true
                            }
                        }) { Text(if (configured) "查看本机恢复码" else "生成恢复码") }
                        TextButton(onClick = {
                            code = ""
                            error = false
                            action = CodeAction.ENTER_EXISTING
                        }) {
                            Text("输入已有恢复码")
                        }
                    }
                    CodeAction.ENTER_EXISTING -> {
                        Text(if (configured) {
                            "保存前请先留好原恢复码。原来的备份仍需要原码。"
                        } else {
                            "输入旧手机生成的完整恢复码，然后导入备份。"
                        })
                        OutlinedTextField(
                            value = code,
                            onValueChange = {
                                code = it.trim()
                                error = false
                            },
                            singleLine = true,
                            label = { Text("恢复码") },
                            visualTransformation = PasswordVisualTransformation(),
                        )
                    }
                    CodeAction.SAVE_NEW, CodeAction.VIEW -> {
                        Text("请单独保存。旧手机和恢复码同时丢失后，加密备份无法恢复。")
                        Text(code)
                        TextButton(onClick = {
                            val clip = ClipData.newPlainText("InfoSET 备份恢复码", code)
                            clip.description.extras = PersistableBundle().apply {
                                putBoolean("android.content.extra.IS_SENSITIVE", true)
                            }
                            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                        }) { Text("复制恢复码") }
                    }
                    null -> Unit
                }
                if (error) Text("恢复码无效或本机密钥不可用，请核对后重试。")
            }
        },
        confirmButton = {
            if (action == CodeAction.SAVE_NEW || action == CodeAction.ENTER_EXISTING) {
                TextButton(onClick = {
                    try {
                        keys.save(code)
                        configured = true
                        close()
                    } catch (_: Exception) {
                        error = true
                    }
                }) { Text(if (action == CodeAction.SAVE_NEW) "我已单独保存" else "使用此恢复码") }
            } else {
                TextButton(onClick = ::close) { Text("关闭") }
            }
        },
        dismissButton = {
            if (action == CodeAction.SAVE_NEW || action == CodeAction.ENTER_EXISTING) {
                TextButton(onClick = ::close) { Text("取消") }
            }
        },
    )
}
