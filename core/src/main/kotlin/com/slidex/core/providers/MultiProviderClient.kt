package com.slidex.core.providers

import com.slidex.core.json.MiniJson
import com.slidex.core.json.arr
import com.slidex.core.json.obj
import com.slidex.core.json.str
import com.slidex.core.model.AgentAction
import com.slidex.core.model.ApiStyle
import com.slidex.core.model.AuthMode
import com.slidex.core.model.ConnectionTestResult
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderId
import com.slidex.core.model.ProviderSpec
import com.slidex.core.model.ScreenSnapshot

/**
 * Normalized adapter implementation covering all 16 non-Chinese cloud providers
 * plus Ollama native and local OpenAI-compatible servers.
 */
class MultiProviderClient(
    private val transport: HttpTransport
) : AgentLlmClient {

    override suspend fun nextAction(
        config: ProviderConfig,
        command: String,
        snapshot: ScreenSnapshot,
        history: List<String>,
        includeScreenshot: Boolean
    ): AgentAction {
        val spec = ProviderRegistry.get(config.providerId)
        val model = config.model.ifBlank { spec.defaultModel }.trim()
        val url = resolveEndpointUrl(spec, config, model)
        val guard = ProviderPolicyGuard.validate(spec, config, url, model)
        if (!guard.allowed) {
            return AgentAction.Blocked(guard.reason)
        }

        val userPrompt = PromptBuilder.buildUserPrompt(command, snapshot, history)
        val imageBase64 = if (includeScreenshot && spec.supportsVision) snapshot.screenshotJpegBase64 else null
        val text = dispatch(spec, config, url, model, PromptBuilder.SYSTEM_PROMPT, userPrompt, imageBase64)
        return ActionJsonParser.parse(text, snapshot)
    }

    override suspend fun testConnection(config: ProviderConfig): ConnectionTestResult {
        val start = System.currentTimeMillis()
        val spec = ProviderRegistry.get(config.providerId)
        val model = config.model.ifBlank { spec.defaultModel }.trim()
        val url = resolveEndpointUrl(spec, config, model)

        val guard = ProviderPolicyGuard.validate(spec, config, url, model)
        if (!guard.allowed) {
            return ConnectionTestResult(false, 0L, guard.reason, model)
        }

        return try {
            val reply = dispatch(
                spec = spec,
                config = config,
                url = url,
                model = model,
                systemPrompt = PromptBuilder.SYSTEM_PROMPT,
                userPrompt = PromptBuilder.CONNECTION_PING_PROMPT,
                imageBase64 = null
            )
            val elapsed = System.currentTimeMillis() - start
            val preview = reply.trim().replace("\n", " ").take(80)
            ConnectionTestResult(true, elapsed, "Connected (${elapsed}ms): $preview", model)
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - start
            ConnectionTestResult(false, elapsed, e.message ?: "Connection failed", model)
        }
    }

    override suspend fun listModels(config: ProviderConfig): List<String> {
        val spec = ProviderRegistry.get(config.providerId)
        val rawBase = config.baseUrl.ifBlank { spec.defaultBaseUrl }.trim().trimEnd('/')

        // Providers without a standard runtime /models listing return their curated fallback catalog
        if (spec.apiStyle == ApiStyle.AWS_BEDROCK_CONVERSE ||
            spec.apiStyle == ApiStyle.AZURE_FOUNDRY ||
            spec.apiStyle == ApiStyle.REPLICATE ||
            spec.id == ProviderId.PERPLEXITY
        ) {
            return ModelCapabilityFilter.filterAndSort(spec.suggestedModels)
        }

        if (!spec.isLocal && config.apiKey.isBlank()) {
            return ModelCapabilityFilter.filterAndSort(spec.suggestedModels)
        }

        val url = when (spec.apiStyle) {
            ApiStyle.GEMINI -> "$rawBase/models?pageSize=200"
            ApiStyle.ANTHROPIC -> "$rawBase/models?limit=100"
            ApiStyle.COHERE_V2 -> "$rawBase/models?page_size=100"
            ApiStyle.OLLAMA_NATIVE -> "$rawBase/api/tags"
            else -> "$rawBase/models"
        }

        val guard = ProviderPolicyGuard.validate(spec, config, url, spec.defaultModel)
        if (!guard.allowed) {
            return ModelCapabilityFilter.filterAndSort(spec.suggestedModels)
        }

        val headers = linkedMapOf<String, String>()
        when (spec.authMode) {
            AuthMode.BEARER -> headers["Authorization"] = "Bearer ${config.apiKey.trim()}"
            AuthMode.OPTIONAL_BEARER -> if (config.apiKey.isNotBlank()) {
                headers["Authorization"] = "Bearer ${config.apiKey.trim()}"
            }
            AuthMode.GEMINI_KEY -> headers["x-goog-api-key"] = config.apiKey.trim()
            AuthMode.ANTHROPIC_KEY -> {
                headers["x-api-key"] = config.apiKey.trim()
                headers["anthropic-version"] = "2023-06-01"
            }
            AuthMode.AZURE_API_KEY -> headers["api-key"] = config.apiKey.trim()
        }

        return try {
            val resp = transport.executeWithRetry(
                HttpRequest(method = "GET", url = url, headers = headers, timeoutMs = 10_000),
                maxRetries = 1
            )
            if (!resp.isSuccessful) {
                return ModelCapabilityFilter.filterAndSort(spec.suggestedModels)
            }
            val parsed = parseModelList(spec.apiStyle, resp.body)
            val filtered = ModelCapabilityFilter.filterAndSort(parsed)
            if (filtered.isNotEmpty()) filtered else ModelCapabilityFilter.filterAndSort(spec.suggestedModels)
        } catch (_: Exception) {
            ModelCapabilityFilter.filterAndSort(spec.suggestedModels)
        }
    }

    private fun parseModelList(style: ApiStyle, responseBody: String): List<String> {
        val root = MiniJson.parseObject(responseBody)
        return when (style) {
            ApiStyle.GEMINI -> {
                root.arr("models").orEmpty().mapNotNull { entry ->
                    val obj = entry as? Map<*, *> ?: return@mapNotNull null
                    val methods = obj.arr("supportedGenerationMethods")?.mapNotNull { it?.toString() }.orEmpty()
                    if (methods.isNotEmpty() && !methods.contains("generateContent")) return@mapNotNull null
                    obj.str("name")?.removePrefix("models/")
                }
            }
            ApiStyle.COHERE_V2 -> {
                root.arr("models").orEmpty().mapNotNull { entry ->
                    val obj = entry as? Map<*, *> ?: return@mapNotNull null
                    val endpoints = obj.arr("endpoints")?.mapNotNull { it?.toString() }.orEmpty()
                    if (endpoints.isNotEmpty() && !endpoints.contains("chat")) return@mapNotNull null
                    obj.str("name") ?: obj.str("id")
                }
            }
            ApiStyle.OLLAMA_NATIVE -> {
                root.arr("models").orEmpty().mapNotNull { entry ->
                    val obj = entry as? Map<*, *> ?: return@mapNotNull null
                    obj.str("name") ?: obj.str("model")
                }
            }
            else -> {
                root.arr("data").orEmpty().mapNotNull { entry ->
                    val obj = entry as? Map<*, *> ?: return@mapNotNull null
                    obj.str("id") ?: obj.str("name")
                }
            }
        }
    }

    internal fun resolveEndpointUrl(spec: ProviderSpec, config: ProviderConfig, model: String): String {
        val rawBase = config.baseUrl.ifBlank { spec.defaultBaseUrl }.trim().trimEnd('/')
        return when (spec.apiStyle) {
            ApiStyle.GEMINI -> "$rawBase/models/$model:generateContent"
            ApiStyle.ANTHROPIC -> "$rawBase/messages"
            ApiStyle.COHERE_V2 -> "$rawBase/chat"
            ApiStyle.OLLAMA_NATIVE -> "$rawBase/api/chat"
            ApiStyle.REPLICATE -> "$rawBase/models/$model/predictions"
            ApiStyle.AZURE_FOUNDRY -> {
                val ver = config.azureApiVersion.ifBlank { "2024-10-21" }
                "$rawBase/openai/deployments/$model/chat/completions?api-version=$ver"
            }
            ApiStyle.AWS_BEDROCK_CONVERSE -> {
                val region = config.region.ifBlank { "us-east-1" }
                val base = if (config.baseUrl.isNotBlank()) rawBase else "https://bedrock-runtime.$region.amazonaws.com"
                "$base/model/$model/converse"
            }
            ApiStyle.OPENAI_COMPAT, ApiStyle.MISTRAL -> "$rawBase/chat/completions"
        }
    }

    private suspend fun dispatch(
        spec: ProviderSpec,
        config: ProviderConfig,
        url: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        imageBase64: String?
    ): String {
        val headers = linkedMapOf("Content-Type" to "application/json")
        when (spec.authMode) {
            AuthMode.BEARER -> headers["Authorization"] = "Bearer ${config.apiKey.trim()}"
            AuthMode.OPTIONAL_BEARER -> if (config.apiKey.isNotBlank()) {
                headers["Authorization"] = "Bearer ${config.apiKey.trim()}"
            }
            AuthMode.GEMINI_KEY -> headers["x-goog-api-key"] = config.apiKey.trim()
            AuthMode.ANTHROPIC_KEY -> {
                headers["x-api-key"] = config.apiKey.trim()
                headers["anthropic-version"] = "2023-06-01"
            }
            AuthMode.AZURE_API_KEY -> headers["api-key"] = config.apiKey.trim()
        }

        if (spec.id == ProviderId.OPENROUTER) {
            headers["X-Title"] = "Slide-X"
        }
        if (spec.apiStyle == ApiStyle.REPLICATE) {
            headers["Prefer"] = "wait=15"
        }

        val body = buildRequestBody(spec, model, systemPrompt, userPrompt, imageBase64)
        val response = transport.executeWithRetry(
            HttpRequest(
                method = "POST",
                url = url,
                headers = headers,
                body = body,
                timeoutMs = config.timeoutMs
            ),
            maxRetries = config.maxRetries
        )

        if (!response.isSuccessful) {
            val detail = response.body.replace(Regex("\\s+"), " ").take(200)
            throw RuntimeException("HTTP ${response.code} from ${spec.displayName}: $detail")
        }

        return extractAssistantText(spec.apiStyle, response.body)
    }

    private fun buildRequestBody(
        spec: ProviderSpec,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        imageBase64: String?
    ): String {
        val payload: Map<String, Any?> = when (spec.apiStyle) {
            ApiStyle.GEMINI -> {
                val parts = mutableListOf<Any?>(MiniJson.obj("text" to userPrompt))
                if (!imageBase64.isNullOrBlank()) {
                    parts.add(
                        MiniJson.obj(
                            "inline_data" to MiniJson.obj(
                                "mime_type" to "image/jpeg",
                                "data" to imageBase64
                            )
                        )
                    )
                }
                val genConfig = linkedMapOf<String, Any?>(
                    "temperature" to 0.0,
                    "maxOutputTokens" to 256,
                    "responseMimeType" to "application/json"
                )
                // Disable hidden reasoning latency on Gemini 2.5 Flash so responses stay ultra-fast and never truncate JSON
                if (model.contains("gemini-2.5", ignoreCase = true) && !model.contains("pro", ignoreCase = true)) {
                    genConfig["thinkingConfig"] = MiniJson.obj("thinkingBudget" to 0)
                }
                MiniJson.obj(
                    "system_instruction" to MiniJson.obj("parts" to MiniJson.arr(MiniJson.obj("text" to systemPrompt))),
                    "contents" to MiniJson.arr(MiniJson.obj("role" to "user", "parts" to parts)),
                    "generationConfig" to genConfig
                )
            }

            ApiStyle.ANTHROPIC -> {
                val content = mutableListOf<Any?>()
                if (!imageBase64.isNullOrBlank()) {
                    content.add(
                        MiniJson.obj(
                            "type" to "image",
                            "source" to MiniJson.obj(
                                "type" to "base64",
                                "media_type" to "image/jpeg",
                                "data" to imageBase64
                            )
                        )
                    )
                }
                content.add(MiniJson.obj("type" to "text", "text" to userPrompt))
                MiniJson.obj(
                    "model" to model,
                    "max_tokens" to 160,
                    "temperature" to 0.0,
                    "system" to systemPrompt,
                    "messages" to MiniJson.arr(MiniJson.obj("role" to "user", "content" to content))
                )
            }

            ApiStyle.COHERE_V2 -> MiniJson.obj(
                "model" to model,
                "temperature" to 0.0,
                "max_tokens" to 160,
                "messages" to MiniJson.arr(
                    MiniJson.obj("role" to "system", "content" to systemPrompt),
                    MiniJson.obj("role" to "user", "content" to userPrompt)
                )
            )

            ApiStyle.OLLAMA_NATIVE -> {
                val msg = linkedMapOf<String, Any?>("role" to "user", "content" to userPrompt)
                if (!imageBase64.isNullOrBlank()) {
                    msg["images"] = listOf(imageBase64)
                }
                MiniJson.obj(
                    "model" to model,
                    "stream" to false,
                    "format" to "json",
                    "options" to MiniJson.obj("temperature" to 0.0, "num_predict" to 160),
                    "messages" to MiniJson.arr(
                        MiniJson.obj("role" to "system", "content" to systemPrompt),
                        msg
                    )
                )
            }

            ApiStyle.AWS_BEDROCK_CONVERSE -> MiniJson.obj(
                "system" to MiniJson.arr(MiniJson.obj("text" to systemPrompt)),
                "inferenceConfig" to MiniJson.obj("maxTokens" to 160, "temperature" to 0.0),
                "messages" to MiniJson.arr(
                    MiniJson.obj(
                        "role" to "user",
                        "content" to buildBedrockContent(userPrompt, imageBase64)
                    )
                )
            )

            ApiStyle.REPLICATE -> MiniJson.obj(
                "input" to MiniJson.obj(
                    "system_prompt" to systemPrompt,
                    "prompt" to userPrompt,
                    "temperature" to 0.0,
                    "max_tokens" to 160
                )
            )

            ApiStyle.OPENAI_COMPAT, ApiStyle.MISTRAL, ApiStyle.AZURE_FOUNDRY -> {
                val userContent: Any = if (!imageBase64.isNullOrBlank()) {
                    MiniJson.arr(
                        MiniJson.obj("type" to "text", "text" to userPrompt),
                        MiniJson.obj(
                            "type" to "image_url",
                            "image_url" to MiniJson.obj("url" to "data:image/jpeg;base64,$imageBase64")
                        )
                    )
                } else {
                    userPrompt
                }

                val map = linkedMapOf<String, Any?>(
                    "temperature" to 0.0,
                    "max_tokens" to 160,
                    "messages" to MiniJson.arr(
                        MiniJson.obj("role" to "system", "content" to systemPrompt),
                        MiniJson.obj("role" to "user", "content" to userContent)
                    )
                )
                if (spec.apiStyle != ApiStyle.AZURE_FOUNDRY) {
                    map["model"] = model
                }
                if (spec.id != ProviderId.PERPLEXITY && spec.apiStyle != ApiStyle.MISTRAL) {
                    map["response_format"] = MiniJson.obj("type" to "json_object")
                }
                // Enforce OpenRouter routing exclusion of Chinese inference hosts
                if (spec.id == ProviderId.OPENROUTER) {
                    map["provider"] = MiniJson.obj(
                        "allow_fallbacks" to true,
                        "ignore" to ProviderPolicyGuard.OPENROUTER_IGNORED_PROVIDERS
                    )
                }
                map
            }
        }
        return MiniJson.stringify(payload)
    }

    private fun buildBedrockContent(userPrompt: String, imageBase64: String?): List<Any?> {
        val list = mutableListOf<Any?>(MiniJson.obj("text" to userPrompt))
        if (!imageBase64.isNullOrBlank()) {
            list.add(
                MiniJson.obj(
                    "image" to MiniJson.obj(
                        "format" to "jpeg",
                        "source" to MiniJson.obj("bytes" to imageBase64)
                    )
                )
            )
        }
        return list
    }

    private fun extractAssistantText(style: ApiStyle, responseBody: String): String {
        val root = MiniJson.parseObject(responseBody)
        return when (style) {
            ApiStyle.GEMINI -> {
                val cand = root.arr("candidates")?.firstOrNull() as? Map<*, *>
                val parts = cand?.obj("content")?.arr("parts")
                (parts?.firstOrNull() as? Map<*, *>)?.str("text").orEmpty()
            }
            ApiStyle.ANTHROPIC -> {
                val content = root.arr("content")
                content?.mapNotNull { (it as? Map<*, *>)?.str("text") }?.joinToString("").orEmpty()
            }
            ApiStyle.COHERE_V2 -> {
                val content = root.obj("message")?.arr("content")
                (content?.firstOrNull() as? Map<*, *>)?.str("text").orEmpty()
            }
            ApiStyle.OLLAMA_NATIVE -> {
                root.obj("message")?.str("content").orEmpty()
            }
            ApiStyle.AWS_BEDROCK_CONVERSE -> {
                val content = root.obj("output")?.obj("message")?.arr("content")
                (content?.firstOrNull() as? Map<*, *>)?.str("text").orEmpty()
            }
            ApiStyle.REPLICATE -> {
                val out = root["output"]
                when (out) {
                    is List<*> -> out.joinToString("") { it?.toString().orEmpty() }
                    is String -> out
                    else -> ""
                }
            }
            ApiStyle.OPENAI_COMPAT, ApiStyle.MISTRAL, ApiStyle.AZURE_FOUNDRY -> {
                val choice = root.arr("choices")?.firstOrNull() as? Map<*, *>
                val msg = choice?.obj("message")
                val content = msg?.get("content")
                when (content) {
                    is String -> content
                    is List<*> -> content.mapNotNull { (it as? Map<*, *>)?.str("text") }.joinToString("")
                    else -> ""
                }
            }
        }
    }
}
