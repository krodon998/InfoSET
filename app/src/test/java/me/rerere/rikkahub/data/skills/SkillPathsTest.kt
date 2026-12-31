package me.rerere.rikkahub.data.skills

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SkillPathsTest {
    @Test
    fun supportingFilesMustBeLinkedAndCannotAliasAnotherSkill() {
        val root = Files.createTempDirectory("skills").toFile()
        try {
            val dir = root.resolve("first").apply { mkdirs() }
            for (path in listOf("scripts/sample.sh", "references/sub/one.md", "assets/palette.json")) {
                val file = dir.resolve(path).apply { parentFile!!.mkdirs(); writeText("data") }
                assertEquals(file.canonicalFile, SkillPaths.linkedFile(dir, "[file]($path)", path))
                assertNull(SkillPaths.linkedFile(dir, "`[file]($path)`", path))
            }
            val other = root.resolve("other").apply { mkdirs() }
            other.resolve("note").writeText("private")
            Files.createSymbolicLink(dir.resolve("alias").toPath(), other.toPath())
            assertNull(SkillPaths.linkedFile(dir, "[file](alias/note)", "alias/note"))
            Files.createSymbolicLink(root.resolve("redirect").toPath(), other.toPath())
            assertNull(SkillPaths.resolveSkillDir(root, "redirect"))
        } finally {
            root.resolve("first/alias").delete()
            root.resolve("redirect").delete()
            root.deleteRecursively()
        }
    }

    @Test
    fun `parse supports CRLF frontmatter`() {
        val content = "---\r\nname: test-skill\r\ndescription: test\r\n---\r\n\r\nbody"

        val frontmatter = SkillFrontmatterParser.parse(content)

        assertEquals("test-skill", frontmatter["name"])
        assertEquals("test", frontmatter["description"])
        assertEquals("body", SkillFrontmatterParser.extractBody(content))
    }

    @Test
    fun `parse supports YAML syntax`() {
        val content = """
            ---
            name: test-skill
            description: |
              A multiline description
              with a colon: supported
            metadata:
              author: tester
            ---
            body
        """.trimIndent()

        val frontmatter = SkillFrontmatterParser.parse(content)

        assertEquals("test-skill", frontmatter["name"])
        assertEquals(
            "A multiline description\nwith a colon: supported\n",
            frontmatter["description"],
        )
    }

    @Test
    fun `parse returns empty frontmatter for malformed YAML`() {
        val content = "---\nname: [invalid\n---\nbody"

        val frontmatter = SkillFrontmatterParser.parse(content)

        assertNull(frontmatter["name"])
        assertEquals("body", SkillFrontmatterParser.extractBody(content))
    }

    @Test
    fun `resolve skill dir rejects traversal and nested names`() {
        val skillsRoot = Files.createTempDirectory("skills-root").toFile()

        try {
            assertNull(SkillPaths.resolveSkillDir(skillsRoot, "../upload"))
            assertNull(SkillPaths.resolveSkillDir(skillsRoot, "foo/bar"))
            assertNull(SkillPaths.resolveSkillDir(skillsRoot, "foo\\bar"))
            assertNotNull(SkillPaths.resolveSkillDir(skillsRoot, "valid-skill"))
        } finally {
            skillsRoot.deleteRecursively()
        }
    }

    @Test
    fun `resolve skill file rejects sibling prefix escape`() {
        val skillsRoot = Files.createTempDirectory("skills-root").toFile()
        val skillDir = File(skillsRoot, "foo").apply { mkdirs() }
        File(skillsRoot, "foobar").apply { mkdirs() }

        try {
            val safeFile = SkillPaths.resolveSkillFile(skillDir, "notes.md")
            val escapedFile = SkillPaths.resolveSkillFile(skillDir, "../foobar/secret.md")

            assertEquals(File(skillDir, "notes.md").canonicalFile, safeFile)
            assertNull(escapedFile)
        } finally {
            skillsRoot.deleteRecursively()
        }
    }
}
