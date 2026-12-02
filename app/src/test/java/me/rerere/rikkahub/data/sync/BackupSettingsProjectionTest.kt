package me.rerere.rikkahub.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSettingsProjectionTest {
    @Test fun credentialsDoNotTravelWithConnectionDefinitions() {
        val settings = Json.parseToJsonElement("""
            {
                "providers": [
                    {
                        "id": "id-1", "name": "My model service", "apiKey": "fixture-api",
                        "privateKey": "fixture-private-key", "credential": {"accessToken": "fixture-token"},
                        "baseUrl": "https://person:fixture-basic@example.com/v1?api_key=fixture-query&region=west",
                        "models": [{"id": "model-1", "customHeaders": [{"name": "X-Internal", "value": "fixture-header"}]}],
                        "quotaQuery": {"method": "POST", "body": "fixture-body"}
                    }
                ],
                "mcpServers": [{"commonOptions": {
                    "oauth": {"enabled": true, "clientSecret": "fixture-client", "refreshToken": "fixture-refresh"},
                    "headers": [{"first":"Authorization","second":"fixture-mcp-header"}],
                    "tools": [{"name":"my-tool","inputSchema":{"properties":{"apiKey":{"type":"string"}}}}]
                }}],
                "webServerAccessPassword": "fixture-server",
                "webServerEnabled": true,
                "networkSetting": {"proxyPassword": "fixture-proxy"},
                "s3Config": {"bucket":"my-bucket","secretAccessKey":"fixture-s3"},
                "assistants": [{"name":"my-assistant","customBodies":[{"key":"api_key","value":"fixture-body-key"}]}]
            }
        """.trimIndent()).jsonObject
        val portable = BackupSettingsProjection.export(settings)
        assertFalse(portable.toString().contains("fixture-"))
        assertEquals(portable, BackupSettingsProjection.export(portable))
        val provider = portable.getValue("providers").jsonArray.single().jsonObject
        assertEquals("\"https://example.com/v1?region=west\"", provider.getValue("baseUrl").toString())
        assertTrue(provider.toString().contains("model-1"))
        assertTrue(portable.getValue("mcpServers").toString().contains("apiKey"))
        assertEquals("false", portable.getValue("webServerEnabled").toString())
        assertTrue(settings.toString().contains("fixture-private-key"))
    }
}
