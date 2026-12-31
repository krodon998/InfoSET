package me.rerere.rikkahub.data.vault

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import me.rerere.ai.core.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class VaultWriteEngineTest {
    private val privateText = "synthetic-private-record"
    private val ref = UUID.randomUUID()
    private val args = buildJsonObject {
        put("kind", "journal")
        put("requestId", "fixture-1")
        put("use_authorized_record", false)
    }
    private val rows = mutableMapOf<UUID, StoredWrite>()
    private val ledger = object : WriteLedger {
        override fun lookup(id: UUID) = rows[id]
        override fun save(id: UUID, value: StoredWrite) {
            rows[id] = value
        }
    }
    private val engine = VaultWriteEngine(ledger)
    private val steps = mutableListOf<String>()

    private suspend fun write(
        input: JsonObject = args,
        pass: Int = 5,
        writer: VaultWriteEngine = engine,
        draft: suspend () -> String = { privateText },
        post: suspend () -> UUID = { ref },
    ): String = writer.submit(
        "actor",
        input,
        capable = {
            steps.add("capability")
            pass >= 1
        },
        routed = {
            steps.add("model")
            pass >= 2
        },
        approve = {
            steps.add("approval")
            pass >= 3
        },
        writable = {
            steps.add("vault")
            pass >= 4
        },
        generate = {
            steps.add("generate")
            draft()
        },
        append = { _, text ->
            assertEquals(privateText, text)
            steps.add("post")
            post()
        }
    )

    @Test
    fun gatesFailInOrderBeforePrivateGeneration() = runBlocking {
        assertEquals(VaultWriteError.INVALID_ARGUMENT.json(), write(JsonObject(emptyMap())))
        assertTrue(steps.isEmpty())
        val gates = listOf("capability", "model", "approval", "vault")
        listOf(
            VaultWriteError.CAPABILITY_MISSING,
            VaultWriteError.PRIVATE_MODEL_UNAVAILABLE,
            VaultWriteError.APPROVAL_REQUIRED,
            VaultWriteError.VAULT_LOCKED,
        ).forEachIndexed { index, error ->
            steps.clear()
            assertEquals(error.json(), write(pass = index))
            assertEquals(gates.take(index + 1), steps)
        }
        assertTrue(rows.isEmpty())
    }

    @Test
    fun missingKindCannotWriteOrReplayAPreviousJournalReceipt() = runBlocking {
        val original = write()
        assertEquals("written", Json.parseToJsonElement(original).jsonObject.field("status"))
        steps.clear()
        val before = rows.toMap()
        for (bad in listOf(JsonObject(args - "kind"), JsonObject(args + ("kind" to JsonNull)))) {
            assertEquals(VaultWriteError.INVALID_ARGUMENT.json(), write(input = bad))
        }
        assertTrue(steps.isEmpty())
        assertEquals(before, rows)
    }

    @Test
    fun journalConsentNeverCoversOtherCategoriesOrReading() {
        assertTrue(isJournalOnly(args))
        fun changed(key: String, value: JsonPrimitive) = JsonObject(args + (key to value))
        assertFalse(isJournalOnly(changed("kind", JsonPrimitive("intent"))))
        assertFalse(isJournalOnly(changed("kind", JsonPrimitive("handoff"))))
        assertFalse(isJournalOnly(changed("use_authorized_record", JsonPrimitive(true))))
        assertFalse(isJournalOnly(changed("body", JsonPrimitive(privateText))))
        assertFalse(isJournalOnly(changed("use_authorized_record", JsonPrimitive("false"))))
    }

    @Test
    fun concurrentAndRestartedRequestsReturnOneReceiptWithoutDraft() = runBlocking {
        val results = List(5) {
            async {
                write(draft = {
                    yield()
                    privateText
                })
            }
        }.awaitAll()
        assertEquals(1, results.distinct().size)
        assertEquals(results.first(), write(writer = VaultWriteEngine(ledger)))
        assertEquals(1, steps.count { it == "post" })
        assertEquals(1, steps.count { it == "generate" })
        val receipt = Json.parseToJsonElement(results.first()).jsonObject
        assertEquals(setOf("status", "ref", "time"), receipt.keys)
        assertEquals("written", receipt.getValue("status").jsonPrimitive.content)
        assertEquals(ref.toString(), receipt.getValue("ref").jsonPrimitive.content)
        assertFalse((rows.toString() + results).contains(privateText))
        val conflict = JsonObject(args + ("kind" to JsonPrimitive("intent")))
        assertEquals(VaultWriteError.REQUEST_CONFLICT.json(), write(input = conflict))
    }

    @Test
    fun uncertainPostIsNeverRepeatedOrExposed() = runBlocking {
        val expected = VaultWriteError.WRITE_UNCONFIRMED.json()
        assertEquals(expected, write(post = { error(privateText) }))
        assertEquals(expected, write(writer = VaultWriteEngine(ledger)))
        assertEquals(1, steps.count { it == "post" })
        assertFalse(rows.toString().contains(privateText))
    }

    @Test
    fun timeoutAndInterruptNeverStartTheNextStage() = runBlocking {
        assertEquals(
            VaultWriteError.TIMEOUT.json(),
            write(writer = VaultWriteEngine(ledger, 60), draft = { awaitCancellation() })
        )
        val started = CompletableDeferred<Unit>()
        val job = launch {
            write(draft = {
                started.complete(Unit)
                awaitCancellation()
            })
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(rows.isEmpty())
        assertFalse("post" in steps)
    }
}
