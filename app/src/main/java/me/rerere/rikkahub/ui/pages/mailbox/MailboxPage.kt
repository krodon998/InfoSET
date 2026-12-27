package me.rerere.rikkahub.ui.pages.mailbox

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.rikkahub.ui.components.ai.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Share03
import me.rerere.hugeicons.stroke.Delete01
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.ArchivedLetterProjection
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.dao.ReadyLetterProjection
import me.rerere.rikkahub.data.db.dao.UpcomingLetterProjection
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.db.entity.mailboxEnvelope
import me.rerere.rikkahub.data.db.entity.mailboxSentAt
import me.rerere.rikkahub.data.db.entity.mailboxUpdatedAt
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.InfoSetObjectTypes
import me.rerere.rikkahub.data.repository.MailboxDraftPatch
import me.rerere.rikkahub.data.repository.MailboxDraftService
import me.rerere.rikkahub.data.repository.NavigationSourceState
import me.rerere.rikkahub.data.repository.ObjectAvailability
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.EnvelopeCard
import me.rerere.rikkahub.ui.pages.software.visual.EnvelopeLook
import me.rerere.rikkahub.ui.pages.software.visual.EnvelopeUi
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.LetterScreen
import me.rerere.rikkahub.ui.pages.software.visual.LetterUi
import me.rerere.rikkahub.ui.pages.software.visual.MailChoices
import me.rerere.rikkahub.ui.pages.software.visual.MailboxScreen
import me.rerere.rikkahub.ui.pages.software.visual.MailboxStrings
import me.rerere.rikkahub.ui.pages.software.visual.MailboxTab
import me.rerere.rikkahub.ui.pages.software.visual.Ornament
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.SealTone
import me.rerere.rikkahub.ui.pages.software.visual.archivePaper
import me.rerere.rikkahub.ui.pages.software.visual.envelope
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import org.koin.compose.koinInject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val ShanghaiZone = ZoneId.of("Asia/Shanghai")

private enum class MailboxSection { Ready, Upcoming, Archive, Favorites }

