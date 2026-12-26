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
        if (operation == "上下文压缩") {
            val reasons = failed.sortedBy { it.sequence }.mapIndexed { i, a ->
                val detail = a.failureDetail.orEmpty().lowercase()
                val message = when {
                    "compression_invalid_format" in detail || "未返回结构化摘要" in detail -> "摘要缺节或顺序错误"
                    "compression_oversize" in detail || "摘要仍过长" in detail -> "精简后摘要仍超过 3072"
                    "compression_empty_source" in detail -> "没有可压缩的正文"
                    "compression_empty_response" in detail -> "返回空正文，检查思考与输出上限"
                    "compression_output_truncated" in detail -> "输出额度不足，返回被截断"
                    "compression_incomplete_response" in detail -> "服务端返回未完成的结果"
                    "compression_call_limit" in detail -> "本轮分段调用已达安全上限"
                    "compression_tool_response" in detail -> "返回了工具调用"
                    "compression_window_small" in detail ||
                        me.rerere.rikkahub.data.ai.compressionContextRejected(detail) -> "上下文不足，换用更长窗口的压缩模型"
                    "insufficient balance" in detail || "http 402" in detail -> "服务端余额不足"
                    a.failureReason == "AUTH" -> "鉴权失败"
                    a.failureReason == "RATE_LIMIT" -> "请求限流"
                    a.failureReason == "MODEL_UNAVAILABLE" -> "模型不可用"
                    "timeout" in detail || "timed out" in detail -> "请求超时"
                    a.failureReason == "NETWORK" -> "网络连接失败"
                    else -> Regex("""(?i)\b(?:http|code|status)\s*[:= ]+([45]\d\d)\b""")
                        .find(detail)?.groupValues?.get(1)?.let { "服务返回 HTTP $it" } ?: "请求或响应解析失败"
                }
                "第${i + 1}次 $message"
            }
            val summary = reasons.joinToString("；").ifEmpty { "本轮候选已用尽" }
            return "上下文压缩未写入，原消息已保留。$summary。可在「聊天设置 → 设置 → 压缩设置」检查候选后重试。"
        }
        if (timeouts == 0) return null
        val scope = if (timeouts == failed.size) "所有请求均连接超时" else "有 $timeouts 次连接超时，另有其他错误"
        return "「$operation」$scope。请检查当前网络和应用代理设置。"
    }
    if (reason != "no_available_candidate") return null
    if (operation == "上下文压缩" && emptyPool) {
        return "没有可用的压缩模型。请在「聊天设置 → 设置 → 压缩设置」中重新选择。"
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
        return "上下文压缩：$detail。请检查「聊天设置 → 设置 → 压缩设置」的候选模型。"
    }
    if (reasons.isEmpty()) return null
    return "「$operation」当前无法启动。" + reasons.joinToString("。") + "。"
}
