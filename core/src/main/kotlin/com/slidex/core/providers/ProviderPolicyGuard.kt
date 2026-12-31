package com.slidex.core.providers

import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderSpec
import java.net.URI

/**
 * STRICT NON-CHINESE AI PROVIDER & MODEL GUARD.
 * Enforced BEFORE every single HTTP request across cloud hubs (OpenRouter, NVIDIA NIM, Groq,
 * Together, Fireworks, Hugging Face, Replicate, Bedrock, Azure) and local Ollama / OpenAI-compat servers.
 */
object ProviderPolicyGuard {

    // Blocked Chinese AI labs, model families, and known Chinese inference endpoints/domains
    private val BLOCKED_MODEL_PATTERNS = listOf(
        "deepseek",
        "qwen",
        "qwq",
        "tongyi",
        "dashscope",
        "alibaba",
        "zhipu",
        "chatglm",
        "\\bglm[-_0-9]",
        "\\bglm\\b",
        "baichuan",
        "internlm",
        "internvl",
        "minimax",
        "abab",
        "hailuo",
        "moonshot",
        "\\bkimi\\b",
        "kimi-",
        "doubao",
        "bytedance",
        "volcengine",
        "\\bseed[-_]",
        "hunyuan",
        "tencent",
        "ernie",
        "wenxin",
        "baidu",
        "stepfun",
        "step-",
        "sensenova",
        "sensetime",
        "\\byi[-_0-9]",
        "01-ai",
        "01\\.ai",
        "sparkdesk",
        "iflytek",
        "xfyun",
        "kling",
        "siliconflow",
        "modelscope",
        "bailing",
        "inclusionai",
        "xiaomi",
        "\\bmimo[-_]",
        "meituan",
        "longcat"
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    private val BLOCKED_HOST_TOKENS = listOf(
        "deepseek",
        "dashscope",
        "aliyuncs",
        "alibaba",
        "zhipuai",
        "bigmodel.cn",
        "baichuan",
        "minimax",
        "moonshot",
        "volces",
        "volcengine",
        "bytedance",
        "hunyuan",
        "tencent",
        "baidubce",
        "baidu",
        "stepfun",
        "sensetime",
        "lingyiwanwu",
        "01.ai",
        "iflytek",
        "xfyun",
        "siliconflow",
        "modelscope",
        "chatglm",
        "kimi.com"
    )

    // Passed into OpenRouter payload `provider.ignore` to block Chinese upstream inference hosts
    val OPENROUTER_IGNORED_PROVIDERS: List<String> = listOf(
        "DeepSeek",
        "Alibaba",
        "Alibaba Cloud",
        "Qwen",
        "Zhipu",
        "Z.ai",
        "Moonshot",
        "Moonshot AI",
        "MiniMax",
        "SiliconFlow",
        "Novita",
        "Chutes",
        "Parasail",
        "ByteDance",
        "Tencent",
        "Baidu",
        "01.AI"
    )

    data class GuardResult(
        val allowed: Boolean,
        val reason: String
    )

    fun validate(spec: ProviderSpec, config: ProviderConfig, resolvedUrl: String, model: String): GuardResult {
        // 1. Validate URL host against Chinese-provider blocklist & domain allowlist
        val parsedUri = try {
            URI(resolvedUrl)
        } catch (_: Exception) {
            return GuardResult(false, "Invalid provider endpoint URL.")
        }
        val scheme = parsedUri.scheme?.lowercase().orEmpty()
        if (scheme != "https" && scheme != "http") {
            return GuardResult(false, "Invalid URL scheme. Use https:// (or http:// for private LAN only).")
        }
        if (!parsedUri.userInfo.isNullOrBlank()) {
            return GuardResult(false, "URL credentials/userInfo are not allowed.")
        }
        val host = parsedUri.host?.lowercase().orEmpty()

        if (host.isEmpty()) {
            return GuardResult(false, "Provider endpoint host is empty.")
        }

        if (host.endsWith(".cn") || BLOCKED_HOST_TOKENS.any { host.contains(it) }) {
            return GuardResult(false, "Blocked endpoint: this provider host is excluded by policy.")
        }

        if (!spec.isLocal && spec.allowedDomains.isNotEmpty()) {
            val hostAllowed = spec.allowedDomains.any { allowed ->
                host == allowed || host.endsWith(".$allowed")
            }
            if (!hostAllowed) {
                return GuardResult(false, "Endpoint host '$host' is not in the allowlist for ${spec.displayName}.")
            }
        }

        // 2. Validate model ID against Chinese model/vendor blocklist
        val modelReason = checkModelAllowed(model)
        if (modelReason != null) {
            return GuardResult(false, modelReason)
        }

        // 3. Enforce private-LAN-only plain HTTP
        if (resolvedUrl.startsWith("http://", ignoreCase = true) && !NetworkPolicyHelper.isPrivateOrLocalHost(resolvedUrl)) {
            return GuardResult(false, "Public endpoints must use HTTPS.")
        }

        // 4. Require non-empty API key for cloud providers
        if (!spec.isLocal && config.apiKey.isBlank()) {
            return GuardResult(false, "API key required for ${spec.displayName}.")
        }

        return GuardResult(true, "allowed")
    }

    fun checkModelAllowed(modelId: String): String? {
        val m = modelId.trim()
        if (m.isEmpty()) return "Model ID cannot be empty."
        for (regex in BLOCKED_MODEL_PATTERNS) {
            if (regex.containsMatchIn(m)) {
                return "Model '$m' is excluded by policy."
            }
        }
        return null
    }
}
