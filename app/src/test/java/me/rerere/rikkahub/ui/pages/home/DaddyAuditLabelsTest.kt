package me.rerere.rikkahub.ui.pages.home

import me.rerere.rikkahub.data.db.entity.ActorCapabilityGrantEntity
import me.rerere.rikkahub.data.repository.DaddyCapability
import org.junit.Assert.assertEquals
import org.junit.Test

class DaddyAuditLabelsTest {
    @Test
    fun globalSegmentsIgnoreRepositoryGrantsDuplicatesRevocationsAndExpiredEntries() {
        val grant = ActorCapabilityGrantEntity(
            id = "first",
            actorId = "daddy",
            capability = DaddyCapability.MEMORY_READ.name,
            scopeType = "GLOBAL",
            scopeValue = "*",
            grantedBy = "test",
            executionSource = "fixture",
            createdAt = 100L,
            expiresAt = 300L,
        )
        val grants = listOf(
            grant,
            grant.copy(id = "duplicate"),
            grant.copy(
                id = "repository",
                capability = DaddyCapability.GITHUB_REPOSITORY_READ.name,
                scopeType = "REPOSITORY",
                scopeValue = "sample/project"
            ),
            grant.copy(id = "revoked", capability = DaddyCapability.MEMORY_WRITE.name, revokedAt = 180L),
            grant.copy(id = "expired", capability = DaddyCapability.PRIVATE_VAULT_READ.name, expiresAt = 200L),
        )
        val sectors = capabilitySnapshot(grants, now = 200L)
        assertEquals(DaddyCapability.entries.size, sectors.size)
        assertEquals(DaddyCapability.MEMORY_READ.label, sectors.single { it.active }.label)
        assertEquals(0, capabilitySnapshot(grants, now = 300L).count { it.active })
    }

    @Test
    fun `known audit codes are shown in Chinese`() {
        assertEquals("授予权限", auditActionLabel("GRANT"))
        assertEquals("读取 GitHub 文件", auditActionLabel("GITHUB_FILE_READ"))
        assertEquals("GitHub MCP · 读取文件", auditActionLabel("GITHUB_MCP_GET_FILE_CONTENTS"))
        assertEquals("成功", auditResultLabel("SUCCEEDED"))
        assertEquals("已拒绝", auditResultLabel("DENIED"))
        assertEquals("读取 GitHub 仓库", auditCapabilityLabel("GITHUB_REPOSITORY_READ"))
    }
}
