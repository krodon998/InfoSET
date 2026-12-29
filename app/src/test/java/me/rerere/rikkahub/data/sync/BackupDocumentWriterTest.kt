package me.rerere.rikkahub.data.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class BackupDocumentWriterTest {
    @Test fun exactReadBackRequired() = runBlocking {
        val sample = ByteArray(3 * 1024 * 1024 + 11) { (it % 251).toByte() }
        val source = Files.createTempFile("backup-verify", ".bin").toFile()
        try {
            source.writeBytes(sample)
            val destination = ByteArrayOutputStream()
            BackupDocumentWriter.writeVerified(source, { destination }, { destination.toByteArray().inputStream() })
            assertArrayEquals(sample, destination.toByteArray())
            assertTrue(runCatching {
                BackupDocumentWriter.writeVerified(source, { null }, { sample.inputStream() })
            }.isFailure)
            assertTrue(runCatching {
                BackupDocumentWriter.writeVerified(source, { ByteArrayOutputStream() }, { null })
            }.isFailure)
            assertTrue(runCatching {
                BackupDocumentWriter.writeVerified(source, { ByteArrayOutputStream() }, { sample.copyOf(sample.size - 1).inputStream() })
            }.isFailure)
            assertTrue(runCatching {
                BackupDocumentWriter.writeVerified(source, { ByteArrayOutputStream() }, {
                    sample.copyOf().apply { this[lastIndex] = 0 }.inputStream()
                })
            }.isFailure)
        } finally {
            source.delete()
        }
    }
}
