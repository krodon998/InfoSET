package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MailboxDraftSourceDiscoveryTest {
    @Test
    fun githubBlobCanRediscoverAMovedDraftWithoutHardcodedPath() = runBlocking {
        val blob = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val github = Tool(
            name = "github_project_files",
            description = "fixture",
            execute = { args ->
                assertEquals("binding-1", args.jsonObject.getValue("bindingId").jsonPrimitive.content)
                assertEquals(blob, args.jsonObject.getValue("blob").jsonPrimitive.content)
                listOf(UIMessagePart.Text(buildJsonObject {
                    put("revision", "commit-2")
                    put("files", buildJsonArray {
                        add(buildJsonObject {
                            put("path", "renamed/archive/letter.md")
                            put("blob", blob)
                        })
                    })
                }.toString()))
            },
        )
        val mailbox = Tool("mailbox_draft", "private draft fixture", execute = { emptyList() })
        val discovery = discoverHistorySources(listOf(github, mailbox))

        val raw = discovery.execute(buildJsonObject {
            put("source", "github")
            put("domain", "mailbox_draft")
            put("bindingId", "binding-1")
            put("blob", blob)
        }).single() as UIMessagePart.Text

        val candidate = Json.parseToJsonElement(raw.text).jsonArray.single().jsonObject
            .getValue("candidates").jsonArray.single().jsonObject
        assertEquals("renamed/archive/letter.md", candidate.getValue("name").jsonPrimitive.content)
        assertEquals("mailbox_draft", candidate.getValue("readTool").jsonPrimitive.content)
        val source = candidate.getValue("readArguments").jsonObject
            .getValue("source").jsonObject
        assertEquals("github", source.getValue("sourceType").jsonPrimitive.content)
        assertEquals("binding-1", source.getValue("sourceRef").jsonPrimitive.content)
        assertEquals("renamed/archive/letter.md", source.getValue("sourcePath").jsonPrimitive.content)
    }

    @Test
    fun mailboxDraftDiscoveryRequiresMailboxCapabilityToBeRegistered() {
        val github = Tool("github_project_files", "fixture", execute = { emptyList() })
        val discovery = discoverHistorySources(listOf(github))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                discovery.execute(buildJsonObject {
                    put("source", "github")
                    put("domain", "mailbox_draft")
                    put("bindingId", "binding-1")
                })
            }
        }
    }
}
