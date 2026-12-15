package me.rerere.rikkahub.data.gifts

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipInputStream

private const val monthlyLifeLettersSource = "monthly_life_letters"
private const val monthlyLifeLettersKind = "MONTHLY_LIFE_LETTER"
private const val monthlyLifeLettersTimezone = "Asia/Shanghai"
private const val monthlyLifeLettersFolder = "给未来一年的十二封生活信"
private const val maxMonthlyArchiveEntries = 5_000
private const val maxMonthlyTextFileBytes = 2 * 1024 * 1024
private const val maxMonthlyImportedTextBytes = 64 * 1024 * 1024
private const val maxCombinedArchiveBytes = 128 * 1024 * 1024

private val monthlyLifeLettersZone: ZoneId = ZoneId.of(monthlyLifeLettersTimezone)
private val monthlyManifestJson = Json { ignoreUnknownKeys = true }
private val monthlySourceRefJson = Json { encodeDefaults = true }
private val monthlyHeading = Regex("(?m)^#\\s+(.+?)\\s*$")
private val monthlyWrittenDate = Regex("(?m)^>\\s*写于[：:]\\s*(20\\d{2}-\\d{2}-\\d{2})")

@Serializable
private data class MonthlyLifeLettersManifest(
    @SerialName("schema_version") val schemaVersion: Int,
    val source: String,
    val timezone: String,
    val kind: String,
    val entries: List<MonthlyLifeLetterManifestEntry>,
)

@Serializable
private data class MonthlyLifeLetterManifestEntry(
    val path: String,
    @SerialName("unlock_date") val unlockDate: String,
)

data class MonthlyLifeLettersImportReport(
    val imported: Int,
    val duplicates: Int,
    val ignored: Int,
    val totalEntries: Int,
    val metadataEntries: Int,
)

data class ParsedMonthlyLifeLettersArchive(
    val letters: List<MailboxLetterEntity>,
    val ignored: Int,
    val totalEntries: Int,
    val metadataEntries: Int,
)

data class MailboxArchiveImportReport(
    val imported: Int,
    val duplicates: Int,
    val ignored: Int,
    val operationId: String,
)

class MonthlyLifeLettersImporter private constructor(private val batch: Batch) {
    private fun interface Batch {
        suspend fun insert(letters: List<MailboxLetterEntity>): Int
    }

    constructor(dao: MailboxLetterDAO) : this(Batch(dao::insertMonthlyArchive))

    internal constructor(insertIfAbsent: suspend (MailboxLetterEntity) -> Long) :
        this(Batch { letters -> letters.count { insertIfAbsent(it) != -1L } })

    suspend fun importZip(
        input: InputStream,
        importedAt: Long = System.currentTimeMillis(),
    ): MonthlyLifeLettersImportReport {
        val parsed = MonthlyLifeLettersArchiveParser.parse(input, importedAt)
        val imported = batch.insert(parsed.letters)
        return MonthlyLifeLettersImportReport(
            imported = imported,
            duplicates = parsed.letters.size - imported,
            ignored = parsed.ignored,
            totalEntries = parsed.totalEntries,
            metadataEntries = parsed.metadataEntries,
        )
    }
}

/** Imports every supported future-mail source from one repository or directory ZIP. */
internal class MailboxArchiveImporter(private val history: me.rerere.rikkahub.data.repository.HistoricalImportService) {
    suspend fun importZip(
        input: InputStream, actor: String = me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID,
        importedAt: Long = System.currentTimeMillis(),
    ): MailboxArchiveImportReport {
        val parsed = parse(input, importedAt)
        val result = history.apply(actor, emptyList(), parsed.first)
        return MailboxArchiveImportReport(result.inserted, result.duplicates, parsed.second, result.operationId)
    }

    fun parse(input: InputStream, importedAt: Long = System.currentTimeMillis()): Pair<List<MailboxLetterEntity>, Int> {
        val archive = readArchiveBytes(input)
        val delayed = DelayedBoxArchiveParser.parse(ByteArrayInputStream(archive), importedAt)
        val monthly = MonthlyLifeLettersArchiveParser.parse(ByteArrayInputStream(archive), importedAt)
        val letters = delayed.letters + monthly.letters
        val ignored = maxOf(delayed.totalEntries, monthly.totalEntries) - letters.size - monthly.metadataEntries
        return letters to ignored.coerceAtLeast(0)
    }