@Composable
fun MailboxPage(
    onOpenLetter: (String) -> Unit,
    dao: MailboxLetterDAO = koinInject(),
    drafts: MailboxDraftService = koinInject(),
    outgoingRecipientId: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = LocalSettings.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var section by rememberSaveable { mutableStateOf(MailboxSection.Ready) }
    var sending by rememberSaveable(outgoingRecipientId) { mutableStateOf(false) }
    var outgoingPane by rememberSaveable(outgoingRecipientId) { mutableStateOf(OutgoingMailboxPane.Sent) }
    var writing by rememberSaveable(outgoingRecipientId) { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    fun openSection(target: MailboxSection) {
        sending = false
        section = target
        if (drawer.currentValue == DrawerValue.Open) scope.launch { drawer.close() }
    }
    fun openOutgoing(target: OutgoingMailboxPane) {
        sending = true
        outgoingPane = target
        if (drawer.currentValue == DrawerValue.Open) scope.launch { drawer.close() }
    }
    var searchOpen by remember { mutableStateOf(false) }
    val readyFlow = remember(now) { dao.observeReady(now) }
    val upcomingFlow = remember(now) { dao.observeUpcoming(now) }
    val archiveFlow = remember(dao, now) { dao.observeArchived(now) }
    val readyRows by readyFlow.collectAsStateWithLifecycle(emptyList())
    val trashedIds = MailTrash.ids(context).toHashSet()
    val ready = readyRows.filterNot { it.id in trashedIds }
    val upcomingRows by upcomingFlow.collectAsStateWithLifecycle(emptyList())
    val upcoming = remember(upcomingRows,trashedIds) { upcomingRows.filterNot { it.id in trashedIds }.sortedBy { it.unlockAt } }
    val archiveRows by archiveFlow.collectAsStateWithLifecycle(emptyList())
    val marks = LetterFavorites.observe()
    val archive = remember(archiveRows, trashedIds, marks) {
        archiveRows.filterNot { it.id in trashedIds }.map {
            EnvelopeUi(it.id, it.title, it.summary, it.openedAt, writtenAt = it.writtenAt, favorite = it.id in marks)
        }
    }
    val viewingFavorites = !sending && section == MailboxSection.Favorites
    LaunchedEffect(viewingFavorites, marks) {
        if (viewingFavorites) now = System.currentTimeMillis()
    }
    val sentCards = if (viewingFavorites && outgoingRecipientId != null && marks.isNotEmpty()) {
        val rows by remember(dao, outgoingRecipientId) { dao.observeSentCardsTo(outgoingRecipientId) }
            .collectAsStateWithLifecycle(emptyList())
        rows
    } else emptyList()
    val favorites = remember(viewingFavorites, archive, sentCards, marks, trashedIds) {
        if (!viewingFavorites) emptyList() else favoriteLetters(
            marks, trashedIds, archive, sentCards.map {
                EnvelopeUi(it.id, it.title, null, it.writtenAt, favorite = true, sent = true)
            }
        )
    }
    var readingSent by rememberSaveable(outgoingRecipientId) { mutableStateOf<String?>(null) }
    val mailboxNotification = settings.infoOsSettings.notifications["mailbox"]
    val internalReadyNotice = if (
        ready.isNotEmpty() &&
        mailboxNotification?.enabled != false &&
        (mailboxNotification?.categoryEnabled("ready") != false)
    ) {
        if (ready.size == 1) "有一封可以拆开的信" else "有 ${ready.size} 封信可以拆开"
    } else {
        null
    }

    // Keep arrival updates off the layout. Opening an envelope, switching
    // sections or refreshing the clock must not announce a smaller count.
    val toaster = me.rerere.rikkahub.ui.context.LocalToaster.current
    var announced by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    LaunchedEffect(internalReadyNotice, ready, section, sending) {
        if (internalReadyNotice != null && !sending && section == MailboxSection.Ready) {
            val previous = announced.toHashSet()
            if (ready.any { it.id !in previous }) toaster.show(internalReadyNotice)
            announced = ready.mapTo(arrayListOf()) { it.id }
        }
    }

    val nextArrival = upcoming.firstOrNull()?.unlockAt
    LaunchedEffect(nextArrival, now) {
        val remaining = nextArrival?.let { (it - System.currentTimeMillis()).coerceAtLeast(1L) }
        delay(minOf(remaining ?: 60_000L, 60_000L))
        now = System.currentTimeMillis()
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
    )
    SoftwareVisualHost {
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = drawer.isOpen,
            drawerContent = {
                val palette = Infoset.palette
                // The sheet itself extends behind the system bars. Only its controls
                // consume insets. An opaque base under the lens prevents letter bleed.
                val sheet = RoundedCornerShape(bottomEnd = 16.dp)
                val paper = palette.base.copy(alpha = 1f)
                ModalDrawerSheet(
                    modifier = Modifier.fillMaxHeight().width(minOf(240.dp, LocalConfiguration.current.screenWidthDp.dp * .62f)),
                    drawerContainerColor = paper,
                    drawerTonalElevation = 0.dp,
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    drawerShape = sheet,
                ) {
                    Column(
                        Modifier.fillMaxSize().background(paper).mailGlass(sheet)
                            .systemBarsPadding()
                            .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        IText(
                            strings.title,
                            Infoset.type.section,
                            Modifier.padding(start = 8.dp, top = 8.dp, bottom = 14.dp)
                        )
                        HorizontalDivider(color = palette.line)
                        Spacer(Modifier.height(8.dp))
                        MailboxDrawerItem("收信", Glyph.Envelope, !sending && section == MailboxSection.Ready) {
                            openSection(MailboxSection.Ready)
                        }
                        MailboxDrawerItem("未到的信件", Glyph.Seal, !sending && section == MailboxSection.Upcoming) {
                            openSection(MailboxSection.Upcoming)
                        }
                        MailboxDrawerItem("已拆信件", Glyph.Book, !sending && section == MailboxSection.Archive) {
                            openSection(MailboxSection.Archive)
                        }
                        MailboxDrawerItem("收藏的信件", Glyph.Star, viewingFavorites) {
                            openSection(MailboxSection.Favorites)
                        }
                        if (outgoingRecipientId != null) {
                            MailboxDrawerItem(
                                "已寄出",
                                Glyph.Pen,
                                sending && outgoingPane == OutgoingMailboxPane.Sent,
                            ) { openOutgoing(OutgoingMailboxPane.Sent) }
                            MailboxDrawerItem(
                                "待寄出",
                                Glyph.Seal,
                                sending && outgoingPane == OutgoingMailboxPane.Drafts,
                            ) { openOutgoing(OutgoingMailboxPane.Drafts) }
                        }
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = palette.line)
                        Spacer(Modifier.height(8.dp))
                        MailboxDrawerItem("设置", Glyph.Settings) {
                            scope.launch {
                                drawer.close()
                                nav.navigate(Screen.MailboxSettings())
                            }
                        }
                        MailboxDrawerItem("返回", Glyph.Back) { nav.popBackStack() }
                    }
                }
            },
        ) {
            MailboxScreen(
                tab = when (section) {
                    MailboxSection.Ready -> MailboxTab.Ready
                    MailboxSection.Upcoming -> MailboxTab.Upcoming
                    MailboxSection.Archive -> MailboxTab.Archive
                    MailboxSection.Favorites -> MailboxTab.Favorites
                },
                // Sealed letters expose only their arrival time to the UI.
                ready = ready.map { EnvelopeUi(it.id, "待拆的信", null, it.unlockAt, writtenAt = it.writtenAt) },
                upcoming = remember(upcoming, now) {
                    upcoming.map { EnvelopeUi(it.id, null, null, it.unlockAt, daysUntil(now, it.unlockAt)) }
                },
                archive = archive,
                favorites = favorites,
                now = now,
                strings = strings,
                onOpen = { id ->
                    if (viewingFavorites && favorites.any { it.id == id && it.sent }) readingSent = id
                    else onOpenLetter(id)
                },
                onBack = { nav.popBackStack() },
                sentPane = outgoingRecipientId?.let { recipient ->
                    {
                        key(recipient) {
                            OutgoingLetters(
                                dao = dao,
                                drafts = drafts,
                                recipientId = recipient,
                                pane = outgoingPane,
                                onPane = { outgoingPane = it },
                            )
                        }
                    }
                },
                statusInset = statusInset,
                bottomInset = navInset,
                onSearch = { searchOpen = true },
                internalNotice = internalReadyNotice,
                sending = sending,
                onSelectSent = { showSent ->
                    if (showSent) openOutgoing(outgoingPane) else openSection(section)
                },
                onMenu = { scope.launch { drawer.open() } },
                onWrite = outgoingRecipientId?.let { { writing = true } },
            )
        }
        if (outgoingRecipientId != null) readingSent?.takeUnless { it in trashedIds }?.let { id ->
            SentLetterPreview(dao, outgoingRecipientId, id) { readingSent = null }
        }
        if (writing && outgoingRecipientId != null) {
            WriteFutureLetter(drafts, outgoingRecipientId, onDismiss = { writing = false })
        }
        if (searchOpen) {
            key(outgoingRecipientId) {
                MailboxSearchDialog(
                    dao = dao,
                    sentRecipientId = outgoingRecipientId,
                    favoriteIds = if (viewingFavorites) favorites.mapTo(hashSetOf()) { it.id } else null,
                    onOpenReceived = { id ->
                        searchOpen = false
                        onOpenLetter(id)
                    },
                    onDismiss = { searchOpen = false },
                )
            }
        }
    }
}

