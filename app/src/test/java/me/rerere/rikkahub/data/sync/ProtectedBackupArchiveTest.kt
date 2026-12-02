package me.rerere.rikkahub.data.sync

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import net.lingala.zip4j.ZipFile as EncryptedZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProtectedBackupArchiveTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun portableCodeProtectsEveryPayloadAndRejectsWrongKeyBeforeReading() {
        val code = BackupRecoveryCode.generate()
        assertTrue(BackupRecoveryCode.valid(code))
        val typo = code.dropLast(1) + if (code.last() == 'A') "B" else "A"
        assertFalse(BackupRecoveryCode.valid(typo))
        val archive = File(temporary.root, "backup.zip")
        ZipOutputStream(ProtectedBackupArchive.output(archive, code)).use { zip ->
            zip.putNextEntry(ZipEntry("private-synthetic-letter"))
            zip.write("synthetic unopened letter".toByteArray())
            zip.closeEntry()
        }
        EncryptedZipFile(archive).use { outer ->
            assertTrue(outer.fileHeaders.single().isEncrypted)
            assertFalse(outer.fileHeaders.any { it.fileName.contains("letter") })
        }
        val otherDevice = temporary.newFolder()
        assertThrows(Exception::class.java) {
            ProtectedBackupArchive.read(archive, otherDevice, BackupRecoveryCode::generate) {
                fail("Wrong recovery code exposed the archive")
            }
        }
        assertTrue(otherDevice.listFiles()!!.isEmpty())
        val actual = ProtectedBackupArchive.read(archive, otherDevice, { code }) { zip ->
            zip.getInputStream(zip.getEntry("private-synthetic-letter")).bufferedReader().use { it.readText() }
        }
        assertEquals("synthetic unopened letter", actual)
        assertTrue(otherDevice.listFiles()!!.isEmpty())
    }
}
