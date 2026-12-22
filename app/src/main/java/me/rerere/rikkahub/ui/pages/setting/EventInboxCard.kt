package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.AireEventRule
import me.rerere.rikkahub.data.repository.*
import org.koin.compose.koinInject

private val eventLabels = mapOf("PENDING" to "待送达", "DELIVERED" to "已送达", "ACKNOWLEDGED" to "已确认",
    "ACTED" to "已处理", "RETRACTED" to "已撤回")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EventInboxCard(actor: String) {
    val db = koinInject<AppDatabase>()
    val dao = remember(db) { db.sharedStateDao() }
    var opened by remember(actor) { mutableStateOf(false) }
    var limit by remember(actor) { mutableIntStateOf(40) }
    val stream = remember(dao, actor, limit) { dao.observeEvents(actor, limit) }
    val rows by stream.collectAsStateWithLifecycle(initialValue = emptyList())
    val colors = MaterialTheme.colorScheme
    Surface(onClick = { opened = true }, shape = RoundedCornerShape(26.dp),
        color = colors.surfaceContainer.copy(alpha = .87f), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("事件收件箱", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            val recent = rows.firstOrNull()
            Text(recent?.let { eventLabels[it.status] } ?: "查看", color = colors.primary)
        }
    }
    if (!opened) return
    val rules by remember(dao,actor) { dao.observeEventRules(actor) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var configuring by remember { mutableStateOf(false) }
    var expand by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MM.dd  HH:mm", Locale.getDefault()) }
    ModalBottomSheet(onDismissRequest = { opened = false }, containerColor = colors.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (configuring) "送达偏好" else "事件收件箱", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { configuring = !configuring; expand = ""; menu = "" }) {
                Text(if (configuring) "记录" else "送达偏好")
            }
        }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.75f), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (configuring) {
                items((inboxApps + inboxKinds).keys.toList(), key = { it }) { key ->
                    val value = rules.firstOrNull { it.scope == key }?.mode ?: "ALL"
                    val app = inboxApps[key]
                    val label = app ?: (inboxApps[key.substringBefore('.')].orEmpty() + " · " + inboxKinds[key])
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = if (app != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
                        Box {
                            TextButton(onClick = { menu = key }) { Text(inboxModes[value].orEmpty()) }
                            DropdownMenu(expanded = menu == key, onDismissRequest = { menu = "" }) {
                                inboxModes.forEach { (mode, title) ->
                                    DropdownMenuItem(text = { Text(title) }, onClick = {
                                        menu = ""
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        scope.launch { dao.setEventRule(AireEventRule(actor, key, mode)) }
                                    })
                                }
                            }
                        }
                    }
                }
            } else {
                if (rows.isEmpty()) item { Text("暂无事件", Modifier.padding(16.dp)) }
                items(rows, key = { it.eventId }) { event ->
                    val pending = event.status == "PENDING"
                    val mode = rules.modeFor(event)
                    Surface(shape = RoundedCornerShape(20.dp),
                        color = if (pending) colors.primaryContainer.copy(alpha = .48f) else colors.surfaceContainer) {
                        Column(Modifier.fillMaxWidth().animateContentSize().clickable {
                            expand = if (expand == event.eventId) "" else event.eventId
                        }.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(inboxKinds[event.type] ?: event.type, Modifier.weight(1f))
                                Text(if (pending && mode in setOf("OFF", "MUTE")) inboxModes[mode].orEmpty()
                                    else eventLabels[event.status] ?: event.status, color = colors.primary)
                            }
                            Text(fmt.format(Date(event.occurredAt)), style = MaterialTheme.typography.labelMedium)
                            AnimatedVisibility(visible = expand == event.eventId) {
                                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (id in listOfNotNull(event.objectRef, event.interactionRef, event.eventId, event.batchId, event.receiptId)) {
                                        Text(id, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
                if (rows.size == limit) item { TextButton(onClick = { limit += 40 }) { Text("更早的事件") } }
            }
        }
    }
}
