package me.rerere.rikkahub.data.ai.mcp

import me.rerere.rikkahub.data.ai.account.GitHubAuth
import me.rerere.rikkahub.data.datastore.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubMcpConfigTest {
    @Test
    fun legacyDisplayNameMigratesWithoutChangingServerIdentityOrOtherConnections() {
        val original = Settings().withOfficialGitHubMcp(enabled = true)
        val github = original.mcpServers.single()
        val legacy = github.clone(commonOptions = github.commonOptions.copy(name = "GitHub · Daddy"))
        val other = McpServerConfig.StreamableHTTPServer(
            commonOptions = McpCommonOptions(name = "GitHubDaddy"), url = "https://example.test/mcp",
        )
        val migrated = original.copy(mcpServers = listOf(other, legacy)).normalizeOfficialGitHubName()
        val updated = migrated.mcpServers.single(McpServerConfig::isOfficialGitHubMcp)
        assertEquals("GitHubDaddy2", updated.commonOptions.name)
        assertEquals(legacy.id, updated.id)
        assertEquals(original.assistants, migrated.assistants)
        assertEquals(other, migrated.mcpServers.first())
        assertEquals(migrated, migrated.normalizeOfficialGitHubName())
        val renamed = github.clone(commonOptions = github.commonOptions.copy(name = "GitHub"))
        val custom = original.copy(mcpServers = listOf(renamed))
        assertEquals(custom, custom.normalizeOfficialGitHubName())
    }

    @Test
    fun `official github mcp keeps credentials out of settings`() {
        val unsafe = McpServerConfig.StreamableHTTPServer(
            commonOptions = McpCommonOptions(
                name = "github",
                headers = listOf("Authorization" to "Bearer leaked", "X-Test" to "safe"),
                oauth = McpOAuthState(enabled = true, accessToken = "leaked", refreshToken = "leaked-too"),
            ),
            url = GitHubAuth.MCP_ENDPOINT,
        )
        val settings = Settings().copy(mcpServers = listOf(unsafe))

        val updated = settings.withOfficialGitHubMcp(enabled = true)
        val github = updated.mcpServers.single()

        assertTrue(github.commonOptions.enable)
        assertTrue(github.isOfficialGitHubMcp())
        assertFalse(github.commonOptions.headers.any { it.first.equals("Authorization", true) })
        assertEquals(listOf("X-Test" to "safe"), github.commonOptions.headers)
        assertNull(github.commonOptions.oauth)
        assertTrue(updated.assistants.single { it.id == updated.assistantId }.mcpServers.contains(github.id))
    }

    @Test
    fun `disabling official github mcp detaches selected assistant`() {
        val enabled = Settings().withOfficialGitHubMcp(enabled = true)
        val disabled = enabled.withOfficialGitHubMcp(enabled = false)
        val github = disabled.mcpServers.single(McpServerConfig::isOfficialGitHubMcp)

        assertFalse(github.commonOptions.enable)
        assertFalse(disabled.assistants.single { it.id == disabled.assistantId }.mcpServers.contains(github.id))
    }
}
