package me.rerere.rikkahub.data.repository

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LifeZipTest {
    @get:Rule val cache = TemporaryFolder()

    private fun zip(vararg paths: String, payload: ByteArray = "# 合成\n原文".toByteArray()) =
        ByteArrayOutputStream().also { stream ->
            ZipOutputStream(stream).use { zip ->
                paths.forEach {
                    zip.putNextEntry(ZipEntry(it))
                    zip.write(payload)
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    private fun read(bytes: ByteArray, expected: String? = null, vararg paths: String) =
        readLifeZip(cache.root, bytes.inputStream(), expected, paths.toSet()) { index, data -> index to data }


    @Test fun folderPicksAreBoundedAndContinueWithoutRepeatingTheFirstBatch() {
        val files = Array(615) { "信件/卷$it/同名.md" }
        val index = read(zip(*files, "信件外/同名.md")).first
        val folder = index.sizes.keys.filter { it.startsWith("信件/") }
        val first = index.pickBatch(setOf("信件外/同名.md"), folder)
        assertEquals(512, first.size)
        assertTrue("信件外/同名.md" in first)
        val next = index.pickBatch(emptySet(), folder - first)
        assertEquals(104, next.size)
        assertTrue(next.intersect(first).isEmpty())
        assertEquals(index.sizes.keys, first + next)
    }

    @Test fun picksSkipEmptyAndOversizeFilesAndCountExistingSelectionOnlyOnce() {
        val index = LifeZipIndex("rev", "", linkedMapOf(
            "a" to 8L, "empty" to 0L, "large" to 16777210L, "b" to 16777208L, "c" to 1L
        ), 0)
        assertEquals(setOf("a", "b"), index.pickBatch(setOf("a"), index.sizes.keys))
    }

    @Test fun githubRootAndExactSelection() {
        val bytes = zip("Fixture-main/卷/第十二章.md", "Fixture-main/纸条/a.txt",
            "Fixture-main/头像.jpg", "Fixture-main/.github/meta.json")
        val (index, empty) = read(bytes)
        assertTrue(empty.isEmpty())
        assertEquals(2, index.skipped)
        assertEquals("zip:Fixture", index.binding)
        assertEquals(64, index.revision.length)
        val path = "卷/第十二章.md"
        val result = read(bytes, index.revision, path)
        assertEquals(index, result.first)
        assertEquals(setOf(path), result.second.keys)
        assertEquals("# 合成\n原文", result.second.getValue(path).decodeToString())
        assertTrue(cache.root.list()!!.isEmpty())
    }

    @Test fun manyIdenticalLeafNamesAreIndependentAndWholeSelectionFits() {
        val paths = Array(431) { "2027/分组$it/礼物.md" }
        val bytes = zip(*paths)
        assertEquals(431, read(bytes, null, *paths).second.size)
    }

    @Test fun comparisonLimitIsEnforcedBeforeReadingAnOversizedPassage() {
        val text = "同一篇完整旧文只能在预算允许时参与重叠比对".toByteArray()
        val index = ZipOverlap(mapOf("新版.md" to text), previousBytesLeft = text.size.toLong())
        assertTrue(index.compare("刚好.md", text))
        assertFalse(index.limited)
        assertFalse(index.compare("超限.md", text))
        assertTrue(index.limited)
        assertEquals(setOf("刚好.md"), index.matches("新版.md"))
    }

    @Test fun mergedEditedAndSplitMarkdownOnlySuggestPriorSources() {
        val a = "合成甲段保留足够长的独立文字以便再次识别。"
        val b = "另一份完全不同的合成文档也有一段完整内容。"
        val common = "# 重复标题不应成为合并文档的判断条件\n"
        val incoming = ZipOverlap(mapOf(
            "合集.md" to (common + a + b + "\n新增内容").toByteArray(),
            "拆分.md" to ("**" + a.replace("保留", "保 留") + "**").toByteArray(),
            "其他.md" to (common + "短语").toByteArray(),
        ))
        incoming.compare("旧甲", (common + a).toByteArray())
        incoming.compare("旧乙", b.toByteArray())
        assertEquals(setOf("旧甲", "旧乙"), incoming.matches("合集.md"))
        assertEquals(setOf("旧甲"), incoming.matches("拆分.md"))
        assertTrue(incoming.matches("其他.md").isEmpty())
    }

    @Test fun ordinaryFolderStaysAndReplacedSourceIsRejected() {
        val a = zip("作品/a.md")
        val index = read(a).first
        assertEquals("作品/a.md", index.sizes.keys.single())
        assertThrows(LifeZipIssue::class.java) { read(zip("作品/b.md"), index.revision) }
        assertThrows(LifeZipIssue::class.java) { read(a, index.revision, "a.md") }
    }

    @Test fun maliciousNamesAndAmbiguousDuplicatesFailEvenWhenUnselected() {
        for (path in listOf("../a.md", "/file", "a//b", "a\\b.txt", "C:/a.md", "A.md", "x/\u202efile")) {
            assertThrows(LifeZipIssue::class.java) { read(zip("a.md", path)) }
        }
        assertTrue(cache.root.list()!!.isEmpty())
    }

    @Test fun truncatedArchiveLargePayloadAndTooManyMembersFail() {
        val bytes = zip("x.txt")
        assertThrows(Exception::class.java) { read(bytes.copyOf(bytes.size - 22)) }
        assertThrows(LifeZipIssue::class.java) {
            read(zip("x.txt", payload = ByteArray(16 * 1024 * 1024 + 1)), null, "x.txt")
        }
        val paths = Array(513) { "$it.txt" }
        assertThrows(LifeZipIssue::class.java) { read(zip(*paths), null, *paths) }
        assertTrue(cache.root.list()!!.isEmpty())
    }

    @Test fun centralDirectoryCrcIsCheckedBeforeReturningAnyPayload() {
        val bytes = zip("x.txt")
        val central = (0..bytes.size - 4).first {
            bytes[it] == 80.toByte() && bytes[it + 1] == 75.toByte() &&
                bytes[it + 2] == 1.toByte() && bytes[it + 3] == 2.toByte()
        }
        bytes[central + 16] = (bytes[central + 16].toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { read(bytes, null, "x.txt") }
        assertTrue(cache.root.list()!!.isEmpty())
    }
}
