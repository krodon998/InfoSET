package me.rerere.rikkahub.data.vault

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class VaultFormTest {
    private val ref = UUID.randomUUID()
    private val url = "http://127.0.0.1:43421/cb"
    private fun form(scope: String = "read", id: UUID? = ref) =
        VaultForm("client", url, scope, "endpoint", "s", "challenge", id)

    @Test fun singleRecordIsBoundBeforeAndAfterExchange() {
        for (scope in listOf("read", "delete", "organize")) {
            val f = form(scope)
            val fields = f.fields(true, "a&b")
            assertEquals(ref.toString(), fields["entry_tag"])
            assertEquals("a&b", fields["vault_token"])
            assertEquals("S256", fields["code_challenge_method"])
            assertEquals(url, fields["redirect_uri"])
            assertFalse(fields.containsKey("code_verifier"))
            assertTrue(f.accepts(ref.toString()))
            assertFalse(f.accepts(UUID.randomUUID().toString()))
            assertTrue(runCatching { form(scope, null) }.isFailure)
        }
    }

    @Test fun noTagForListAndAppendAndNoSecretForDenial() {
        for (scope in listOf("list", "archive")) {
            val f = form(scope, null)
            assertFalse(f.fields(true, "fixture").containsKey("entry_tag"))
            assertEquals("", f.fields(false, "fixture")["vault_token"])
            assertEquals("deny", f.fields(false, "")["decision"])
            assertTrue(runCatching { f.fields(true, "") }.isFailure)
        }
    }

    @Test fun onlyOne303CanLeadToExchange() {
        val valid = "$url?state=s&code=once&iss=native"
        fun parse(status: Int, vararg locations: String) =
            form().authorizationCode(status, locations.toList(), "native")
        assertEquals("once", parse(303, valid))
        assertTrue(runCatching { parse(302, valid) }.isFailure)
        assertTrue(runCatching { parse(303) }.isFailure)
        assertTrue(runCatching { parse(303, valid, valid) }.isFailure)
        assertTrue(runCatching { parse(303, valid + "&iss=another") }.isFailure)
        assertTrue(runCatching { parse(303, valid.replace("native", "another")) }.isFailure)
        assertTrue(runCatching { parse(303, valid.replace("once", "%00")) }.isFailure)
        assertTrue(form("archive", null).accepts(null))
        assertFalse(form("list", null).accepts(ref.toString()))
    }

    @Test fun nativeAuthorizationResponseMustMatchStateAndIssuer() {
        val f = form()
        assertEquals("once", f.nativeAuthorizationCode("s", "native", "once", "native"))
        assertTrue(runCatching { f.nativeAuthorizationCode("wrong", "native", "once", "native") }.isFailure)
        assertTrue(runCatching { f.nativeAuthorizationCode("s", "other", "once", "native") }.isFailure)
        assertTrue(runCatching { f.nativeAuthorizationCode("s", "native", " ", "native") }.isFailure)
        assertTrue(runCatching { f.nativeAuthorizationCode("s", "native", "\u0000", "native") }.isFailure)
    }

    @Test fun callbackMustBeExactAndUnambiguous() {
        assertEquals("a+b", form().code("$url?state=s&code=a%2Bb"))
        for (bad in listOf("https://example.org/?state=s&code=c", "$url/x?state=s&code=c",
            "$url?code=c", "$url?state=x&code=c", "$url?state=s&state=s&code=c",
            "$url?state=s&code=x&%63ode=c", "$url?state=s&code=c#bad",
            "$url?state=s&code=%20", "$url?state=s", "$url?state=s&code=c&%73tate=s",
            "$url.evil?state=s&code=c", "$url?state=s&code=c&error=access_denied", "$url?state=s&code=")) {
            assertTrue(runCatching { form().code(bad) }.isFailure)
        }
    }
}
