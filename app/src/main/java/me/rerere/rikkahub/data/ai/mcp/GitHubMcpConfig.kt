package me.rerere.rikkahub.data.ai.mcp

import me.rerere.rikkahub.data.ai.account.GitHubAuth
import me.rerere.rikkahub.data.datastore.Settings

private const val LEGACY_GITHUB_NAME = "GitHub · Daddy"
private const val DEFAULT_GITHUB_NAME = "GitHubDaddy"

private fun Settings.availableGitHubName(): String {
    val otherNames = mcpServers.filterNot(McpServerConfig::isOfficialGitHubMcp)
        .map { it.commonOptions.name }.toSet()
    if (DEFAULT_GITHUB_NAME !in otherNames) return DEFAULT_GITHUB_NAME
    return generateSequence(2) { it + 1 }.map { "$DEFAULT_GITHUB_NAME$it" }.first { it !in otherNames }
}

internal fun Settings.normalizeOfficialGitHubName(): Settings {
    val legacy = mcpServers.firstOrNull { it.isOfficialGitHubMcp() &&
        (it.commonOptions.name.isBlank() || it.commonOptions.name == LEGACY_GITHUB_NAME) } ?: return this
    val renamed = legacy.clone(commonOptions = legacy.commonOptions.copy(name = availableGitHubName()))
    return copy(mcpServers = mcpServers.map { if (it.id == legacy.id) renamed else it })
}

/**
 * Installs the official GitHub MCP without copying its credential into Settings.
 * The selected assistant receives the server; all other assistants remain unchanged.
 */
internal fun Settings.withOfficialGitHubMcp(enabled: Boolean): Settings {
    val existing = mcpServers.firstOrNull(McpServerConfig::isOfficialGitHubMcp)
    val server = existing?.clone(
        commonOptions = existing.commonOptions.copy(
            enable = enabled,
            name = existing.commonOptions.name.takeUnless { it.isBlank() || it == LEGACY_GITHUB_NAME } ?: availableGitHubName(),
            headers = existing.commonOptions.headers.filterNot {
                it.first.equals("Authorization", ignoreCase = true)
            },
            oauth = null,
        )
    ) ?: McpServerConfig.StreamableHTTPServer(
        commonOptions = McpCommonOptions(enable = enabled, name = availableGitHubName()),
        url = GitHubAuth.MCP_ENDPOINT,
    )
    val updatedAssistants = assistants.map { assistant ->
        assistant.copy(
            mcpServers = if (enabled && assistant.id == assistantId) {
                assistant.mcpServers + server.id
            } else {
                assistant.mcpServers - server.id
            }
        )
    }
    return copy(
        mcpServers = mcpServers.filterNot(McpServerConfig::isOfficialGitHubMcp) + server,
        assistants = updatedAssistants,
    )
}