@Composable
internal fun Modifier.mailGlass(shape: RoundedCornerShape, frosted: Boolean = false): Modifier {
    val p = Infoset.palette
    val light = Color.White.copy(if (p.night) .36f else .96f)
    val edge = p.accent.copy(if (p.night) .48f else .30f)
    val opacity = if (frosted) .36f else .94f
    return clip(shape)
        .background(Brush.linearGradient(listOf(p.sheet.copy(opacity), p.base.copy(opacity * .92f), p.sheet.copy(opacity))))
        .background(Brush.verticalGradient(listOf(light.copy(.14f), Color.Transparent, p.accent.copy(.055f))))
        .border(1.3.dp, Brush.linearGradient(0f to light, .28f to edge, .5f to light,
            .79f to edge, 1f to light), shape)
}

@Composable
private fun MailboxDrawerItem(label: String, glyph: Glyph, selected: Boolean = false, onClick: () -> Unit) {
    val p = Infoset.palette
    val ink = if (selected) p.accent else p.ink
    NavigationDrawerItem(
        selected = selected,
        onClick = onClick,
        label = { IText(label, Infoset.type.body, color = ink) },
        icon = { GlyphIcon(glyph, if (selected) p.accent else p.ink2, size = 19.dp, filled = selected && glyph == Glyph.Star) },
        shape = RoundedCornerShape(22.dp),
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = p.accent.copy(alpha = .14f),
            unselectedContainerColor = Color.Transparent,
        ),
    )
}

private enum class OutgoingMailboxPane { Drafts, Sent }

@Composable
private fun OutgoingLetters(
    dao: MailboxLetterDAO,
    drafts: MailboxDraftService,
    recipientId: String,
    pane: OutgoingMailboxPane,
    onPane: (OutgoingMailboxPane) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        MailChoices(
            first = "已寄出",
            second = "待寄出",
            secondSelected = pane == OutgoingMailboxPane.Drafts,
            onSelect = { onPane(if (it) OutgoingMailboxPane.Drafts else OutgoingMailboxPane.Sent) },
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 420.dp)
                .fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
        )
        when (pane) {
            OutgoingMailboxPane.Sent -> SentLetters(dao, recipientId)
            OutgoingMailboxPane.Drafts -> DraftLetters(drafts, recipientId)
        }
    }
}