    private fun readArchiveBytes(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            require(total <= maxCombinedArchiveBytes) { "压缩包过大，已停止导入。" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}

/** Manifest-driven parser for both Aire-memory repository ZIPs and the life-letter directory ZIP. */
object MonthlyLifeLettersArchiveParser {
    private data class TextEntry(
        val path: String,
        val bytes: ByteArray,
        val modifiedAt: Long,
    )

    /** Recognize the source before looking for generic historical collections. The
     * alternate marker also routes malformed manifests through the same validation. */
    internal fun isMonthlyManifest(manifestText: String): Boolean {
        val document = runCatching {
            monthlyManifestJson.parseToJsonElement(manifestText.removePrefix("\uFEFF")) as? JsonObject
        }.getOrNull() ?: return false
        return (document["source"] as? JsonPrimitive)?.content == monthlyLifeLettersSource ||
            (document["kind"] as? JsonPrimitive)?.content == monthlyLifeLettersKind
    }

    /** The caller binds all reads to one repository and commit. Only the real parent directory
     * determines where to read a body. The historical import_root field is advisory. */
    internal suspend fun parseManifest(
        manifestPath: String,
        manifestText: String,
        readBytes: suspend (String) -> ByteArray,
    ): List<MailboxLetterEntity> {
        require(manifestPath.substringAfterLast('/') == "manifest.json") { "请选择生活信 manifest.json。" }
        val root = safeRelativePath(manifestPath).removeSuffix("manifest.json")
        val manifest = decodeManifest(manifestText)
        val importedAt = System.currentTimeMillis()
        return coroutineScope {
            manifest.entries.chunked(3).flatMap { group ->
                group.map { item ->
                    async {
                        val path = root + safeRelativePath(item.path)
                        val entry = TextEntry(path, readBytes(path), 0L)
                        buildLetter(manifest, item, entry, importedAt)
                    }
                }.awaitAll()
            }
        }.also(::validateVersions)
    }

    fun parse(
        input: InputStream,
        importedAt: Long = System.currentTimeMillis(),
    ): ParsedMonthlyLifeLettersArchive {
        val textEntries = mutableListOf<TextEntry>()
        var entryCount = 0
        var fileCount = 0
        var acceptedBytes = 0L

        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                require(entryCount <= maxMonthlyArchiveEntries) { "压缩包文件过多，已停止导入。" }
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                fileCount++
                val path = safeArchivePath(entry.name)
                val extension = path?.substringAfterLast('.', "")?.lowercase()
                if (path == null || extension !in setOf("md", "markdown", "txt", "json")) {
                    drainEntry(zip)
                    zip.closeEntry()
                    continue
                }
                val bytes = readEntry(zip, maxMonthlyTextFileBytes)
                zip.closeEntry()
                if (bytes == null) continue
                acceptedBytes += bytes.size
                require(acceptedBytes <= maxMonthlyImportedTextBytes) {
                    "压缩包中的文本内容过大，已停止导入。"
                }
                textEntries += TextEntry(path = path, bytes = bytes, modifiedAt = entry.time)
            }
        }

        val manifestCandidates = textEntries.mapNotNull { entry ->
            if (entry.path.substringAfterLast('/') != "manifest.json") return@mapNotNull null
            if (manifestRoot(entry.path) == null && !isMonthlyManifest(entry.bytes.toString(Charsets.UTF_8))) {
                return@mapNotNull null
            }
            entry.path.removeSuffix("manifest.json") to entry
        }
        if (manifestCandidates.isEmpty()) {
            return ParsedMonthlyLifeLettersArchive(
                letters = emptyList(),
                ignored = fileCount,
                totalEntries = fileCount,
                metadataEntries = 0,
            )
        }
        require(manifestCandidates.size == 1) { "压缩包中存在多个生活信 manifest.json。" }
        val (root, manifestEntry) = manifestCandidates.single()
        val manifest = decodeManifest(manifestEntry.bytes.decodeToString(throwOnInvalidSequence = true))

        val entriesByPath = textEntries.groupBy(TextEntry::path)
        val letters = manifest.entries.map { item ->
            val relativePath = safeRelativePath(item.path)
            val archivePath = root + relativePath
            val matches = entriesByPath[archivePath].orEmpty()
            require(matches.size == 1) { "生活信文件缺失或重复。" }
            buildLetter(
                manifest = manifest,
                item = item,
                entry = matches.single(),
                importedAt = importedAt,
            )
        }

        validateVersions(letters)
        return ParsedMonthlyLifeLettersArchive(
            letters = letters,
            ignored = (fileCount - letters.size - 1).coerceAtLeast(0),
            totalEntries = fileCount,
            metadataEntries = 1,
        )
    }

    private fun validateVersions(letters: List<MailboxLetterEntity>) {
        require(letters.distinctBy { it.id }.size == 12) { "生活信包含重复版本。" }
    }

