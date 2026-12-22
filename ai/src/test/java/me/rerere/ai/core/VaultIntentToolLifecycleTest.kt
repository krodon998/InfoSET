package me.rerere.ai.core

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class VaultIntentToolLifecycleTest {
    private val a = "11111111-0000-0000-0000-000000000000"
    private val b = "22222222-0000-0000-0000-000000000000"
    private val row = """{"ref":"$a","version":1,"state":"UNLINKED","intentState":"PENDING","priority":"HIGH","trigger":"NEXT_WAKE","archived":false,"createdAt":8,"canUndo":false}"""
    private fun obj(value: String) = Json.parseToJsonElement(value).jsonObject

    @Test fun onlyOrderedOpaquePagesWithNoFreeTextCanContinue() {
        val input = obj("""{"action":"list","limit":1}""")
        val output = """{"items":[$row],"total":2,"hasMore":true,"next":"$a"}"""
        assertEquals(obj(output), checkedIntentReceipt(input, output))
        for (invalid in listOf(
            output.replace("false", "\"false\""),
            output.replace("HIGH", "secret"),
            output.replace("\"version\"", "\"body\":\"hidden\",\"version\""),
            output.replace("\"version\"", "\"object_ref\":\"private journal\",\"version\""),
            output.replace("\"next\":\"$a\"", "\"next\":\"$b\""),
            output.replace("[$row]", "[$row,$row]"),
            output.replace("\"total\":2", "\"total\":0"),
            output.replace("\"total\":2", "\"total\":2,\"details\":\"secret\""),
        )) assertNull(checkedIntentReceipt(input, invalid))
        assertNull(checkedIntentReceipt(obj("""{"action":"list","after":"$a"}"""), output))
    }

    @Test fun eachBatchReplyBelongsToTheRequestedSlot() {
        val args = obj("""{"action":"batch","operation":"archive","items":[{"ref":"$a","version":1},{"ref":"$b","version":2}]}""")
        val error = """{"ref":"$b","code":"STALE_VERSION"}"""
        val reply = """{"items":[$row,$error]}"""
        assertEquals(obj(reply), checkedIntentReceipt(args, reply))
        assertNull(checkedIntentReceipt(args, """{"items":[$error,$row]}"""))
        assertNull(checkedIntentReceipt(args, reply.replace("STALE_VERSION", "private")))
        assertNull(checkedIntentReceipt(args, reply.replace("\"code\"", "\"body\":\"bad\",\"code\"")))
        assertFalse(validIntentArguments(obj(args.toString().replace(b, a))))
        assertFalse(validIntentArguments(obj(args.toString().replace("archive", "promote"))))
    }

    @Test fun explicitPublicTitleCannotBeEchoedByThePrivateChannel() {
        val args = obj("""{"action":"promote","ref":"$a","version":1,"publicTitle":"整理书单"}""")
        val result = """{"ref":"$a","version":2,"taskId":"new-task","state":"PENDING","completedSteps":0,"totalSteps":1}"""
        assertEquals(obj(result), checkedIntentReceipt(args, result))
        assertNull(checkedIntentReceipt(args, result.replace("\"state\"", "\"publicTitle\":\"整理书单\",\"state\"")))
        assertFalse(validIntentArguments(obj(args.toString().replace("publicTitle", "title"))))
    }
}