@Composable
private fun DraftLetters(service: MailboxDraftService, recipientId: String) {
    val draftsList by remember(service, recipientId) {
        service.observeDrafts(INFOSET_USER_ACTOR_ID, recipientId)
    }.collectAsStateWithLifecycle(emptyList())
    val hidden = MailTrash.ids(LocalContext.current)
    val rows = draftsList.filterNot { it.id in hidden }
    var editing by remember { mutableStateOf<MailboxLetterEntity?>(null) }
    val zone = ZoneId.systemDefault()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 76.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (rows.isEmpty()) item { IText("还没有待寄出的草稿。", Infoset.type.bodySmall) }
        itemsIndexed(rows, key = { _, letter -> letter.id }) { index, letter ->
            val modified = sentLetterTime.format(Instant.ofEpochMilli(letter.mailboxUpdatedAt()).atZone(zone))
            val source = letter.mailboxEnvelope()?.sourceDescriptor
            EnvelopeCard(
                e = EnvelopeUi(letter.id, letter.title, letter.summary, letter.mailboxUpdatedAt()),
                index = index,
                tone = SealTone.Sealed,
                foot = if (source == null) "最近修改 · $modified" else "历史来源 · $modified",
                onClick = { editing = letter },
            )
        }
    }
    editing?.let { draft ->
        DraftEditor(
            service = service,
            initial = draft,
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun DraftEditor(
    service: MailboxDraftService,
    initial: MailboxLetterEntity,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    val palette = Infoset.palette
    var title by rememberSaveable(initial.id) { mutableStateOf(initial.title) }
    var body by rememberSaveable(initial.id) { mutableStateOf(initial.body) }
    var date by rememberSaveable(initial.id) { mutableStateOf(LocalDate.now(zone).plusDays(1)) }
    var calendarOpen by rememberSaveable(initial.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun run(action: suspend () -> Unit) {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            try {
                action()
                onDismiss()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxSize().background(palette.base).systemBarsPadding().imePadding()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundBack({ if (!saving) onDismiss() }, "返回待寄出")
                IText("待寄出", Infoset.type.section, Modifier.weight(1f))
                QuietAction("保存", {
                    if (body.isNotBlank()) {
                        run {
                            service.updateDraft(
                                INFOSET_USER_ACTOR_ID,
                                initial.id,
                                MailboxDraftPatch(title = title, body = body),
                                executionSource = "UI",
                            )
                        }
                    }
                }, enabled = !saving && body.isNotBlank(), color = palette.accent)
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IText("尚未寄出", Infoset.type.label, color = palette.accent)
                Column(
                    Modifier.fillMaxWidth().background(palette.paper, RoundedCornerShape(20.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LetterTextField(title, { title = it }, "标题", singleLine = true)
                    LetterTextField(body, { body = it }, "正文", singleLine = false)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietAction("现在寄出", {
                        if (body.isNotBlank()) {
                            run {
                                service.updateDraft(
                                    INFOSET_USER_ACTOR_ID,
                                    initial.id,
                                    MailboxDraftPatch(title = title, body = body),
                                    executionSource = "UI",
                                )
                                service.sendNow(INFOSET_USER_ACTOR_ID, initial.id, executionSource = "UI")
                            }
                        }
                    }, enabled = !saving && body.isNotBlank(), color = palette.accent)
                    QuietAction("设置开启时间", { calendarOpen = true }, enabled = !saving && body.isNotBlank())
                }
                QuietAction("删除草稿", {
                    run { service.archiveDraft(INFOSET_USER_ACTOR_ID, initial.id, executionSource = "UI") }
                }, enabled = !saving)
                if (failed) IText("操作没有保存，请稍后再试。", Infoset.type.bodySmall)
            }
        }
    }

    if (calendarOpen) {
        val tomorrow = LocalDate.now(zone).plusDays(1)
        val allowedDates = remember(tomorrow) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) =
                    !Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().isBefore(tomorrow)
            }
        }
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = allowedDates,
        )
        DatePickerDialog(
            onDismissRequest = { calendarOpen = false },
            colors = DatePickerDefaults.colors(containerColor = palette.paper),
            confirmButton = {
                QuietAction("寄出", {
                    picker.selectedDateMillis?.let {
                        date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    calendarOpen = false
                    run {
                        service.updateDraft(
                            INFOSET_USER_ACTOR_ID,
                            initial.id,
                            MailboxDraftPatch(title = title, body = body),
                            executionSource = "UI",
                        )
                        service.sendLater(
                            INFOSET_USER_ACTOR_ID,
                            initial.id,
                            date.atStartOfDay(zone).toInstant().toEpochMilli(),
                            executionSource = "UI",
                        )
                    }
                }, enabled = picker.selectedDateMillis?.let(allowedDates::isSelectableDate) == true)
            },
            dismissButton = { QuietAction("取消", { calendarOpen = false }) },
        ) {
            DatePicker(
                state = picker,
                showModeToggle = false,
                colors = DatePickerDefaults.colors(containerColor = palette.paper)
            )
        }
    }
}

@Composable
private fun SentLetters(dao: MailboxLetterDAO, recipientId: String) {
    val allSent by remember(dao, recipientId) { dao.observeSentByUserTo(recipientId) }
        .collectAsStateWithLifecycle(emptyList())
    val settings = LocalSettings.current
    val hidden = MailTrash.ids(LocalContext.current)
    val sent = allSent.filterNot { it.id in hidden }
    val recipientLabel = settings.assistants.firstOrNull { it.id.toString() == recipientId }
        ?.name?.takeIf { it.isNotBlank() } ?: "Aire"
    val zone = ZoneId.systemDefault()
    var readingId by remember(recipientId) { mutableStateOf<String?>(null) }
    val marks = LetterFavorites.observe()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 76.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (sent.isEmpty()) item { IText("还没有寄出的信。", Infoset.type.bodySmall) }
        itemsIndexed(sent, key = { _, letter -> letter.id }) { index, letter ->
            val unlock = Instant.ofEpochMilli(letter.unlockAt).atZone(zone).toLocalDate()
            EnvelopeCard(
                e = EnvelopeUi(letter.id, "已寄给 $recipientLabel", null, letter.unlockAt, favorite = letter.id in marks, sent = true),
                index = index,
                tone = SealTone.Sealed,
                foot = "$unlock 可拆",
                onClick = { readingId = letter.id },
            )
        }
    }
    readingId?.let { id -> SentLetterPreview(dao, recipientId, id) { readingId = null } }
}

