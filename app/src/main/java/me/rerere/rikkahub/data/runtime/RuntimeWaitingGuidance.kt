package me.rerere.rikkahub.data.runtime

/** Only show reasons from the current selection. Never interpolate request or account details. */
internal fun waitingGuidance(
    operation: String,
    reason: String?,
    emptyPool: Boolean,
    skipped: List<String>,
    failed: List<ModelAttemptFact>,
): String? {
    if (reason == "all_candidates_exhausted") {
        val timeouts = failed.count { attempt ->
            val detail = attempt.failureDetail.orEmpty().lowercase()
            attempt.failureReason == ModelFailureKind.NETWORK.name &&
                ("connect timed out" in detail || "connect timeout" in detail ||
                    ("failed to connect" in detail && ("timeout" in detail || "after " in detail)))
        }
        if (timeouts == 0) return null
        val scope = if (timeouts == failed.size) "所有请求均连接超时" else "有 $timeouts 次连接超时，另有其他错误"
        return "「$operation」$scope。请检查当前网络和应用代理设置。"
    }
    if (reason != "no_available_candidate") return null
    if (operation == "上下文压缩" && emptyPool) {
        return "没有可用的压缩模型。请在模型设置的「对话 → 上下文压缩」中重新选择。"
    }
    if (emptyPool) return "请在模型设置里为「$operation」添加候选模型。"
    val reasons = skipped.mapNotNull {
        when (it) {
            "provider_removed", "model_removed" -> "候选已移除，请重新选择"
            "provider_disabled" -> "服务商已停用"
            "authorization_in_progress" -> "正在授权"
            "authorization_failed", "sign_in_required" -> "需要重新登录"
            "credential_or_endpoint_missing" -> "密钥或服务地址未填完整"
            "capability_mismatch" -> "模型能力与任务不匹配"
            "quota_limit_reached" -> "可用额度已用完"
            else -> null
        }
    }.distinct()
    if (operation == "上下文压缩") {
        val detail = reasons.joinToString("。").ifEmpty { "暂无可用模型" }
        return "上下文压缩：$detail。请检查「对话 → 上下文压缩」的候选模型。"
    }
    if (reasons.isEmpty()) return null
    return "「$operation」当前无法启动。" + reasons.joinToString("。") + "。"
}
