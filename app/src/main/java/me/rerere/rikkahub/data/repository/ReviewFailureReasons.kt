package me.rerere.rikkahub.data.repository

/** Never persist the provider response, exception message, endpoint, or request body. */
internal fun reviewFailureReasons(failures: List<String>, waitingReason: String?): String {
    val known = failures.map {
        when (it) {
            "AUTH" -> "模型授权失败"
            "NETWORK" -> "模型网络请求失败"
            "RATE_LIMIT" -> "模型额度或请求频率受限"
            "MODEL_UNAVAILABLE" -> "模型不可用"
            "TOOL" -> "工具调用失败"
            else -> "模型请求失败（原因未分类）"
        }
    }.distinct()
    val cause = if (known.isNotEmpty()) known.joinToString("；") else when (waitingReason) {
        "no_available_candidate" -> "没有可用的整理模型"
        "all_candidates_exhausted" -> "所有候选模型请求均失败"
        "network_dns" -> "网络地址解析失败"
        "network_timeout" -> "网络请求超时"
        "io_error" -> "读取或保存时发生 I/O 错误"
        "state_changed" -> "整理范围、记忆版本或处理状态已变化"
        else -> "本步发生未分类错误"
    }
    return "$cause。已保留进度，可继续重试。"
}