@Composable
private fun SentLetterPreview(dao: MailboxLetterDAO, recipientId: String, readingId: String, dismiss: () -> Unit) {
    val recipientLabel = LocalSettings.current.assistants.firstOrNull { it.id.toString() == recipientId }
        ?.name?.takeIf { it.isNotBlank() } ?: "Aire"
    val zone = ZoneId.systemDefault()
    var attempt by remember(recipientId, readingId) { mutableStateOf(0) }
    var original by remember(recipientId, readingId, attempt) { mutableStateOf<MailboxLetterEntity?>(null) }
    var readFailed by remember(recipientId, readingId, attempt) { mutableStateOf(false) }
    LaunchedEffect(dao, recipientId, readingId, attempt) {
        val id = readingId
        try {
            original = dao.getSentByUser(id, recipientId)
            readFailed = original == null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            readFailed = true
        }
    }
    key(readingId) {
        Dialog(
            onDismissRequest = dismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            val density = LocalDensity.current
            val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
            val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
            val letter = original
            val sentAt = letter?.let { it.mailboxSentAt() ?: it.writtenAt }
            LetterScreen(
                letter = letter?.let {
                    LetterUi(it.id, it.title, it.salutation, it.body, it.signature, it.writtenAt,
                        openedAt = it.openedAt ?: sentAt ?: it.writtenAt,
                        showWrittenAt = false,
                        detailLines = listOf(
                            "收件人 · $recipientLabel",
                            "寄出 · " + sentLetterTime.format(Instant.ofEpochMilli(sentAt ?: it.writtenAt).atZone(zone)),
                            "可拆 · " + sentLetterTime.format(Instant.ofEpochMilli(it.unlockAt).atZone(zone)),
                        ),
                    )
                },
                loaded = readFailed || letter != null,
                unavailable = "信件暂不可用，点此重试",
                onRetry = { attempt++ },
                // This is the sender's existing copy, not a receive/unseal operation.
                onUnseal = {},
                actions = { if (letter != null) SentLetterStar(readingId) },
                onBack = dismiss,
                list = rememberLazyListState(),
                statusInset = statusInset,
                bottomInset = navInset,
            )
        }
    }
}

