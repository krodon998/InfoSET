package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ScopedGrantTest {
    @Test fun emptyArgumentDirectoryReadMatchesItsDirectApproval() {
        val direct = grantTarget("recent_chats", Json.parseToJsonElement("{}"))
        fun wrapped(extra: String) = grantTarget("infoset_tool_directory", Json.parseToJsonElement(
            """{"action":"execute","tool_name":"recent_chats"$extra}"""
        ))
        assertNotNull(direct)
        assertEquals(direct, wrapped(""))
        assertEquals(direct, wrapped(""","arguments":{}"""))
        assertNull(wrapped(""","arguments":null"""))
        assertNull(wrapped(""","arguments":[]"""))
        assertNull(wrapped(""","arguments":{"action":"delete"}"""))
    }

    @Test fun directoryAndDirectMatchOnlyAtSamePathAndAction() {
        val target = "infoset_source_migration"
        fun source(path: String, action: String = "import_document") =
            """{"action":"$action","binding_id":"b","path":"$path"}"""
        val direct = grantTarget(target, Json.parseToJsonElement(source("a.md")))
        val wrapped = Json.parseToJsonElement("""{"action":"execute","tool_name":"$target","arguments":${source("a.md")}}""")
        assertNotNull(direct)
        assertEquals(direct, grantTarget("infoset_tool_directory", wrapped))
        assertNotEquals(direct, grantTarget(target, Json.parseToJsonElement(source("b.md"))))
        assertNotEquals(direct, grantTarget(target, Json.parseToJsonElement(source("a.md","register_object"))))
        assertNull(grantTarget(target, Json.parseToJsonElement(source("a.md","rollback_import"))))
        assertNull(grantTarget(target, Json.parseToJsonElement(source("../a.md"))))
    }
}
