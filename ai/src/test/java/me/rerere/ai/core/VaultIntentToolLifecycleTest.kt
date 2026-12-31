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

    @Test fun handoffsAreSeparateAndExposeNoFreeText() {
        val item = """{"ref":"$a","kind":"handoff","version":2,"createdAt":9,"archived":true}"""
        val output = """{"items":[$item],"total":1,"hasMore":false}"""
        val list = obj("""{"action":"handoff_list","archived":true}""")
        val write = obj("""{"action":"handoff_archive","ref":"$a","version":1}""")
        assertEquals(obj(output), checkedIntentReceipt(list, output))
        assertEquals(obj(item), checkedIntentReceipt(write, item))
        assertNull(checkedIntentReceipt(write, item.replace(a, b)))
        assertNull(checkedIntentReceipt(write, item.replace("true", "false")))
        assertNull(checkedIntentReceipt(list, output.replace("handoff","intent")))
        assertNull(checkedIntentReceipt(list, output.replace("true","false")))
        assertNull(checkedIntentReceipt(list, output.replace("ref", """title":"secret","ref""")))
        assertFalse(validIntentArguments(obj("""{"action":"handoff_archive","ref":"$a"}""")))
        assertFalse(validIntentArguments(obj("""{"action":"handoff_list","linked":true}""")))
    }

    @Test fun privateReviewIsBoundToTheExactSourceAndCannotEchoGeneratedWork() {
        val single = obj("""{"action":"work","ref":"$a","version":1}""")
        val item = """{"ref":"$a","version":2,"kind":"intent","nextAction":"CONTINUE","suggestedPriority":"HIGH","receipt":"$b"}"""
        assertNotNull(checkedIntentReceipt(single, item))
        for (invalid in listOf(item.replace(a, b), item.replace(":2", ":1"), item.replace("CONTINUE", "private"),
            item.replace("receipt", "privateWork"), item.replace("HIGH", "private body"))) {
            assertNull(checkedIntentReceipt(single, invalid))
        }
        assertNotNull(checkedIntentReceipt(single, """{"code":"PRIVATE_MODEL_REQUIRED"}"""))
        assertNull(checkedIntentReceipt(single, """{"code":"PRIVATE_MODEL_REQUIRED","reason":"private body"}"""))
        assertFalse(validIntentArguments(obj("""{"action":"work","ref":"$a"}""")))
        assertFalse(validIntentArguments(obj("""{"action":"review","text":"private"}""")))
        val handoff = obj("""{"action":"handoff_work","ref":"$a","version":1}""")
        val linked = """{"ref":"$a","kind":"handoff","version":1,"nextAction":"CONTINUE","suggestedPriority":"HIGH","intentRef":"$b","intentVersion":1}"""
        assertNotNull(checkedIntentReceipt(handoff, linked))
        val page = obj("""{"action":"handoff_review","limit":1}""")
        val row = linked.substringBefore(",\"intentRef\"") + "}"
        val result = """{"items":[$row],"total":2,"hasMore":true,"next":"$a"}"""
        assertNotNull(checkedIntentReceipt(page, result))
        assertNull(checkedIntentReceipt(page, result.replace("nextAction", "body")))
        assertNull(checkedIntentReceipt(page, result.replace("total", "private")))
    }
}
