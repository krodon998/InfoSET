package me.rerere.rikkahub.data.sync

import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.encodeMessageNodePayload
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.UUID

class MigrationWorkspaceDraftTest {
    private fun identify(file: File): MigrationWorkspaceDraft.Stamp {
        val attr = Files.readAttributes(file.toPath(), "unix:dev,ino,nlink,mode,lastModifiedTime", NOFOLLOW_LINKS)
        return MigrationWorkspaceDraft.Stamp((attr.getValue("dev") as Number).toLong(), (attr.getValue("ino") as Number).toLong(),
            (attr.getValue("nlink") as Number).toLong(), (attr.getValue("mode") as Number).toInt(),
            Files.getLastModifiedTime(file.toPath(), NOFOLLOW_LINKS).toMillis())
    }

    @Test fun nestedDuplicateNamesAndEmptyDirectoriesKeepDistinctPathsButLinksNeverCross() {
        val base = Files.createTempDirectory("workspace-draft").toFile()
        val external = Files.createTempDirectory("unapproved").toFile()
        try {
            val root = File(base, "workspaces/stable-id/files").apply { mkdirs() }
            File(root, "a/empty").mkdirs(); File(root, "b").mkdirs()
            File(root, "a/same.txt").writeText("first"); File(root, "b/same.txt").writeText("second")
            File(external, "secret").writeText("outside")
            Files.createSymbolicLink(File(root,"escape").toPath(), external.toPath())
            Files.createLink(File(root, "alias.txt").toPath(), File(root,"a/same.txt").toPath())
            val mount = File(root, "mounted").apply { mkdirs(); File(this,"secret").writeText("mounted") }
            val actual = MigrationWorkspaceDraft.inventory(root, base, setOf(mount.toPath()), ::identify)
            assertEquals(setOf("a","a/empty","b","b/same.txt"), actual.entries.map { it.path }.toSet())
            assertTrue(actual.blockers.any { it.subject == "escape" && it.code == "ALIAS_OR_MOUNT" })
            assertTrue(actual.blockers.any { it.subject == "mounted" && it.code == "ALIAS_OR_MOUNT" })
            assertEquals(2, actual.blockers.count { it.code == "SPECIAL_OR_HARDLINK" })
            assertFalse(MigrationWorkspaceDraft.validRoot("..")); assertFalse(MigrationWorkspaceDraft.validRelative("a/../secret"))
            assertTrue(MigrationWorkspaceDraft.inventory(File(root,"missing"), base, emptySet(), ::identify).blockers.any { it.code == "MISSING_ROOT" })
            val denied = MigrationWorkspaceDraft.inventory(root, base, emptySet()) { f ->
                if (f.name == "b") throw SecurityException("denied") else identify(f)
            }
            assertTrue(denied.blockers.any { it.code == "FILE_IDENTITY_UNAVAILABLE" && it.subject == "b" })
        } finally { base.deleteRecursively(); external.deleteRecursively() }
    }

    @Test fun mountTableIncludesSameDeviceBindAndDecodesSpace() {
        val p = MigrationWorkspaceDraft.mountPaths(sequenceOf("14 1 8:1 /sub /root/a\\040b rw - ext4 /dev/sda rw"))
        assertEquals(setOf(File("/root/a b").toPath()), p)
        assertTrue(runCatching { MigrationWorkspaceDraft.mountPaths(emptySequence()) }.isFailure)
    }

