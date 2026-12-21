package me.rerere.rikkahub.data.vault

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID
import javax.crypto.KeyGenerator
import org.junit.*
import org.junit.Assert.*

class JournalMoveTest {
    private val dir = Files.createTempDirectory("private").toFile()
    private fun newStore(name: String) = LocalJournal(dir.resolve(name), KeyGenerator.getInstance("AES").generateKey())
    @After fun cleanup() { dir.deleteRecursively() }

    @Test fun batchesAndResume() = runBlocking {
        for (n in listOf(1, 10, 105)) {
            val store = newStore("actor$n")
            val manifest = journalHash("fake$n")
            val rows = (0 until n).map { i -> buildJsonObject {
                put("id", UUID.randomUUID().toString())
                put("source_tag", "AIRE-HOF-$i")
                put("createdAt", 123L)
                put("category","test")
                put("title","private")
                put("body","entry$i")
                put("digest",journalHash("entry$i"))
            } }
            suspend fun run(stop: Int) = receiveLegacy(store,manifest,n,{ offset ->
                buildJsonObject {
                    put("manifest",manifest)
                    put("offset",offset)
                    put("count",n)
                    put("rows",JsonArray(rows.drop(offset).take(4)))
                }
            }) { check(it != stop) }
            assertTrue(runCatching { run(1) }.isFailure)
            run(-1)
            run(-1)
            assertEquals(n,store.ids(n+1).size)
            rows.forEach { assertEquals(verifiedJournal(it,true),store.load(UUID.fromString(it.field("id")))) }
            assertTrue(runCatching { verifiedJournal(JsonObject(rows.first()+("body" to JsonPrimitive("wrong"))),true) }.isFailure)
        }
    }

    @Test fun packCrossDevice() {
        val journal = newStore("old")
        val id = journal.append(UUID.randomUUID(),"JRN","private-marker")
        val out = ByteArrayOutputStream()
        val pass = "码头的星光/secret/pass".toCharArray()
        JournalPack.write(journal,pass,out)
        val bytes = out.toByteArray()
        assertFalse(bytes.decodeToString().contains("private-marker"))
        val target = newStore("new")
        assertTrue(runCatching { JournalPack.restore(target, "wrong-password".toCharArray(),bytes.inputStream()) }.isFailure)
        assertTrue(target.ids(10).isEmpty())
        assertEquals(1, JournalPack.restore(target,pass,bytes.inputStream()))
        assertEquals(journal.load(id),target.load(id))
        bytes[42] = bytes[42].inc()
        assertTrue(runCatching { JournalPack.restore(target,pass,bytes.inputStream()) }.isFailure)
    }
}
