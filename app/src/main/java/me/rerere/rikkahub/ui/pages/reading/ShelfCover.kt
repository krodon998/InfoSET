package me.rerere.rikkahub.ui.pages.reading

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.DataInputStream
import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.data.repository.ReadingRepository
import org.koin.compose.koinInject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

private const val COVER_EDGE = 720
private val coverSlot = Semaphore(1)

private data class CoverKey(
    val id: String,
    val source: String,
    val version: Int,
    val kind: String,
    val created: Long,
)

private class Thumbnail(bitmap: Bitmap?) {
    val image = bitmap?.asImageBitmap()
    val cost = bitmap?.allocationByteCount ?: 32768
}

// Eviction only drops the cache reference. A book in motion may still be drawing that bitmap.
private val covers =
    object : LruCache<CoverKey, Thumbnail>(12 * 1024 * 1024) {
        override fun sizeOf(key: CoverKey, value: Thumbnail) = value.cost
    }

@Composable
internal fun rememberBookCover(book: ReadingItemEntity): ImageBitmap? {
    if (book.sourceKind != "epub" && book.sourceKind != "pdf") return null
    val repository = koinInject<ReadingRepository>()
    val key =
        CoverKey(
            book.readingItemId,
            book.sourceObjectId,
            book.documentVersion,
            book.sourceKind,
            book.createdAt,
        )
    val state = remember(key) { mutableStateOf(covers.get(key)) }
    LaunchedEffect(key, repository) {
        if (state.value != null) return@LaunchedEffect
        state.value =
            withContext(Dispatchers.IO) {
                coverSlot.withPermit {
                    covers.get(key)
                        ?: try {
                            val bitmap =
                                repository.withCoverFile(book) { file ->
                                    if (key.kind == "pdf") pdfCover(file)
                                    else epubCover(file)?.let(::sampleCover)
                                }
                            Thumbnail(bitmap).also { covers.put(key, it) }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            null // Transient I/O failures can be retried after re-entry.
                        }
                }
            }
    }
    return state.value?.image
}

private fun pdfCover(file: File): Bitmap? =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { renderer ->
            if (renderer.pageCount < 1) return null
            renderer.openPage(0).use { page ->
                if (page.width < 1 || page.height < 1) return null
                val scale = COVER_EDGE.toFloat() / maxOf(page.width, page.height)
                val width = (page.width * scale).roundToInt().coerceAtLeast(1)
                val height = (page.height * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

private fun sampleCover(bytes: ByteArray): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val edge = maxOf(options.outWidth, options.outHeight)
    if (
        options.outWidth < 1 ||
            options.outHeight < 1 ||
            edge > 16384 ||
            options.outWidth.toLong() * options.outHeight > 48_000_000L
    )
        return null
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (edge / options.inSampleSize >= COVER_EDGE * 2) options.inSampleSize *= 2
    val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    val ratio = COVER_EDGE.toFloat() / maxOf(image.width, image.height)
    if (ratio >= 1f) return image
    val scaled =
        Bitmap.createScaledBitmap(
            image,
            (image.width * ratio).roundToInt().coerceAtLeast(1),
            (image.height * ratio).roundToInt().coerceAtLeast(1),
            true,
        )
    if (scaled !== image) image.recycle()
    return scaled
}

// The chapter parser exposes text only. Read just the two package records and the declared image.
private fun epubCover(file: File): ByteArray? =
    ZipFile(file).use { zip ->
        if (zip.size() !in 1..12000) return null
        var opf: String? = null
        val container = zip.bounded("META-INF/container.xml", 128 * 1024) ?: return null
        scanPackage(container) { parent, xml ->
            if (opf == null && parent == "rootfiles" && xml.name == "rootfile") {
                opf = xml.getAttributeValue(null, "full-path")
            }
        }
        val path = entryPath("", opf ?: return null) ?: return null
        val manifest = zip.bounded(path, 1024 * 1024) ?: return null
        var legacyId: String? = null
        var explicit: String? = null
        val images = mutableMapOf<String, String>()
        scanPackage(manifest) { parent, xml ->
            fun attr(name: String) = xml.getAttributeValue(null, name).orEmpty().trim()
            if (parent == "metadata" && xml.name == "meta" && attr("name") == "cover") {
                legacyId = attr("content")
            }
            if (
                parent == "manifest" &&
                    xml.name == "item" &&
                    attr("media-type").startsWith("image/")
            ) {
                val id = attr("id")
                val href = attr("href")
                if (id.isNotEmpty() && href.isNotEmpty()) {
                    images[id] = href
                    if (attr("properties").split(' ', '\t', '\n', '\r').contains("cover-image"))
                        explicit = href
                }
            }
        }
        val href = explicit ?: images[legacyId] ?: return null
        val image = entryPath(path.substringBeforeLast('/', ""), href) ?: return null
        zip.bounded(image, 6 * 1024 * 1024)
    }

private fun ZipFile.bounded(path: String, maximum: Int): ByteArray? {
    val entry = getEntry(path) ?: return null
    if (
        entry.isDirectory ||
            entry.size !in 1L..maximum.toLong() ||
            entry.compressedSize <= 0 ||
            entry.size > 256L * entry.compressedSize
    )
        return null
    val bytes = ByteArray(entry.size.toInt())
    DataInputStream(getInputStream(entry)).use { input ->
        input.readFully(bytes)
        if (input.read() != -1) return null
    }
    return bytes
}

// Relative references may climb out of the OPF directory, never out of the ZIP root.
private fun entryPath(base: String, href: String): String? {
    val uri = URI(href.replace(" ", "%20"))
    if (uri.isAbsolute || uri.rawAuthority != null || uri.rawQuery != null) return null
    val path = uri.path ?: return null
    if (path.isBlank() || path.startsWith('/') || '\\' in path || '\u0000' in path) return null
    val parts = ArrayDeque<String>()
    for (part in "$base/$path".split('/')) {
        when (part) {
            "",
            "." -> Unit
            ".." -> if (parts.removeLastOrNull() == null) return null
            else -> parts.addLast(part)
        }
    }
    return parts.joinToString("/")
}

private fun scanPackage(bytes: ByteArray, onStart: (String?, XmlPullParser) -> Unit) {
    val parser =
        XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
    if (parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
    }
    parser.setInput(bytes.inputStream(), null)
    val tags = ArrayDeque<String>()
    while (true) {
        when (parser.nextToken()) {
            XmlPullParser.START_TAG -> {
                require(tags.size < 32 && parser.attributeCount < 128)
                onStart(tags.lastOrNull(), parser)
                tags.addLast(parser.name)
            }
            XmlPullParser.END_TAG -> tags.removeLast()
            XmlPullParser.DOCDECL -> error("Unsupported package declaration")
            XmlPullParser.END_DOCUMENT -> return
        }
    }
}