@Composable
private fun WriteFutureLetter(service: MailboxDraftService, recipientId: String, initialTitle: String = "", onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    var title by rememberSaveable(recipientId) { mutableStateOf(initialTitle) }
    var body by rememberSaveable(recipientId) { mutableStateOf("") }
    var date by rememberSaveable(recipientId) { mutableStateOf(LocalDate.now(zone).plusDays(1)) }
    var calendarOpen by rememberSaveable { mutableStateOf(false) }
    var sealing by rememberSaveable(recipientId) { mutableStateOf(false) }
    var decisionOpen by rememberSaveable(recipientId) { mutableStateOf(false) }
    val recipient =
        LocalSettings.current.assistants.firstOrNull { it.id.toString() == recipientId }?.name?.ifBlank { "Aire" }
            ?: "Aire"
    val palette = Infoset.palette
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun commit(send: Boolean) {
        if (saving || body.isBlank()) return
        saving = true
        failed = false
        scope.launch {
            try {
                val draft = service.createDraft(
                    actorId = INFOSET_USER_ACTOR_ID,
                    recipientId = recipientId,
                    title = title,
                    body = body,
                    executionSource = "UI",
                )
                if (send) {
                    service.sendLater(
                        INFOSET_USER_ACTOR_ID,
                        draft.id,
                        date.atStartOfDay(zone).toInstant().toEpochMilli(),
                        executionSource = "UI",
                    )
                }
                onDismiss()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }

    val back = {
        if (!saving) {
            when {
                decisionOpen -> decisionOpen = false
                sealing -> sealing = false
                else -> onDismiss()
            }
        }
    }

    Dialog(
        onDismissRequest = back,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(
            Modifier.fillMaxSize().background(palette.base).systemBarsPadding().imePadding().padding(horizontal = 16.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoundBack(back, if (sealing) "返回编辑" else "返回信箱")
                IText(if (sealing) "装信封" else "写信", Infoset.type.section, Modifier.weight(1f))
                QuietAction(if (sealing) "完成" else "装信封", {
                    if (!saving && body.isNotBlank()) {
                        if (!date.isAfter(LocalDate.now(zone))) {
                            failed = true
                            sealing = false
                        } else if (!sealing) {
                            sealing = true
                        } else {
                            decisionOpen = true
                        }
                    }
                }, enabled = !saving && body.isNotBlank(), color = palette.accent)
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IText("收件人 · $recipient", Infoset.type.label, Modifier.weight(1f)
                        .border(.8.dp, palette.line, RoundedCornerShape(12.dp)).padding(10.dp), maxLines = 2)
                    Box(Modifier.border(.8.dp, palette.line, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        if (sealing) IText("可拆信日 · $date", Infoset.type.bodySmall, Modifier.padding(vertical = 10.dp))
                        else QuietAction("可拆信日 · $date", { calendarOpen = true }, color = palette.accent)
                    }
                }
                if (sealing) {
                    Ornament(Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp).widthIn(max = 430.dp).fillMaxWidth(.84f).aspectRatio(1.8f)) {
                        val pad = 5.dp.toPx()
                        envelope(
                            Rect(pad, pad, size.width - pad, size.height - pad),
                            EnvelopeLook(tone = SealTone.Sealed, printed = true),
                            palette,
                            archivePaper(palette),
                        )
                    }
                } else {
                    Column(
                        Modifier.fillMaxWidth().background(palette.paper, RoundedCornerShape(20.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LetterTextField(title, { title = it }, "标题", singleLine = true)
                        LetterTextField(body, { body = it }, "正文", singleLine = false)
                    }
                }
                if (failed) IText("未保存，请检查可拆信日后重试。", Infoset.type.bodySmall)
            }
        }
    }

    if (decisionOpen) {
        Dialog(onDismissRequest = { if (!saving) decisionOpen = false }) {
            Surface(
                modifier = Modifier.widthIn(max = 320.dp),
                shape = RoundedCornerShape(22.dp),
                color = palette.paper,
                tonalElevation = 0.dp,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IText("装好信封", Infoset.type.title)
                    IText("寄给 $recipient · $date 可拆", Infoset.type.bodySmall)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    ) {
                        QuietAction("存草稿", {
                            decisionOpen = false
                            commit(send = false)
                        }, enabled = !saving)
                        QuietAction("现在寄出", {
                            decisionOpen = false
                            commit(send = true)
                        }, enabled = !saving, color = palette.accent)
                    }
                    QuietAction("继续编辑", {
                        decisionOpen = false
                        sealing = false
                    }, enabled = !saving, color = palette.ink2)
                }
            }
        }
    }

    if (calendarOpen) {
        val tomorrow = LocalDate.now(zone).plusDays(1)
        val allowedDates = remember(tomorrow) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) =
                    !Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().isBefore(tomorrow)
            }
        }
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = allowedDates,
        )
        DatePickerDialog(
            onDismissRequest = { calendarOpen = false },
            colors = DatePickerDefaults.colors(containerColor = palette.paper),
            confirmButton = {
                QuietAction("确定日期", {
                    picker.selectedDateMillis?.let {
                        date =
                            Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    failed = false
                    calendarOpen = false
                }, enabled = picker.selectedDateMillis?.let(allowedDates::isSelectableDate) == true)
            },
            dismissButton = { QuietAction("取消", { calendarOpen = false }) },
        ) {
            DatePicker(
                state = picker,
                showModeToggle = false,
                colors = DatePickerDefaults.colors(containerColor = palette.paper),
            )
        }
    }
}

