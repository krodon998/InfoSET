package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.model.MemoryFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryPromptTest {
    private val profile = MemoryFile(MemoryFile.PROFILE_PATH, "- [stated] Name is Lin\n", updatedAt = 0)
    private val food = MemoryFile(
        path = "/topics/food.md",
        content = """
            ---
            name: food
            description: What the user eats and avoids
            aliases: [diet, 饮食]
            ---

            - [stated] Allergic to peanuts
        """.trimIndent(),
        updatedAt = 0,
    )

    @Test fun sourceProcessingOnlyClarifiesBackgroundTasksAndPreservesPrivateDataRules() {
        val original = listOf(buildMemoryPrompt(emptyList()), buildMemoryConsolidationPrompt(false),
            buildMemoryOrganizationPrompt(false, ledgerOnly = true))
        for (message in original) {
            assertTrue(message.contains("sexual experiences, your inferences"))
            assertFalse(message.contains("成人创作设定"))
        }
        for (message in listOf(buildMemoryConsolidationPrompt(false, processSources = true),
            buildMemoryOrganizationPrompt(true, processSources = true),
            buildMemoryOrganizationPrompt(false, ledgerOnly = true, processSources = true))) {
            assertTrue(message.contains("成人创作设定"))
            assertTrue(message.contains("private sexual history from real life"))
            assertTrue(message.contains("ID numbers, account numbers"))
            assertFalse(message.contains("<adult_source_processing>"))
        }
    }

    @Test fun continuityReusesDescriptionsOnceAndIgnoresAccessOrderAndTimestamp() {
        val bond = MemoryFile("/people/friend.md", "---\ndescription: We met at the library\n---\nprivate body", 1)
        val plan = MemoryFile("/areas/book.md", "---\ndescription: Editing chapter three\n---\nprivate draft", 2)
        val a = buildLongTermMemorySummary(listOf(profile, plan, food, bond))
        val b = buildLongTermMemorySummary(listOf(bond.copy(updatedAt = 99999), food, plan, profile))
        assertEquals(a, b)
        assertTrue(a.continuity.contains("We met at the library"))
        assertTrue(a.continuity.contains("Editing chapter three"))
        assertFalse(a.index.contains("Editing chapter three"))
        assertTrue(a.index.contains("/topics/food.md"))
        assertTrue(a.index.contains("diet"))
        for (privateText in listOf("private body", "private draft", "Name is Lin", "Allergic to peanuts")) {
            assertFalse((a.continuity + a.index).contains(privateText))
        }
        assertEquals(MemoryOverview("", ""), buildLongTermMemorySummary(listOf(profile)))
    }

    @Test fun scopedAndDormantSegmentsNeverLeakIntoTheIndexOrContinuity() {
        fun episode(name: String, scope: String, flags: String = "eligible: true") =
            MemoryFile("/segments/$name.md", "---\nkind: memory_segment\nscope: $scope\n$flags\ndescription: $name\n---\nprivate", 1)
        val files = listOf(episode("allowed", "project:mine"), episode("other", "project:wrong"),
            episode("asleep", "library", "eligible: true\ndormant: true"), episode("blocked", "library", "eligible: false"),
            episode("wrong-chat", "conversation:wrong"), episode("wrong-assistant", "assistant:wrong"))
        val result = buildLongTermMemorySummary(files, "me", "here", "mine")
        assertTrue(result.continuity.contains("allowed"))
        assertTrue(result.index.isEmpty())
        for (name in listOf("other", "asleep", "blocked", "wrong-chat", "wrong-assistant", "private")) {
            assertFalse(result.continuity.contains(name))
        }
        assertEquals(MemoryOverview("", ""), buildLongTermMemorySummary(files, "me", "here", "mine", false))
    }

    @Test fun largeLibrariesKeepAnIntactBoundedDigestAndAllPaths() {
        val files = (1..100).map { n ->
            MemoryFile("/people/$n.md", "---\ndescription: 合成资料第${n}条完整记录\n---\nprivate", 0)
        } + MemoryFile("/areas/plan.md", "---\ndescription: 一起完成计划\n---\nprivate", 1)
        val result = buildLongTermMemorySummary(files)
        assertTrue(result.continuity.contains("一起完成计划"))
        assertTrue(me.rerere.rikkahub.data.ai.ContextComposer.estimateTextTokens(result.continuity) + 4 <= 512)
        assertTrue(result.index.isNotEmpty())
        assertTrue(files.all { (result.index + result.continuity).contains(it.path) })
    }

    private fun String.block(tag: String) = substringAfter(
        "<$tag"
    ).substringAfter(">").substringBefore("</$tag>").trim()

    @Test
    fun `profile is injected in full with its version and other files only appear in the listing`() {
        val prompt = buildMemoryPrompt(listOf(profile, food))

        assertTrue(prompt.contains("<profile version=\"${profile.version}\">"))
        assertEquals("- [stated] Name is Lin", prompt.block("profile"))

        val listing = prompt.block("memory_listing")
        assertTrue(
            listing.startsWith("/topics/food.md | What the user eats and avoids | aliases: diet, 饮食 | updated: ")
        )
        assertFalse(listing.contains(MemoryFile.PROFILE_PATH))
        assertFalse(prompt.contains("Allergic to peanuts"))
    }

    @Test
    fun `missing files are shown as empty and creatable`() {
        val prompt = buildMemoryPrompt(emptyList())

        assertTrue(prompt.contains("<preferences version=\"new\">"))
        assertEquals("(empty)", prompt.block("preferences"))
        assertEquals("(no files yet)", prompt.block("memory_listing"))
    }

    @Test
    fun `consolidation input carries the memory state and each conversation's new turns`() {
        val input = buildMemoryConsolidationInput(
            files = listOf(profile, food),
            conversations = listOf(
                MemoryConsolidationConversation(
                    id = "c1",
                    title = "Moving <to> \"Hangzhou\"",
                    recentContext = "",
                    newTurns = "[USER #4]: I moved to Hangzhou",
                ),
            ),
        )

        assertEquals("- [stated] Name is Lin", input.block("profile"))
        assertTrue(input.block("memory_listing").startsWith("/topics/food.md"))
        // 标题里的引号和尖括号不能破坏标签
        assertTrue(input.contains("<conversation id=\"c1\" title=\"Moving  to   Hangzhou\">"))
        assertEquals("(none)", input.block("recent_context"))
        assertEquals("[USER #4]: I moved to Hangzhou", input.block("new_turns"))
    }

    @Test
    fun `consolidation input says so when there is nothing new`() {
        val input = buildMemoryConsolidationInput(files = listOf(profile), conversations = emptyList())

        assertTrue(input.endsWith("(no new conversation turns)"))
        assertFalse(input.contains("<conversation"))
    }

    @Test
    fun `whole-store tidying is only asked for in a full review`() {
        assertFalse(buildMemoryConsolidationPrompt(fullReview = false).contains("## Full review"))
        assertTrue(buildMemoryConsolidationPrompt(fullReview = true).contains("## Full review"))
    }

    @Test
    fun `organization lists existing galaxies and only adds evidenced memberships`() {
        val prompt = buildMemoryOrganizationPrompt(fullReview = false)

        assertTrue(prompt.contains("列出现有星系"))
        assertTrue(prompt.contains("一个原子可以属于多个星系"))
        assertTrue(prompt.contains("不确定的保持漂流"))
        assertTrue(prompt.contains("不要新建星系"))
        assertTrue(prompt.contains("新星系由分析器提议"))
        assertFalse(prompt.contains("Do not create first-level galaxies"))
    }
}