    private fun decodeManifest(text: String): MonthlyLifeLettersManifest {
        require(text.toByteArray().size <= maxMonthlyTextFileBytes) { "生活信清单过大。" }
        val manifest = try {
            monthlyManifestJson.decodeFromString<MonthlyLifeLettersManifest>(text.removePrefix("\uFEFF"))
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("生活信清单缺项或格式无效。")
        }
        require(manifest.schemaVersion == 1) { "不支持的生活信 manifest 版本。" }
        require(manifest.source == monthlyLifeLettersSource) { "生活信 source 不匹配。" }
        require(manifest.kind == monthlyLifeLettersKind) { "生活信 kind 不匹配。" }
        require(manifest.timezone == monthlyLifeLettersTimezone) { "生活信时区必须为 Asia/Shanghai。" }
        require(manifest.entries.size == 12) { "生活信 manifest 必须包含十二项。" }
        val paths = manifest.entries.map { safeRelativePath(it.path) }
        require(paths.distinct().size == paths.size) { "生活信 manifest 存在重复路径。" }
        manifest.entries.forEach {
            require(runCatching { LocalDate.parse(it.unlockDate) }.isSuccess) { "生活信解锁日期无效。" }
        }
        return manifest
    }

    private fun buildLetter(
        manifest: MonthlyLifeLettersManifest,
        item: MonthlyLifeLetterManifestEntry,
        entry: TextEntry,
        importedAt: Long,
    ): MailboxLetterEntity {
        val unlockDate = LocalDate.parse(item.unlockDate)
        val relativePath = safeRelativePath(item.path)
        require(entry.bytes.size <= maxMonthlyTextFileBytes) { "生活信正文过大。" }
        val rawContent = entry.bytes.decodeToString(throwOnInvalidSequence = true)
        val content = rawContent.removePrefix("\uFEFF")
        require(content.isNotBlank() && '\u0000' !in content) { "生活信正文为空或无效。" }
        val contentHash = sha256(entry.bytes)
        // Legacy ZIP rows used the path in their primary key. The existing DAO also
        // matches source + unlock instant + byte hash, so those rows need no rewrite.
        val stableIdHash = sha256("${manifest.source}\u0000$unlockDate\u0000$contentHash".toByteArray())
        val locator = MonthlyLifeLetterLocator(
            year = unlockDate.year,
            month = unlockDate.monthValue,
            day = unlockDate.dayOfMonth,
            relativePath = relativePath,
            timezone = manifest.timezone,
            contentHash = contentHash,
            manifestSchemaVersion = manifest.schemaVersion,
        )
        val writtenAt = monthlyWrittenDate.find(content)?.groupValues?.get(1)
            ?.let { LocalDate.parse(it).atStartOfDay(monthlyLifeLettersZone).toInstant().toEpochMilli() }
            ?: entry.modifiedAt.takeIf { it > 0 }
            ?: importedAt

        return MailboxLetterEntity(
            id = "monthly-life-letter-${stableIdHash.take(40)}",
            title = monthlyHeading.find(content)?.groupValues?.get(1)?.trim()
                ?: relativePath.substringAfterLast('/').substringBeforeLast('.'),
            summary = content.lineSequence()
                .map(String::trim)
                .firstOrNull { line ->
                    line.isNotEmpty() &&
                        !line.startsWith('#') &&
                        !line.startsWith('>') &&
                        !line.startsWith("```") &&
                        !line.startsWith("-") &&
                        !line.startsWith("*")
                }
                ?.take(240),
            salutation = null,
            body = rawContent,
            signature = null,
            unlockAt = unlockDate.atStartOfDay(monthlyLifeLettersZone).toInstant().toEpochMilli(),
            writtenAt = writtenAt,
            openedAt = null,
            source = monthlyLifeLettersSource,
            sourceRef = monthlySourceRefJson.encodeToString(locator),
        )
    }

    private fun manifestRoot(path: String): String? {
        if (path == "manifest.json") return ""
        val marker = "$monthlyLifeLettersFolder/"
        val markerIndex = path.indexOf(marker)
        if (markerIndex < 0) return null
        val suffix = path.substring(markerIndex + marker.length)
        return if (suffix == "manifest.json") path.substring(0, markerIndex + marker.length) else null
    }

    private fun safeArchivePath(rawPath: String): String? {
        val path = rawPath.replace('\\', '/').trimStart('/')
        val segments = path.split('/').filter(String::isNotBlank)
        if (segments.isEmpty() || segments.any { it == ".." || it.startsWith('.') }) return null
        return segments.joinToString("/")
    }

    private fun safeRelativePath(rawPath: String): String {
        val segments = rawPath.split('/')
        require(segments.none { segment ->
            segment.isBlank() || segment.startsWith('.') || segment.any { it.isISOControl() || it == '\\' || it == ':' }
        }) { "生活信路径无效。" }
        return rawPath
    }

    private fun readEntry(input: InputStream, limit: Int): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) {
                drainEntry(input)
                return null
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun drainEntry(input: InputStream) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (input.read(buffer) >= 0) Unit
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
