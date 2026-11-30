package me.rerere.rikkahub.ui.pages.mailbox

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.dao.ArchivedLetterProjection
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.dao.ReadyLetterProjection
import me.rerere.rikkahub.data.db.dao.UpcomingLetterProjection
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.gifts.MailboxArchiveImporter
import me.rerere.rikkahub.data.repository.NavigationSourceState
import me.rerere.rikkahub.ui.components.nav.BackButton
import org.koin.compose.koinInject
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.platform.LocalDensity
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.EnvelopeUi
import me.rerere.rikkahub.ui.pages.software.visual.LetterScreen
import me.rerere.rikkahub.ui.pages.software.visual.LetterUi
import me.rerere.rikkahub.ui.pages.software.visual.MailboxScreen
import me.rerere.rikkahub.ui.pages.software.visual.MailboxStrings
import me.rerere.rikkahub.ui.pages.software.visual.MailboxTab
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val Paper = Color(0xFFFBF7F0)
private val PaperCard = Color(0xFFFFFCF8)
private val PaperInk = Color(0xFF40372F)
private val PaperAccent = Color(0xFFC8A97E)
private val ShanghaiZone = ZoneId.of("Asia/Shanghai")

private enum class MailboxSection { Ready, Upcoming, Archive }

@Composable
fun MailboxPage(
    onOpenLetter: (String) -> Unit,
    dao: MailboxLetterDAO = koinInject(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importer = remember(dao) { MailboxArchiveImporter(dao) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var section by remember { mutableStateOf(MailboxSection.Ready) }
    var isImporting by remember { mutableStateOf(false) }
    var importDialogTitle by remember { mutableStateOf<String?>(null) }
    var importDialogMessage by remember { mutableStateOf<String?>(null) }
    val readyFlow = remember(now) { dao.observeReady(now) }
    val upcomingFlow = remember(now) { dao.observeUpcoming(now) }
    val archiveFlow = remember(dao) { dao.observeArchived() }
    val ready by readyFlow.collectAsStateWithLifecycle(emptyList())
    val upcoming by upcomingFlow.collectAsStateWithLifecycle(emptyList())
    val archive by archiveFlow.collectAsStateWithLifecycle(emptyList())

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val readError = context.getString(R.string.mailbox_import_read_error)
        isImporting = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri) ?: error(readError)
                    input.use { importer.importZip(it) }
                }
            }
            result.onSuccess { report ->
                importDialogTitle = context.getString(R.string.mailbox_import_complete_title)
                importDialogMessage = context.getString(
                    R.string.mailbox_import_complete_message,
                    report.imported,
                    report.duplicates,
                    report.ignored,
                )
            }.onFailure { error ->
                importDialogTitle = context.getString(R.string.mailbox_import_failed_title)
                importDialogMessage = context.getString(
                    R.string.mailbox_import_failed_message,
                    error.message ?: readError,
                )
            }
            isImporting = false
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            now = System.currentTimeMillis()
        }
    }

    val nav = LocalNavController.current
    val density = LocalDensity.current
    val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val strings = MailboxStrings(
        title = stringResource(R.string.mailbox_title),
        subtitle = stringResource(R.string.mailbox_subtitle),
        tabReady = stringResource(R.string.mailbox_tab_ready, ready.size),
        tabUpcoming = stringResource(R.string.mailbox_tab_upcoming),
        tabArchive = stringResource(R.string.mailbox_tab_archive),
        emptyReady = stringResource(R.string.mailbox_empty_ready),
        emptyUpcoming = stringResource(R.string.mailbox_empty_upcoming),
        emptyArchive = stringResource(R.string.mailbox_empty_archive),
        readyToOpen = stringResource(R.string.mailbox_ready_to_open),
        locked = stringResource(R.string.mailbox_locked_letter),
        daysUntil = { days -> context.getString(R.string.mailbox_days_until, days.toInt()) },
        import = stringResource(R.string.mailbox_import_delayed_box),
    )
    SoftwareVisualHost {
        MailboxScreen(
            tab = when (section) {
                MailboxSection.Ready -> MailboxTab.Ready
                MailboxSection.Upcoming -> MailboxTab.Upcoming
                MailboxSection.Archive -> MailboxTab.Archive
            },
            onTab = { tab ->
                section = when (tab) {
                    MailboxTab.Ready -> MailboxSection.Ready
                    MailboxTab.Upcoming -> MailboxSection.Upcoming
                    MailboxTab.Archive -> MailboxSection.Archive
                }
            },
            // Sealed letters expose only their arrival time to the UI.
            ready = ready.map { EnvelopeUi(it.id, it.title, it.summary, it.unlockAt) },
            upcoming = upcoming.map { EnvelopeUi(it.id, null, null, it.unlockAt, daysUntil(now, it.unlockAt)) },
            archive = archive.map { EnvelopeUi(it.id, it.title, it.summary, it.openedAt) },
            now = now,
            strings = strings,
            onOpen = onOpenLetter,
            onBack = { nav.popBackStack() },
            onImport = {
                importLauncher.launch(
                    arrayOf(
                        "application/zip",
                        "application/x-zip-compressed",
                        "application/octet-stream",
                    )
                )
            },
            importing = isImporting,
            statusInset = statusInset,
            bottomInset = navInset,
        )
    }

    if (importDialogMessage != null) {
        AlertDialog(
            onDismissRequest = {
                importDialogTitle = null
                importDialogMessage = null
            },
            title = { Text(importDialogTitle.orEmpty()) },
            text = { Text(importDialogMessage.orEmpty()) },
            confirmButton = {
                TextButton(
                    onClick = {
                        importDialogTitle = null
                        importDialogMessage = null
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        )
    }
}

/**
 * The letter page reads without marking it opened. The user unseals by hand (long-press the wax
 * seal or the 拆封 action); only then `MailboxLetterDAO.open` records openedAt (P139/P145).
 */
@Composable
fun MailboxLetterPage(
    id: String,
    restoredNavigationState: NavigationSourceState? = null,
    dao: MailboxLetterDAO = koinInject(),
) {
    var letter by remember(id) { mutableStateOf<MailboxLetterEntity?>(null) }
    var loaded by remember(id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val nav = LocalNavController.current
    val density = LocalDensity.current
    val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = restoredNavigationState?.scrollIndex ?: 0,
        initialFirstVisibleItemScrollOffset = restoredNavigationState?.scrollOffset ?: 0,
    )
    LaunchedEffect(id) {
        letter = dao.getUnlocked(id, System.currentTimeMillis())
        loaded = true
    }
    SoftwareVisualHost {
        LetterScreen(
            letter = letter?.let {
                LetterUi(it.id, it.title, it.salutation, it.body, it.signature, it.writtenAt, it.openedAt)
            },
            loaded = loaded,
            unavailable = stringResource(R.string.mailbox_letter_unavailable),
            onUnseal = {
                scope.launch {
                    val opened = dao.open(id, System.currentTimeMillis())
                    if (opened != null) letter = opened
                }
            },
            onBack = { nav.popBackStack() },
            list = listState,
            statusInset = statusInset,
            bottomInset = navInset,
        )
    }
}

private fun daysUntil(now: Long, unlockAt: Long): Long {
    val today = Instant.ofEpochMilli(now).atZone(ShanghaiZone).toLocalDate()
    val unlockDate = Instant.ofEpochMilli(unlockAt).atZone(ShanghaiZone).toLocalDate()
    return ChronoUnit.DAYS.between(today, unlockDate).coerceAtLeast(1)
}

@Suppress("unused")
private fun formatDate(timestamp: Long): String {
    val formatter = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.getDefault())
    return Instant.ofEpochMilli(timestamp).atZone(ShanghaiZone).format(formatter)
}
