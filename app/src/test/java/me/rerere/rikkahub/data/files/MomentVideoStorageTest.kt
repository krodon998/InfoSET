package me.rerere.rikkahub.data.files

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MomentVideoStorageTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun boundsTypeAndInterruptedCopyCleanThePrivateStage() {
        val header = byteArrayOf(0, 0, 0, 16) + "ftypisom".toByteArray() + ByteArray(4)
        val stage = File(temp.root, "import.part")
        MomentVideoStorage.stage(header.inputStream(), stage, header.size.toLong())
        assertArrayEquals(header, stage.readBytes())
        for (invalid in listOf(header + 1.toByte(), header.copyOf(3), ByteArray(16))) {
            assertTrue(runCatching { MomentVideoStorage.stage(invalid.inputStream(), stage, 16) }.isFailure)
            assertFalse(stage.exists())
        }
        val interrupted = object : InputStream() {
            override fun read(): Int = throw IOException("synthetic interrupted source")
        }
        assertTrue(runCatching { MomentVideoStorage.stage(interrupted, stage) }.isFailure)
        assertFalse(stage.exists())
    }

    @Test fun collectionRequiresItsOwnCanonicalUuidPath() {
        val name = "00000000-0000-0000-0000-000000000001.mp4"
        val path = "moment_videos/$name"
        val directory = temp.newFolder("moment_videos")
        assertTrue(MomentVideoStorage.owns(temp.root, path))
        for (other in listOf("moment_images/$name", "../$path", "content://provider/$name", "moment_videos/a.mp4")) {
            assertFalse(MomentVideoStorage.owns(temp.root, other))
        }
        val row = me.rerere.rikkahub.data.db.entity.ManagedFileEntity(
            folder = "moment_videos", relativePath = path, displayName = "synthetic",
            mimeType = "video/mp4", sizeBytes = 2, createdAt = 0, updatedAt = 0,
        )
        assertNull(MomentVideoStorage.readable(temp.root, row))
        val asset = File(directory, name)
        asset.writeBytes(byteArrayOf(1, 2))
        assertEquals(asset, MomentVideoStorage.readable(temp.root, row))
        assertNull(MomentVideoStorage.readable(temp.root, row.copy(folder = "upload")))
        assertNull(MomentVideoStorage.readable(temp.root, row.copy(mimeType = "image/png")))
        assertNull(MomentVideoStorage.readable(temp.root, row.copy(sizeBytes = 4)))
        assertTrue(asset.delete())
        Files.createSymbolicLink(File(directory, name).toPath(), temp.newFile("outside").toPath())
        assertFalse(MomentVideoStorage.owns(temp.root, path))
    }
}
