package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderQuota
import me.rerere.ai.provider.ProviderSetting
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.DashboardSpeed02
import me.rerere.hugeicons.stroke.Refresh
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun SubscriptionUsageButton(providers: List<ProviderSetting>) {
    val accounts = providers.filterIsInstance<ProviderSetting.Account>()
    if (accounts.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(HugeIcons.DashboardSpeed02, contentDescription = "订阅剩余额度")
    }
    if (!open) return
    var refresh by remember { mutableIntStateOf(0) }
    SoftwareAlertDialog(
        onDismissRequest = { open = false },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("订阅剩余额度", Modifier.weight(1f))
                IconButton(onClick = { refresh++ }) {
                    Icon(HugeIcons.Refresh, contentDescription = "更新用量")
                }
            }
        },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(accounts, key = { it.id.toString() }) { account ->
                    key(refresh, account.credential?.accountId, account.credential?.email, account.enabled) {
                        SubscriptionUsage(account)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("完成") } },
    )
}

@Composable
private fun SubscriptionUsage(account: ProviderSetting.Account) {
    val manager = koinInject<ProviderManager>()
    val uri = LocalUriHandler.current
    val credential = account.credential
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(listOfNotNull(account.name, credential?.email, credential?.plan)
            .filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.titleSmall)
        if (!account.enabled || credential == null) {
            Text(if (account.enabled) "请先登录" else "已停用", style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        val result by produceState<Result<ProviderQuota.UsageLimits?>?>(null, account) {
            value = try {
                Result.success(manager.getProviderByType(account).getQuota(account) as? ProviderQuota.UsageLimits)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Result.failure(IllegalStateException("额度查询失败"))
            }
        }
        val limits = result?.getOrNull()
        val windows = limits?.windows.orEmpty().filter { it.usedPercent.isFinite() && it.usedPercent in 0.0..100.0 }
        when {
            result == null -> Text("读取中…")
            result?.isFailure == true -> Text("暂时无法读取，请稍后刷新")
            windows.isEmpty() -> Text(if (limits?.limitReached == true) "已达上限" else "服务未返回剩余额度")
            else -> {
                if (account is ProviderSetting.ChatGPT) Text("最近十分钟内的请求回报", style = MaterialTheme.typography.labelSmall)
                for (window in windows) {
                    val remaining = 100.0 - window.usedPercent
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(window.longLabel(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text("剩余 ${"%.1f".format(remaining)}%", color = MaterialTheme.colorScheme.primary)
                    }
                    LinearProgressIndicator(progress = { (remaining / 100).toFloat() }, modifier = Modifier.fillMaxWidth())
                    window.resetsAt?.let {
                        val stamp = java.time.Instant.ofEpochSecond(it.epochSeconds).atZone(ZoneId.systemDefault())
                        Text("${stamp.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))} 重置",
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        if (account is ProviderSetting.ChatGPT) {
            var failed by remember { mutableStateOf(false) }
            TextButton(onClick = {
                failed = runCatching { uri.openUri("https://chatgpt.com/codex/settings/usage") }.isFailure
            }) { Text("查看官方实时用量 ↗") }
            Text(if (failed) "请在 ChatGPT 设置中查看用量" else "请确认浏览器登录的是同一账号",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
