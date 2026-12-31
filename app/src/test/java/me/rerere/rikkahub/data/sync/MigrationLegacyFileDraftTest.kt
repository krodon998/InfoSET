package me.rerere.rikkahub.data.sync

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.util.UUID

class MigrationLegacyFileDraftTest {
    @Test fun chunkFramingPreservesEmptyAndLargeFileBytesAndRejectsMutation() {
        val root = Files.createTempDirectory("file-draft-fixture").toFile()
        try {
            val empty = root.resolve("empty").apply { writeBytes(byteArrayOf()) }
            val large = root.resolve("large").apply { writeBytes(ByteArray(33 * 1024 * 1024 + 1) { (it % 251).toByte() }) }
            val files = listOf(empty, large).map {
                MigrationLegacyFileDraft.CapturedFile("upload", "目录/${it.name}", it,
                    it.length(), MigrationMailSealCodec.fileDigest(it))
            }
            MigrationLegacyFileDraft.verifyStaging(files)
            val generation = UUID.randomUUID().toString()
            val reconstructed = ByteArrayOutputStream()
            val groups = MigrationLegacyFileDraft.groups(files, generation)
            assertEquals(3, groups.size)
            for (group in groups) {
                val output = ByteArrayOutputStream()
                group(DataOutputStream(output))
                DataInputStream(output.toByteArray().inputStream()).use { input ->
                    assertEquals(MigrationLegacyFileDraft.FORMAT, input.readUTF())
                    assertEquals(generation, input.readUTF())
                    assertEquals("upload", input.readUTF())
                    val path = ByteArray(input.readInt()).also(input::readFully).decodeToString()
                    val known = files.single { it.relativePath == path }
                    assertEquals(known.sha256, input.readUTF())
                    assertEquals(known.bytes, input.readLong())
                    val offset = input.readLong()
                    val size = input.readLong()
                    if (size == 0L) assertEquals(0, offset)
                    else {
                        assertEquals(reconstructed.size().toLong(), offset)
                        reconstructed.write(ByteArray(size.toInt()).also(input::readFully))
                    }
                    assertEquals(-1, input.read())
                }
            }
            assertArrayEquals(large.readBytes(), reconstructed.toByteArray())
            large.appendBytes(byteArrayOf(0))
            assertTrue(runCatching { MigrationLegacyFileDraft.verifyStaging(files) }.isFailure)
        } finally { root.deleteRecursively() }
    }
}
