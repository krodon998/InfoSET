package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.skills.SkillFrontmatterParser
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.SkillValidator
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.data.skills.SkillPaths

// 与 Agent Skills 规范的 description 上限一致
private const val MAX_SKILL_DESCRIPTION_LENGTH = 1024

fun createSkillTools(
    enabledSkills: Set<String>,
    allSkills: List<SkillMetadata>,
    stillEnabled: (String) -> Boolean = { true },
): List<Tool> {
    val available = allSkills.filter { it.name in enabledSkills }
    if (available.isEmpty()) return emptyList()

    return listOf(
        Tool(
            name = "use_skill",
            description = """
                Load and apply a skill to get specialized instructions or capabilities.
                Call this tool when the user's request matches one of the available skills.
            """.trimIndent(),
            systemPrompt = { _, _ ->
                buildString {
                    appendLine("**Skills**")
                    appendLine("You have access to the following skills. Use the `use_skill` tool to load a skill's instructions when the user's request matches.")
                    appendLine("<available_skills>")
                    available.forEach { skill ->
                        appendLine("  <skill>")
                        // 技能可能来自第三方导入，转义并限长，防止 name/description 闭合标签注入任意系统提示
                        appendLine("    <name>${skill.name.escapeXml()}</name>")
                        appendLine("    <description>${skill.description.take(MAX_SKILL_DESCRIPTION_LENGTH).escapeXml()}</description>")
                        appendLine("  </skill>")
                    }
                    append("</available_skills>")
                    appendLine()
                }
            },
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("name", buildJsonObject {
                            put("type", "string")
                            put("description", "The name of the skill to use")
                        })
                        put("path", buildJsonObject {
                            put("type", "string")
                            put(
                                "description",
                                "Optional relative path to a file inside the skill directory. Omit to read the default SKILL.md instructions. Only use paths extracted from Markdown links in the SKILL.md content. Do NOT guess or infer paths."
                            )
                        })
                    },
                    required = listOf("name")
                )
            },
            execute = {
                val name = it.jsonObject["name"]?.jsonPrimitive?.content
                    ?: error("name is required")
                // 模型可能照抄系统提示中转义后的名称，两种形式都接受
                val skill = available.firstOrNull { skill -> skill.name == name || skill.name.escapeXml() == name }
                    ?: error("Skill '$name' is not available. Available skills: ${available.joinToString { it.name }}")
                require(stillEnabled(skill.name)) { "Skill disabled" }
                val dir = skill.skillDir
                require(SkillPaths.resolveSkillDir(requireNotNull(dir.parentFile), dir.name) == dir.canonicalFile)
                val entry = requireNotNull(SkillPaths.resolveSkillFile(dir, "SKILL.md"))
                require(entry.isFile) { "Skill unavailable" }
                val body = SkillFrontmatterParser.extractBody(entry.readText())
                val path = it.jsonObject["path"]?.jsonPrimitive?.content
                val content = if (path.isNullOrBlank()) body else {
                    val target = requireNotNull(SkillPaths.linkedFile(dir, body, path)) {
                        "Only linked files inside this skill are available"
                    }
                    target.readText()
                }
                listOf(UIMessagePart.Text(content))
            }
        )
    )
}

// Available through Tool Directory only while the built-in creator is enabled.
// Always asks for approval and never overwrites, enables or executes a new skill.
internal fun createUserSkillTool(manager: SkillManager, allowed: () -> Boolean): Tool = Tool(
    name = "infoset_create_skill",
    description = "Create a new disabled user skill from name, description and Markdown body. No overwrite.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                for (key in listOf("name", "description", "body")) {
                    put(key, buildJsonObject { put("type", "string") })
                }
            },
            required = listOf("name", "description", "body"),
        )
    },
    needsApproval = { true },
    execute = { input ->
        require(allowed()) { "Skill creator disabled" }
        fun field(key: String) = input.jsonObject.getValue(key).jsonPrimitive.content
        val name = field("name")
        val content = SkillValidator.composeDraft(name, field("description"), field("body"))
        requireNotNull(manager.createSkill(name, content)) { "Name occupied or skill could not be saved" }
        listOf(UIMessagePart.Text("Created /skills/$name/SKILL.md. Enable it under 扩展 → 技能."))
    },
)

private fun String.escapeXml(): String = buildString(length) {
    for (c in this@escapeXml) {
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            else -> append(c)
        }
    }
}
