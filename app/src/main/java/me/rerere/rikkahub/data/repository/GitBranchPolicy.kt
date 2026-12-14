package me.rerere.rikkahub.data.repository

internal val branchOperations = setOf("create_branch", "create_pr", "merge_pr", "delete_branch", "undo_branch_step")

internal fun validateWorkBranch(branch: String, default: String?) {
    require(branch !in setOf("main", "master", default)) { "请先从指定版本创建工作分支" }
    require(branch.length <= 160 && branch.split('/').all {
        it.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]*")) && ".." !in it &&
            !it.endsWith('.') && !it.endsWith(".lock")
    }) { "无效的工作分支" }
}

internal fun requireTemporaryBranch(branch: String, default: String?) {
    validateWorkBranch(branch, default)
    require(branch.startsWith("aire/")) { "临时分支须使用 aire/ 前缀" }
}

internal fun pinnedRevision(revision: String): String =
    revision.also { require(it.matches(Regex("[0-9a-f]{40}"))) { "需要完整的 commit SHA" } }
