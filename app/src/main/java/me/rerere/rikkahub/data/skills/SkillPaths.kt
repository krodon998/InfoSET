package me.rerere.rikkahub.data.skills

import java.io.File

internal object SkillPaths {
    fun resolveSkillDir(skillsRoot: File, skillName: String): File? {
        if (skillName.isBlank()) return null
        if (skillName == "." || skillName == "..") return null
        if (skillName.contains('/') || skillName.contains('\\')) return null

        val canonicalRoot = skillsRoot.canonicalFile
        val canonicalDir = canonicalRoot.resolve(skillName).canonicalFile
        val parent = canonicalDir.parentFile ?: return null

        if (parent != canonicalRoot || canonicalDir.name != skillName) return null
        if (!canonicalDir.isSameOrInside(canonicalRoot)) return null

        return canonicalDir
    }

    fun resolveSkillFile(skillDir: File, relativePath: String): File? {
        if (relativePath.isBlank() || File(relativePath).isAbsolute || '\\' in relativePath) return null
        if (relativePath.split('/').any { it == ".." || it == "." || it.isEmpty() }) return null

        val canonicalSkillDir = skillDir.canonicalFile
        val canonicalTarget = canonicalSkillDir.resolve(relativePath).canonicalFile

        return canonicalTarget.takeIf {
            it == canonicalSkillDir.resolve(relativePath) && it.isSameOrInside(canonicalSkillDir)
        }
    }

    // A model cannot enumerate undeclared files by guessing paths, even within this skill.
    private val link = Regex("""\]\(\s*<?([^\s<>#)]+)>?(?:#[^\s)]*)?(?:\s+["'][^"']*["'])?\s*\)""")

    fun linkedFile(dir: File, body: String, path: String): File? {
        val markdown = body.replace(Regex("(?s)```.*?```|~~~.*?~~~|`[^`]*`"), "")
        if (link.findAll(markdown).none { it.groupValues[1].removePrefix("./") == path.removePrefix("./") }) {
            return null
        }
        return resolveSkillFile(dir, path.removePrefix("./"))?.takeIf { it.isFile }
    }

    private fun File.isSameOrInside(root: File): Boolean {
        val rootPath = root.canonicalFile.path
        val currentPath = canonicalFile.path
        return currentPath == rootPath || currentPath.startsWith(rootPath + File.separator)
    }
}