@Composable
private fun LetterTextField(value: String, update: (String) -> Unit, label: String, singleLine: Boolean) {
    val style = if (singleLine) Infoset.type.title else Infoset.type.body
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    BasicTextField(
        value = value,
        onValueChange = update,
        singleLine = singleLine,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (singleLine) 48.dp else 180.dp)
            .semantics { contentDescription = label },
        textStyle = style.copy(color = Infoset.palette.ink),
        cursorBrush = SolidColor(Infoset.palette.accent),
        decorationBox = { field ->
            Box {
                if (value.isEmpty() && !focused) IText(label, style, color = Infoset.palette.ink2)
                field()
            }
        },
    )
}

/** Resolve the original letter and the reference lifecycle in one database snapshot. */
internal fun openedMailboxReference(db: AppDatabase, refs: ObjectReferenceRepository, id: String) =
    db.invalidationTracker.createFlow("mailbox_letters", "object_source_state").map {
        db.withTransaction {
            val ref = ObjectRef(InfoSetObjectTypes.MAILBOX_APP, InfoSetObjectTypes.MAILBOX_LETTER, id)
            if (refs.resolve(ref, INFOSET_USER_ACTOR_ID).availability == ObjectAvailability.AVAILABLE) {
                db.mailboxLetterDao().getOpened(id, System.currentTimeMillis())
            } else {
                null
            }
        }
    }

/** Read only what the owner can already see in the inbox or management page.
 * Private drafts remain owner-only; opening this reference never unseals or mutates a letter.
 */