    @Test fun exactWriterReferenceNotSpoofedChatTextAndPreviewMismatchFailsClosed() {
        val name = "${UUID.randomUUID()}.txt"
        val preview = "unique private result"
        val marker = "[Tool output truncated: 40000 characters total]\nFull output saved to: /tool_outputs/$name\nUse shell to read: `cat /tool_outputs/$name`\nUse shell to search: `grep \"pattern\" /tool_outputs/$name`\n\n$preview"
        val output = buildJsonObject { put("type", "text"); put("text", marker) }
        val msgs = buildJsonArray { add(buildJsonObject {
            put("id", "message"); putJsonArray("parts") {
                add(output); add(buildJsonObject { put("type", "tool"); put("toolCallId", "call"); putJsonArray("output") { add(output) } })
                add(buildJsonObject { put("type", "server_tool"); put("toolCallId", "remote"); putJsonArray("output") { add(output) } })
            }
        }) }
        val refs = MigrationWorkspaceDraft.scanReferences(msgs.toString(), "conversation", "assistant", "node")
        assertEquals(1, refs.size); assertEquals(name, refs.single().filename); assertEquals(1, refs.single().part)
        val file = Files.createTempFile("preview", ".txt").toFile()
        try { file.writeText(preview + " more"); assertTrue(MigrationWorkspaceDraft.previewMatches(file, refs.single())); file.writeText("changed"); assertFalse(MigrationWorkspaceDraft.previewMatches(file, refs.single())); assertFalse(MigrationWorkspaceDraft.previewMatches(File(file.parentFile,"nonexistent"), refs.single())) }
        finally { file.delete() }
        assertFalse(MigrationWorkspaceDraft.validOutput("../$name"))
    }

    @Test fun realPersistedNodeEnvelopePreservesReferencesAcrossMessageAlternatives() {
        val name = "${UUID.randomUUID()}.txt"
        val marker = "[Tool output truncated: 40000 characters total]\nFull output saved to: /tool_outputs/$name\nUse shell to read: `cat /tool_outputs/$name`\nUse shell to search: `grep \"pattern\" /tool_outputs/$name`\n\nactual persisted preview"
        val first = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text(marker)))
        val second = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Tool(
            toolCallId = "actual-call", toolName = "shell", input = "{}", output = listOf(UIMessagePart.Text(marker)),
        )))
        val persisted = encodeMessageNodePayload(listOf(first, second), emptyList())
        assertTrue(Json.parseToJsonElement(persisted) is JsonObject)
        val references = MigrationWorkspaceDraft.scanReferences(persisted, "conversation", "assistant", "node")
        assertEquals(1, references.size)
        assertEquals(name, references.single().filename)
        assertEquals(second.id.toString(), references.single().message)
        assertEquals("actual-call", references.single().call)
        assertTrue(runCatching { MigrationWorkspaceDraft.scanReferences("{\"messages\":{},\"reactions\":[]}", "c", "a", "n") }.isFailure)
    }

    @Test fun protectedPayloadSealedAndStagedMutationRejected() {
        val dir = Files.createTempDirectory("workspace-sealed").toFile()
        try {
            val secret = "unique private workspace output that must never enter normal backup"
            val file = File(dir,"stage").apply { writeText(secret) }
            val entry = MigrationWorkspaceDraft.Entry(MigrationWorkspaceDraft.Domain.TOOL_OUTPUTS, null,
                "${UUID.randomUUID()}.txt", false, identify(file), null, file, file.length(),
                MigrationMailSealCodec.fileDigest(file), "OPAQUE_QUARANTINE_NO_RUNTIME_GRANT")
            val captured = MigrationWorkspaceDraft.Captured(emptyList(),listOf(entry),emptyList(),listOf(MigrationWorkspaceDraft.Problem("OUTPUT_AUTHORITY_UNPROVEN",entry.path)))
            val recipient = KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair()
            val signer = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val binding = MigrationMailSealCodec.Binding("old.app", "new.app", ByteArray(32), MigrationMailSealCodec.digest(recipient.public.encoded), MigrationMailSealCodec.digest(signer.public.encoded))
            val generation = UUID.randomUUID().toString()
            val archive = File(dir,"sealed")
            MigrationWorkspaceDraft.verifyStaging(captured)
            MigrationMailSealCodec.write(archive,binding,recipient.public,signer,MigrationWorkspaceDraft.groups(captured,generation))
            val raw = archive.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(raw.contains(secret)); assertFalse(raw.contains(entry.path)); assertFalse(raw.contains("OUTPUT_AUTHORITY_UNPROVEN"))
            file.writeText(secret.reversed())
            assertTrue(runCatching { MigrationWorkspaceDraft.verifyStaging(captured) }.isFailure)
            val bad = File(dir,"bad")
            assertTrue(runCatching { MigrationMailSealCodec.write(bad,binding,recipient.public,signer,MigrationWorkspaceDraft.groups(captured,generation)) }.isFailure)
            assertFalse(bad.exists())
        } finally { dir.deleteRecursively() }
    }
}
