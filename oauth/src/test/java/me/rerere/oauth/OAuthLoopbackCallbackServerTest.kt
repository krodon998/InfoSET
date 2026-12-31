package me.rerere.oauth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class OAuthLoopbackCallbackServerTest {
    private val httpClient = OkHttpClient()

    @Test
    fun `callback is delivered only to matching state`() = runBlocking {
        val server = OAuthLoopbackCallbackServer()
        val session = server.openSession("expected-state")
        try {
            assertTrue(session.redirectUri.startsWith("http://localhost:"))
            execute("${session.redirectUri}?code=wrong-code&state=wrong-state").use { response ->
                assertEquals(400, response.code)
            }

            val callbackAndClose = async(Dispatchers.IO) {
                session.awaitCallback(2.seconds).also { session.close() }
            }
            withContext(Dispatchers.IO) {
                execute(
                    "${session.redirectUri}?code=auth-code&state=expected-state" +
                        "&client_id=oaiapp_123&scope=openid%20offline_access"
                ).use { response ->
                    assertEquals(200, response.code)
                    val html = response.body.string()
                    assertTrue(html.contains("<title>Authorization complete · InfoSET</title>"))
                    assertTrue(html.contains("return to InfoSET"))
                    assertFalse(html.contains("RikkaHub"))
                }
            }

            val callback = callbackAndClose.await()
            assertEquals("auth-code", callback?.code)
            assertEquals("expected-state", callback?.state)
            assertEquals("oaiapp_123", callback?.clientId)
            assertEquals("openid offline_access", callback?.scope)
            assertFalse(callback?.error != null)
        } finally {
            session.close()
        }
    }

    @Test
    fun vaultReturnPageNeverEchoesTheGrantAndRejectsReplay() = runBlocking {
        val server = OAuthLoopbackCallbackServer(redirectHost = "127.0.0.1", showVaultReturn = true)
        val session = server.openSession("fixture-state")
        val url = session.redirectUri + "?code=fixture-code&state=fixture-state"
        try {
            execute(url).use {
                assertEquals(200, it.code)
                val html = it.body.string()
                assertTrue(html.contains("已收到授权回应"))
                assertFalse(html.contains("fixture-code"))
                assertFalse(html.contains("fixture-state"))
                assertEquals("no-referrer", it.header("Referrer-Policy"))
            }
            execute(url).use { assertEquals(409, it.code) }
            assertEquals("fixture-code", session.awaitCallback(2.seconds)?.code)
        } finally {
            session.close()
        }
    }

    private fun execute(url: String) = httpClient.newCall(
        Request.Builder()
            .url(url)
            .build()
    ).execute()
}