internal fun chatMailboxReference(db: AppDatabase, refs: ObjectReferenceRepository, id: String) =
    db.invalidationTracker.createFlow("mailbox_letters", "object_source_state").map {
        db.withTransaction {
            val dao = db.mailboxLetterDao()
            val ref = ObjectRef(InfoSetObjectTypes.MAILBOX_APP, InfoSetObjectTypes.MAILBOX_LETTER, id)
            dao.getSentByUser(id) ?: dao.getDraftOwned(id, INFOSET_USER_ACTOR_ID)
                ?.takeIf { it.mailboxEnvelope()?.archivedAt == null } ?:
                if (refs.resolve(ref, INFOSET_USER_ACTOR_ID).availability == ObjectAvailability.AVAILABLE)
                    dao.getOpened(id, System.currentTimeMillis())
                else null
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
    referenceOnly: Boolean = false,
    chatReference: Boolean = false,
    shareToChat: ((String, String) -> Unit)? = null,
) {
    var letter by remember(id, referenceOnly) { mutableStateOf<MailboxLetterEntity?>(null) }
    var sealed by remember(id, referenceOnly) { mutableStateOf(false) }
    var loaded by remember(id, referenceOnly) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val nav = LocalNavController.current
    val density = LocalDensity.current
    val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = restoredNavigationState?.scrollIndex ?: 0,
        initialFirstVisibleItemScrollOffset = restoredNavigationState?.scrollOffset ?: 0,
    )
    val db = if (referenceOnly) koinInject<AppDatabase>() else null
    val refs = if (referenceOnly) koinInject<ObjectReferenceRepository>() else null
    LaunchedEffect(id, referenceOnly) {
        if (db != null && refs != null) {
            (if (chatReference) chatMailboxReference(db, refs, id) else openedMailboxReference(db, refs, id)).collect { opened ->
                letter = opened
                loaded = true
            }
            return@LaunchedEffect
        }
        val due = dao.getReferenceAvailability(id)?.unlockAt
        loaded = true
        if (due != null) {
            delay((due - System.currentTimeMillis()).coerceAtLeast(0))
            letter = dao.getOpened(id, System.currentTimeMillis())
            sealed = letter == null && due <= System.currentTimeMillis()
        }
        loaded = true
    }
    SoftwareVisualHost {
        val context = LocalContext.current
        var sharing by remember(id) { mutableStateOf(false) }
        if (sharing) letter?.let { LetterShareDialog(it, shareToChat) { sharing = false } }
        var reply by remember { mutableStateOf(false) }
        var deleting by remember { mutableStateOf(false) }
        if (reply) WriteFutureLetter(koinInject(), LocalSettings.current.assistantId.toString(),
            "回信 · " + letter?.title.orEmpty()) { reply = false }
        if (deleting) me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(onDismissRequest = { deleting = false },
            title = { androidx.compose.material3.Text("移至本机回收站？") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = {
                MailTrash.move(context, id, true)
                deleting = false
                nav.popBackStack()
            }) { androidx.compose.material3.Text("删除") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { deleting = false }) {
                androidx.compose.material3.Text("取消")
            } })
        val surface = rememberHazeState()
        val env = Infoset.env
        val optics = !env.lowGpu && !env.thermalSevere && !env.reducedMotion
        LetterScreen(
            modifier = if (optics) Modifier.hazeSource(state = surface) else Modifier,
            actions = {
                if (!referenceOnly) androidx.compose.foundation.layout.Box {
                    val star = letterStar(id)
                    var menu by remember(id) { mutableStateOf(false) }
                    androidx.compose.material3.IconButton(onClick = { menu = true },
                        modifier = Modifier.hairlineGlass(CircleShape, Infoset.palette, tint = .80f, elevation = 4.dp)
                            .semantics { contentDescription = if (star.marked) "信件菜单，已收藏" else "信件菜单" }) {
                        Box {
                            GlyphIcon(Glyph.Menu, Infoset.palette.ink2, size = 21.dp)
                            if (star.marked) GlyphIcon(Glyph.Star, Infoset.palette.accent,
                                Modifier.align(Alignment.TopEnd).offset(x = 7.dp, y = (-6).dp), 11.dp, filled = true)
                        }
                    }
                    val shape = RoundedCornerShape(24.dp)
                    androidx.compose.material3.DropdownMenu(menu, { menu = false },
                        modifier = (if (optics) Modifier.chatSurfaceGlass(surface, Infoset.palette.sheet, shape,
                            GlassSurface.Rail) else Modifier).mailGlass(shape, optics).padding(horizontal = 6.dp),
                        shape = shape, containerColor = Color.Transparent, shadowElevation = 0.dp) {
                        LetterMenuActions(
                            star = star, readable = letter != null, close = { menu = false },
                            onReply = { reply = true }, onShare = { sharing = true }, onDelete = { deleting = true },
                        )
                    }
                }
            },
            letter = letter?.takeUnless { chatReference && id in MailTrash.ids(context) }?.let {
                val displayOpened = if (chatReference && it.source in setOf("user_sent", "mailbox_draft"))
                    it.openedAt ?: it.writtenAt else it.openedAt
                LetterUi(it.id, it.title, it.salutation, it.body, it.signature, it.writtenAt, displayOpened,
                    showWrittenAt = hasLetterDate(it.source))
            } ?: if (sealed) LetterUi(id, "待拆的信", null, "", null, 0L, null) else null,
            loaded = loaded,
            unavailable = stringResource(R.string.mailbox_letter_unavailable),
            onUnseal = {
                if (!referenceOnly) {
                    scope.launch {
                        val opened = dao.open(id, System.currentTimeMillis())
                        if (opened != null) letter = opened
                    }
                }
            },
            onBack = { nav.popBackStack() },
            list = listState,
            statusInset = statusInset,
            bottomInset = navInset,
        )
    }
}

private val sentLetterTime = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm", Locale.getDefault())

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


@Composable
internal fun LetterMenuActions(
    star: LetterStar, readable: Boolean, close: () -> Unit,
    onReply: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit,
) {
    listOf("回信", star.label, "分享", "删除").forEach { name ->
        val color = when {
            name == "删除" -> Infoset.palette.signal
            name == star.label && star.marked -> Infoset.palette.accent
            else -> Infoset.palette.ink
        }
        val interaction = remember(name) { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val glow by animateFloatAsState(if (pressed) 1f else 0f, label = "信件菜单")
        val enabled = name == "删除" || readable
        val tint = if (enabled) color else color.copy(alpha = .4f)
        val light = if (name == "删除") color else Infoset.palette.accent
        Row(Modifier.widthIn(min = 132.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(19.dp))
            .background(Brush.linearGradient(listOf(light.copy(alpha = glow * .16f),
                Color.White.copy(alpha = glow * .22f), light.copy(alpha = glow * .09f))))
            .clickable(interactionSource = interaction, indication = null, enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Button) {
                close()
                when (name) {
                    "回信" -> onReply()
                    "分享" -> onShare()
                    star.label -> star.click()
                    "删除" -> onDelete()
                }
            },
            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            if (name == star.label) GlyphIcon(Glyph.Star, tint, size = 18.dp, filled = star.marked)
            else androidx.compose.material3.Icon(when (name) {
                "回信" -> HugeIcons.Edit01
                "分享" -> HugeIcons.Share03
                else -> HugeIcons.Delete01
            }, null, Modifier.size(18.dp), tint = tint)
            androidx.compose.material3.Text(name, color = tint, fontWeight = FontWeight.Medium)
        }
    }
}
