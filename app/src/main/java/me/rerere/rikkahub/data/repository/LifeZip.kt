package me.rerere.rikkahub.data.repository

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.Normalizer
import java.util.zip.CRC32
import java.util.zip.ZipFile

internal data class LifeZipIndex(
    val revision: String,
    val root: String,
    val sizes: Map<String, Long>,
    val skipped: Int,
) {
    // A moving branch keeps its source identity across exports. Never impersonate a GitHub binding.
    val binding: String get() = "zip:" + root.ifEmpty { "local" }
}

internal class LifeZipIssue(message: String) : IllegalArgumentException(message)

private fun ensureZip(ok: Boolean, reason: String) {
    if (!ok) throw LifeZipIssue(reason)
}

/** Copy only the compressed stream to private cache. No member name is ever used as a disk path. */
internal fun <T> readLifeZip(
    cache: File,
    input: InputStream,
    expected: String? = null,
    selected: Set<String> = emptySet(),
    consume: (LifeZipIndex, Map<String, ByteArray>) -> T,
): T = input.use { stream ->
    val temp = File.createTempFile("life-", ".zip", cache)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32768)
        var compressed = 0L
        temp.outputStream().use { output ->
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                compressed += n
                ensureZip(n > 0 && compressed <= 128L * 1024 * 1024, "压缩包读取失败或超过 128 MiB")
                output.write(buf, 0, n)
                digest.update(buf, 0, n)
            }
        }
        val revision = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        ensureZip(expected == null || expected == revision, "压缩包已变更，请重新选择")
        ZipFile(temp).use { zip ->
            ensureZip(zip.size() in 1..20000, "空包或超过两万项，请分包")
            val names = hashSetOf<String>()
            val files = linkedMapOf<String, Long>()
            var count = 0
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                val path = e.name.removeSuffix("/")
                ensureZip(path.length in 1..1024 && path.none {
                    it.isISOControl() || it == '\\' || it == ':' || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'
                } && path.split('/').all { it.isNotBlank() && it != "." && it != ".." }, "目录含不安全路径")
                ensureZip(names.add(Normalizer.normalize(path, Normalizer.Form.NFC).lowercase()), "目录含重名路径")
                if (e.isDirectory) continue
                count++
                if (path.substringAfterLast('.').lowercase() !in setOf("md", "markdown", "txt", "text", "json") ||
                    path.split('/').any { it.startsWith(".") || it == "__MACOSX" }) continue
                files[path] = e.size
            }
            val top = files.keys.map { it.substringBefore('/', "") }.distinct().singleOrNull()
            val root = top?.takeIf { it.endsWith("-main") || it.endsWith("-master") ||
                it.matches(Regex(".+-[a-fA-F0-9]{7,40}")) }.orEmpty()
            val prefix = if (root.isEmpty()) "" else "$root/"
            val sizes = files.mapKeys { it.key.removePrefix(prefix) }.toSortedMap()
            val index = LifeZipIndex(revision, root.substringBeforeLast('-'), sizes, count - sizes.size)
            ensureZip(selected.size <= 512 && sizes.keys.containsAll(selected), "请重新选择，单批最多 512 项")
            var total = 0L
            val content = selected.sorted().associateWith { path ->
                val e = checkNotNull(zip.getEntry(prefix + path))
                ensureZip(e.size > 0 && e.size <= 16L * 1024 * 1024 - total, "文件为空或选中内容超过 16 MiB")
                total += e.size
                val bytes = ByteArray(e.size.toInt())
                zip.getInputStream(e).use { src ->
                    var pos = 0
                    while (pos < bytes.size) {
                        val n = src.read(bytes, pos, bytes.size - pos)
                        ensureZip(n > 0, "文件不完整")
                        pos += n
                    }
                    ensureZip(src.read() == -1, "文件长度不符")
                }
                ensureZip(CRC32().apply { update(bytes) }.value == e.crc, "文件校验失败，请重新下载")
                bytes
            }
            consume(index, content)
        }
    } finally {
        temp.delete()
    }
}

/** A folder action fills only the remaining capacity. Never discard unrelated picks. */
internal fun LifeZipIndex.pickBatch(current: Set<String>, candidates: Collection<String>): Set<String> {
    val result = current.toMutableSet()
    var remaining = 16L * 1024 * 1024 - current.sumOf { sizes.getValue(it) }
    for (path in candidates) {
        if (result.size >= 512) break
        val bytes = sizes[path] ?: continue
        if (bytes in 1..remaining && result.add(path)) remaining -= bytes
    }
    return result
}
