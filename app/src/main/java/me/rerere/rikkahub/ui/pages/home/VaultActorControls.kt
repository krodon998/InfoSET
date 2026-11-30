package me.rerere.rikkahub.ui.pages.home

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.vault.*

@Composable
internal fun VaultActorControls(brain: VaultBrain?, home: DaddyHomeRepository, readingGrant: VaultReadingGrant?) {
    if (brain == null) {
        Text("Aire 自主读写需为本对话配置 HTTPS Chat Completions 模型和 API 密钥。")
        return
    }
    val binding = brain.binding
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reader by VaultActorSession.reading.collectAsState()
    val organizer by VaultOrganizer.current.collectAsState()
    val writer by VaultActorSession.writing.collectAsState()
    var busy by remember(binding) { mutableStateOf(false) }
    var failed by remember(binding) { mutableStateOf(false) }
    val grants by remember(home) { home.observeGrants() }.collectAsState(initial = emptyList())
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val deadline = (grants.mapNotNull { it.expiresAt } + listOfNotNull(reader?.expires, writer?.expires, organizer?.grant?.expiresAt)).filter { it > now }.minOrNull()
    LaunchedEffect(deadline) {
        if (deadline != null) { delay((deadline - System.currentTimeMillis()).coerceAtLeast(0)); now = System.currentTimeMillis() }
    }
    var readActive by remember { mutableStateOf(false) }
    var writeActive by remember { mutableStateOf(false) }
    var organizeActive by remember { mutableStateOf(false) }
    LaunchedEffect(reader, writer, organizer, binding, grants, now, readingGrant) {
        organizeActive = organizer?.lease?.binding == binding && organizer?.lease?.active(home) == true
        readActive = reader?.binding == binding && reader?.active(home) == true
        writeActive = writer?.binding == binding && writer?.active(home) == true
    }
    Text("Aire 自主读写", style = MaterialTheme.typography.titleMedium)
    Text("只授权本对话的 ${binding.model}（${binding.endpoint}）。阅读会把获准的一条正文交给此模型；写入会用本对话最近六条消息中的文字另写私密记录。")
    if (readActive) {
        TextButton(onClick = { VaultActorSession.reading.value = null }) { Text("停止 Aire 自主阅读") }
    } else if (readingGrant != null) {
        TextButton(enabled = !busy, onClick = {
            scope.launch {
                val ids = activeVaultGrants(home, DaddyCapability.PRIVATE_VAULT_READ)
                if (ids != null && AireVaultGateway.grants.value === readingGrant) {
                    VaultActorSession.reading.value = VaultActorLease(binding, readingGrant.expiresAt,
                        DaddyCapability.PRIVATE_VAULT_READ, ids, read = readingGrant)
                    failed = false
                } else failed = true
            }
        }) { Text("允许 Aire 阅读已授权条目") }
    }
    if (writeActive) {
        TextButton(onClick = { VaultActorSession.writing.value = null }) { Text("停止 Aire 自主写入") }
    } else {
        TextButton(enabled = !busy, onClick = {
            busy = true
            failed = false
            scope.launch {
                try {
                    val ids = checkNotNull(activeVaultGrants(home, DaddyCapability.PRIVATE_VAULT_APPEND))
                    val grant = AireVaultGateway.authorizeAppend(context)
                    check(activeVaultGrants(home, DaddyCapability.PRIVATE_VAULT_APPEND) == ids)
                    VaultActorSession.writing.value = VaultActorLease(binding, grant.expiresAt,
                        DaddyCapability.PRIVATE_VAULT_APPEND, ids, append = grant::append)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { failed = true }
                finally { busy = false }
            }
        }) { Text(if (busy) "等待写入授权…" else "独立授权 Aire 追加私密记录") }
    }
    Text("整理会将选中记录的标题与分类交给上面的模型。按正文整理还需要单独授权阅读同一条记录。")
    if (organizeActive) {
        TextButton(onClick = { VaultOrganizer.current.value = null }) { Text("停止 Aire 整理") }
    } else {
        TextButton(enabled = !busy, onClick = {
            busy = true
            failed = false
            scope.launch {
                try {
                    val cap = DaddyCapability.PRIVATE_VAULT_ORGANIZE
                    val ids = checkNotNull(activeVaultGrants(home, cap))
                    val grant = AireVaultGateway.authorizeMetadata(context)
                    check(activeVaultGrants(home, cap) == ids)
                    VaultOrganizer.current.value = VaultOrganization(VaultActorLease(binding, grant.expiresAt, cap, ids), grant)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { failed = true }
                finally { busy = false }
            }
        }) { Text("独立授权 Aire 整理一条记录") }
    }
    if (failed) Text("授权暂不可用，请检查 Daddy Home 中对应的私库权限与活动账本权限。")
}
