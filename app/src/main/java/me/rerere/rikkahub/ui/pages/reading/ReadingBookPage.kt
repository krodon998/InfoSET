package me.rerere.rikkahub.ui.pages.reading

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import org.koin.compose.koinInject

private val LocalPdfFile = staticCompositionLocalOf<File?> { null }
private val LocalPdfFailure = staticCompositionLocalOf { false }

@Composable
fun ReadingBookPage(
    itemId: String,
    documentVersion: Int? = null,
    onOpenSettings: () -> Unit,
    repository: ReadingRepository = koinInject(),
    initialSectionId: String? = null,
    initialOffset: Int? = null,
    referenceOnly: Boolean = false,
    onShareBook: ((String, Int) -> Unit)? = null,
) {
    val nav = LocalNavController.current
    val context = LocalContext.current
    val shareScope = rememberCoroutineScope()
    val partner = LocalSettings.current.getCurrentAssistant().id.toString()
    val style = readerStyle(repository)
    var activeId by androidx.compose.runtime.saveable.rememberSaveable(itemId) { mutableStateOf(itemId) }
    var landing by androidx.compose.runtime.saveable.rememberSaveable(itemId) {
        mutableStateOf(ChapterLanding.Entry)
    }
    val chapterId = activeId
    var row by remember(repository, chapterId) { mutableStateOf<ReadingItemEntity?>(null) }
    var unavailable by remember(repository, chapterId) { mutableStateOf(false) }
    LaunchedEffect(repository, chapterId) {
        try {
            repository.observeItem(chapterId).collect {
                row = it
                unavailable = it == null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            unavailable = true
        }
    }
    val mineRemoved by remember(repository) { repository.observeRemovedIds(INFOSET_USER_ACTOR_ID) }
        .collectAsState(initial = null)
    val partnerRemoved by remember(repository, partner) { repository.observeRemovedIds(partner) }
        .collectAsState(initial = null)
    val denied = referenceOnly && (mineRemoved?.contains(chapterId) == true ||
        partnerRemoved?.contains(chapterId) == true)
    val loadingAccess = referenceOnly && (mineRemoved == null || partnerRemoved == null)
    val chapter = row
    if (chapter == null || unavailable || denied || loadingAccess) {
        Box(Modifier.fillMaxSize().background(style.ink.paper), contentAlignment = Alignment.Center) {
            if (unavailable || denied) {
                TextButton(onClick = { nav.popBackStack() }) { Text("章节不可用，返回") }
            } else CircularProgressIndicator(color = style.ink.accent)
        }
        return
    }
    val entry = landing == ChapterLanding.Entry
    val activeVersion = documentVersion.takeIf { entry } ?: chapter.documentVersion
    key(chapterId, activeVersion) {
        var document by remember { mutableStateOf<ReadingDocument?>(null) }
        var failed by remember { mutableStateOf(false) }
        var pdfFile by remember { mutableStateOf<File?>(null) }
        var noImage by remember { mutableStateOf(false) }
        LaunchedEffect(chapterId, activeVersion) {
            val opened =
                try {
                    repository.openDocument(chapterId, activeVersion)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    failed = true
                    return@LaunchedEffect
                }
            document = opened
            if (opened.item.sourceKind.equals("pdf", true)) {
                var file: File? = null
                try {
                    withContext(Dispatchers.IO) {
                        val bytes = repository.pdfBytes(chapterId, opened.documentVersion)
                        val cache = File.createTempFile("book-", ".pdf", context.cacheDir)
                        file = cache
                        cache.writeBytes(bytes)
                    }
                    pdfFile = file
                    awaitCancellation()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    noImage = true
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) { file?.delete() }
                }
            }
        }
        val c = style.ink
        Box(
            Modifier.fillMaxSize().background(c.paper).testTag("reading.reader"),
            contentAlignment = Alignment.Center,
        ) {
            val opened = document
            if (failed)
                TextButton(onClick = { nav.popBackStack() }) { Text("无法打开这本书，返回", color = c.ink) }
            else if (opened == null) CircularProgressIndicator(color = c.accent)
            else
                CompositionLocalProvider(
                    LocalPdfFile provides pdfFile,
                    LocalPdfFailure provides noImage,
                ) {
                    ReaderPaper(
                        opened.copy(item = chapter),
                        repository,
                        style,
                        partner,
                        initialSectionId.takeIf { entry },
                        initialOffset.takeIf { entry },
                        onOpenSettings,
                        landing = landing,
                        shareBook = onShareBook?.takeUnless { referenceOnly }?.let { callback ->
                            {
                                shareScope.launch {
                                    val available = try {
                                        repository.canShareReference(chapterId, opened.documentVersion, partner)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        false
                                    }
                                    if (available) callback(chapterId, opened.documentVersion)
                                    else Toast.makeText(context, "书籍引用已不可用", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        openChapter = { target, position ->
                            landing = position
                            activeId = target
                        },
                        back = { nav.popBackStack() },
                        markOf = { id ->
                            ReaderMark.decode(context.readStringPreference("reading.effect.$id"))
                        },
                        rememberMark = { id, mark ->
                            context.writeStringPreference("reading.effect.$id", mark.code)
                        },
                        copy = { text ->
                            val clipboard =
                                context.getSystemService(Context.CLIPBOARD_SERVICE)
                                    as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("共读", text))
                        },
                        share = { text ->
                            val send =
                                Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                            runCatching { context.startActivity(Intent.createChooser(send, null)) }
                                .onFailure {
                                    Toast.makeText(context, "暂时无法分享", Toast.LENGTH_SHORT).show()
                                }
                        },
                    )
                }
            val brightness = style.prefs.brightness
            if (brightness < .999f)
                Box(
                    Modifier.matchParentSize()
                        .background(Color.Black.copy(alpha = (1 - brightness) * .62f))
                )
        }
    }
}

@Composable
internal fun StyledSection(section: ReadingSection, style: TextStyle) {
    SelectionContainer(Modifier.verticalScroll(rememberScrollState()).padding(18.dp)) {
        MarkdownBlock(section.text, style = style)
    }
}

/** PDF page numbers and aspect ratio never depend on font preferences. */
@Composable
internal fun FixedPage(
    doc: ReadingDocument,
    repository: ReadingRepository,
    i: Int,
    m: Modifier,
    tap: (Float) -> Unit,
    fallback: () -> Unit,
) {
    val file = LocalPdfFile.current
    val failed = LocalPdfFailure.current
    val userTap by rememberUpdatedState(tap)
    BoxWithConstraints(
        m.pointerInput(Unit) { detectTapGestures { userTap(it.x / size.width.coerceAtLeast(1)) } },
        contentAlignment = Alignment.Center,
    ) {
        val maxPx = constraints.maxWidth.coerceIn(256, 1800)
        var image by remember(file, i, maxPx) { mutableStateOf<ImageBitmap?>(null) }
        var unavailable by remember(file, i) { mutableStateOf(false) }
        LaunchedEffect(file, i, maxPx) {
            if (file == null) return@LaunchedEffect
            try {
                image =
                    withContext(Dispatchers.IO) {
                        val descriptor =
                            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                        val pdf =
                            try {
                                PdfRenderer(descriptor)
                            } catch (e: Exception) {
                                descriptor.close()
                                throw e
                            }
                        pdf.use { renderer ->
                            renderer.openPage(i).use { page ->
                                val scale =
                                    minOf(
                                        maxPx.toFloat() / page.width.coerceAtLeast(1),
                                        2200f / page.height.coerceAtLeast(1),
                                    )
                                val bitmap =
                                    Bitmap.createBitmap(
                                        (page.width * scale).roundToInt().coerceAtLeast(1),
                                        (page.height * scale).roundToInt().coerceAtLeast(1),
                                        Bitmap.Config.ARGB_8888,
                                    )
                                bitmap.eraseColor(android.graphics.Color.WHITE)
                                page.render(
                                    bitmap,
                                    null,
                                    null,
                                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                                )
                                bitmap.asImageBitmap()
                            }
                        }
                    }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                unavailable = true
            }
        }
        val ready = image
        when {
            failed || unavailable -> TextButton(onClick = fallback) { Text("改看文字层") }
            ready != null -> Image(ready, "${doc.item.title} · 第 ${i+1} 页", Modifier.fillMaxSize())
            else -> CircularProgressIndicator()
        }
    }
}
