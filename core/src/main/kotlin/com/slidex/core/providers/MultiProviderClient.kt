package com.slidex.core.providers

import com.slidex.core.json.MiniJson
import com.slidex.core.json.arr
import com.slidex.core.json.obj
import com.slidex.core.json.str
import com.slidex.core.language.CommandLanguageGate
import com.slidex.core.model.AgentAction
import com.slidex.core.model.ApiStyle
import com.slidex.core.model.AudioCommandResult
import com.slidex.core.model.AuthMode
import com.slidex.core.model.ConnectionTestResult
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderId
import com.slidex.core.model.ProviderSpec
import com.slidex.core.model.ScreenSnapshot
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Normalized adapter implementation covering all 16 non-Chinese cloud providers
 * plus Ollama native and local OpenAI-compatible servers.
 */
class MultiProviderClient(
    private val transport: HttpTransport
) : AgentLlmClient {

    private class HttpStatusException(
        val code: Int,
        val detail: String,
        message: String
    ) : RuntimeException(message)

    // Temporarily skips image attachments when a provider's vision safety screener is down (e.g. NVIDIA NIM 503)
    // so multi-step commands continue immediately using the live Accessibility UI tree.
    private val imageScreeningCooldownUntil = ConcurrentHashMap<ProviderId, Long>()

    private fun normalizeModel(spec: ProviderSpec, rawModel: String): String {
        val trimmed = rawModel.ifBlank { spec.defaultModel }.trim()
        return if (spec.apiStyle == ApiStyle.GEMINI) trimmed.removePrefix("models/") else trimmed
    }

    override suspend fun nextAction(
        config: ProviderConfig,
        command: String,
        snapshot: ScreenSnapshot,
        history: List<String>,
        includeScreenshot: Boolean
    ): AgentAction {
        val spec = ProviderRegistry.get(config.providerId)
        val model = normalizeModel(spec, config.model)
        val url = resolveEndpointUrl(spec, config, model)
        val guard = ProviderPolicyGuard.validate(spec, config, url, model)
        if (!guard.allowed) {
            return AgentAction.Blocked(guard.reason)
        }

        val userPrompt = PromptBuilder.buildUserPrompt(command, snapshot, history)
        val cooldownUntil = imageScreeningCooldownUntil[config.providerId] ?: 0L
        val imageAllowedNow = System.currentTimeMillis() >= cooldownUntil
        val imageBase64 = if (includeScreenshot && spec.supportsVision && imageAllowedNow) {
            snapshot.screenshotJpegBase64
        } else {
            null
        }
        val text = dispatch(spec, config, url, model, PromptBuilder.SYSTEM_PROMPT, userPrompt, imageBase64)
        return ActionJsonParser.parse(text, snapshot)
    }

    override fun supportsSilentAudio(providerId: ProviderId): Boolean =
        providerId == ProviderId.GOOGLE_GEMINI ||
            providerId == ProviderId.OPENAI ||
            providerId == ProviderId.GROQ

    override fun supportsSilentAudio(providerId: ProviderId, model: String): Boolean {
        if (providerId == ProviderId.OPENROUTER) {
            return isOpenRouterAudioCapable(model)
        }
        if (!supportsSilentAudio(providerId)) return false
        if (providerId == ProviderId.GOOGLE_GEMINI && isGemmaModel(model)) return false
        return true
    }

    override fun supportsSingleHopAudioAction(providerId: ProviderId): Boolean =
        providerId == ProviderId.GOOGLE_GEMINI

    override fun supportsSingleHopAudioAction(providerId: ProviderId, model: String): Boolean =
        (providerId == ProviderId.GOOGLE_GEMINI && !isGemmaModel(model)) ||
            (providerId == ProviderId.OPENROUTER && isOpenRouterAudioCapable(model))

    private fun isGemmaModel(model: String): Boolean =
        model.contains("gemma", ignoreCase = true)

    private fun isOpenRouterAudioCapable(model: String): Boolean =
        model.contains("gemini", ignoreCase = true) && !isGemmaModel(model)

    override suspend fun transcribeAudio(
        config: ProviderConfig,
        wavBytes: ByteArray
    ): String? {
        if (wavBytes.size < 100 || wavBytes.size > MAX_AUDIO_BYTES) return null
        val spec = ProviderRegistry.get(config.providerId)
        val rawBase = config.baseUrl.ifBlank { spec.defaultBaseUrl }.trim().trimEnd('/')
        if (config.apiKey.isBlank()) return null

        return when (config.providerId) {
            ProviderId.GOOGLE_GEMINI -> transcribeWithGemini(spec, config, wavBytes)
            ProviderId.OPENAI -> transcribeWithOpenAiCompat(
                spec = spec,
                config = config,
                url = "$rawBase/audio/transcriptions",
                primaryModel = "gpt-4o-mini-transcribe",
                fallbackModel = "whisper-1",
                wavBytes = wavBytes
            )
            ProviderId.GROQ -> transcribeWithOpenAiCompat(
                spec = spec,
                config = config,
                url = "$rawBase/audio/transcriptions",
                primaryModel = "whisper-large-v3-turbo",
                fallbackModel = null,
                wavBytes = wavBytes
            )
            else -> null
        }
    }

    override suspend fun nextActionFromAudio(
        config: ProviderConfig,
        wavBytes: ByteArray,
        snapshot: ScreenSnapshot,
        includeScreenshot: Boolean
    ): AudioCommandResult? {
        if (!supportsSingleHopAudioAction(config.providerId, config.model)) return null
        if (wavBytes.size < 100 || wavBytes.size > MAX_AUDIO_BYTES) return null

        val spec = ProviderRegistry.get(config.providerId)
        val model = normalizeModel(spec, config.model)
        val url = resolveEndpointUrl(spec, config, model)
        val guard = ProviderPolicyGuard.validate(spec, config, url, model)
        if (!guard.allowed) {
            return AudioCommandResult("", AgentAction.Blocked(guard.reason))
        }

        val cooldownUntil = imageScreeningCooldownUntil[config.providerId] ?: 0L
        val imageAllowedNow = System.currentTimeMillis() >= cooldownUntil
        val imageBase64 = if (includeScreenshot && spec.supportsVision && imageAllowedNow) {
            snapshot.screenshotJpegBase64
        } else {
            null
        }
        val audioBase64 = Base64.getEncoder().encodeToString(wavBytes)
        val userPrompt = PromptBuilder.buildUserPrompt("[audio_command]", snapshot, emptyList())
        val text = if (spec.apiStyle == ApiStyle.GEMINI) {
            dispatchGeminiAudio(
                spec = spec,
                config = config,
                url = url,
                model = model,
                systemPrompt = PromptBuilder.AUDIO_SYSTEM_PROMPT,
                userPrompt = userPrompt,
                audioBase64 = audioBase64,
                imageBase64 = imageBase64
            )
        } else {
            dispatchOpenRouterAudio(
                spec = spec,
                config = config,
                url = url,
                model = model,
                systemPrompt = PromptBuilder.AUDIO_SYSTEM_PROMPT,
                userPrompt = userPrompt,
                audioBase64 = audioBase64,
                imageBase64 = imageBase64
            )
        }
        val jsonObj = parseLooseJsonObject(text)
        val transcript = jsonObj?.str("transcript")?.trim().orEmpty()
        val parsed = ActionJsonParser.parse(text, snapshot)
        val usableAction = when {
            parsed is AgentAction.Ignore && parsed.reason in AUDIO_FALLBACK_IGNORE_REASONS -> null
            parsed is AgentAction.Ignore &&
                parsed.reason == "unsupported_language" &&
                transcript.isNotEmpty() &&
                CommandLanguageGate.evaluate(transcript).allowed -> null
            else -> parsed
        }
        if (transcript.isEmpty()) {
            if (usableAction != null && usableAction !is AgentAction.Ignore) {
                val inferred = when (usableAction) {
                    is AgentAction.OpenApp -> "open ${usableAction.appQuery}"
                    is AgentAction.Global -> usableAction.type.name.lowercase().replace('_', ' ')
                    is AgentAction.Done -> "done"
                    else -> "perform screen action"
                }
                return AudioCommandResult(transcript = inferred, action = usableAction)
            }
            return AudioCommandResult("", AgentAction.Ignore("empty_speech"))
        }
        return AudioCommandResult(transcript = transcript, action = usableAction)
    }

    private suspend fun transcribeWithGemini(
        spec: ProviderSpec,
        config: ProviderConfig,
        wavBytes: ByteArray
    ): String {
        val model = normalizeModel(spec, config.model)
        val url = resolveEndpointUrl(spec, config, model)
        val guard = ProviderPolicyGuard.validate(spec, config, url, model)
        if (!guard.allowed) return ""

        val audioBase64 = Base64.getEncoder().encodeToString(wavBytes)
        val parts = listOf<Any?>(
            MiniJson.obj("text" to PromptBuilder.AUDIO_TRANSCRIBE_PROMPT),
            MiniJson.obj(
                "inline_data" to MiniJson.obj(
                    "mime_type" to "audio/wav",
                    "data" to audioBase64
                )
            )
        )
        val isGemini3 = model.contains("gemini-3", ignoreCase = true)
        val isGemini25 = model.contains("gemini-2.5", ignoreCase = true)
        val genConfig = linkedMapOf<String, Any?>(
            "maxOutputTokens" to 128
        )
        if (!isGemini3) genConfig["temperature"] = 0.0
        if (isGemini3) {
            genConfig["thinkingConfig"] = MiniJson.obj("thinkingLevel" to "low")
        } else if (isGemini25 && !model.contains("pro", ignoreCase = true)) {
            genConfig["thinkingConfig"] = MiniJson.obj("thinkingBudget" to 0)
        }
        val body = MiniJson.stringify(
            MiniJson.obj(
                "contents" to MiniJson.arr(MiniJson.obj("role" to "user", "parts" to parts)),
                "generationConfig" to genConfig
            )
        )
        val resp = transport.execute(
            HttpRequest(
                method = "POST",
                url = url,
                headers = mapOf(
                    "Content-Type" to "application/json",
                    "x-goog-api-key" to config.apiKey.trim()
                ),
                body = body,
                timeoutMs = config.timeoutMs.coerceIn(4_000, 12_000)
            )
        )
        if (!resp.isSuccessful) {
            throw buildHttpStatusException(spec, model, resp.code, resp.body, config.apiKey.trim())
        }
        return extractAssistantText(ApiStyle.GEMINI, resp.body).trim().removeSurrounding("\"")
    }

    private suspend fun transcribeWithOpenAiCompat(
        spec: ProviderSpec,
        config: ProviderConfig,
        url: String,
        primaryModel: String,
        fallbackModel: String?,
        wavBytes: ByteArray
    ): String {
        val guard = ProviderPolicyGuard.validate(spec, config, url, primaryModel)
        if (!guard.allowed) return ""

        suspend fun postModel(modelName: String): HttpResponse {
            val boundary = "SlideXBoundary${System.nanoTime()}"
            val bytes = buildMultipartWavBody(boundary, modelName, wavBytes)
            return transport.execute(
                HttpRequest(
                    method = "POST",
                    url = url,
                    headers = mapOf(
                        "Authorization" to "Bearer ${config.apiKey.trim()}",
                        "Content-Type" to "multipart/form-data; boundary=$boundary"
                    ),
                    bodyBytes = bytes,
                    timeoutMs = config.timeoutMs.coerceIn(4_000, 12_000)
                )
            )
        }

        var resp = postModel(primaryModel)
        if (!resp.isSuccessful && fallbackModel != null && (resp.code == 400 || resp.code == 403 || resp.code == 404)) {
            val lower = resp.body.lowercase()
            if (lower.contains("model") ||
                lower.contains("not found") ||
                lower.contains("does not exist") ||
                lower.contains("access") ||
                lower.contains("permission")
            ) {
                resp = postModel(fallbackModel)
            }
        }
        if (!resp.isSuccessful) {
            throw buildHttpStatusException(spec, primaryModel, resp.code, resp.body, config.apiKey.trim())
        }
        val obj = parseLooseJsonObject(resp.body)
        return obj?.str("text")?.trim().orEmpty()
    }

    private suspend fun dispatchGeminiAudio(
        spec: ProviderSpec,
        config: ProviderConfig,
        url: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        audioBase64: String,
        imageBase64: String?
    ): String {
        val parts = mutableListOf<Any?>(
            MiniJson.obj("text" to userPrompt),
            MiniJson.obj(
                "inline_data" to MiniJson.obj(
                    "mime_type" to "audio/wav",
                    "data" to audioBase64
                )
            )
        )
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
        val isGemini25 = model.contains("gemini-2.5", ignoreCase = true)
        val isPro = model.contains("pro", ignoreCase = true)
        val isGemini3 = model.contains("gemini-3", ignoreCase = true)
        val genConfig = linkedMapOf<String, Any?>(
            "maxOutputTokens" to if (isPro || isGemini3) 1024 else 512,
            "responseMimeType" to "application/json"
        )
        if (!isGemini3) genConfig["temperature"] = 0.0
        if (isGemini3) {
            genConfig["thinkingConfig"] = MiniJson.obj("thinkingLevel" to "low")
        } else if (isGemini25 && !isPro) {
            genConfig["thinkingConfig"] = MiniJson.obj("thinkingBudget" to 0)
        } else if (isGemini25 && isPro) {
            genConfig["thinkingConfig"] = MiniJson.obj("thinkingBudget" to 128)
        }
        val body = MiniJson.stringify(
            MiniJson.obj(
                "system_instruction" to MiniJson.obj("parts" to MiniJson.arr(MiniJson.obj("text" to systemPrompt))),
                "contents" to MiniJson.arr(MiniJson.obj("role" to "user", "parts" to parts)),
                "generationConfig" to genConfig
            )
        )
        val resp = transport.execute(
            HttpRequest(
                method = "POST",
                url = url,
                headers = mapOf(
                    "Content-Type" to "application/json",
                    "x-goog-api-key" to config.apiKey.trim()
                ),
                body = body,
                timeoutMs = config.timeoutMs.coerceIn(4_000, 14_000)
            )
        )
        if (!resp.isSuccessful) {
            throw buildHttpStatusException(spec, model, resp.code, resp.body, config.apiKey.trim())
        }
        return extractAssistantText(ApiStyle.GEMINI, resp.body)
    }

    private suspend fun dispatchOpenRouterAudio(
        spec: ProviderSpec,
        config: ProviderConfig,
        url: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        audioBase64: String,
        imageBase64: String?
    ): String {
        val contentParts = mutableListOf<Any?>(
            MiniJson.obj("type" to "text", "text" to userPrompt),
            MiniJson.obj(
                "type" to "input_audio",
                "input_audio" to MiniJson.obj(
                    "data" to audioBase64,
                    "format" to "wav"
                )
            )
        )
        if (!imageBase64.isNullOrBlank()) {
            contentParts.add(
                MiniJson.obj(
                    "type" to "image_url",
                    "image_url" to MiniJson.obj("url" to "data:image/jpeg;base64,$imageBase64")
                )
            )
        }
        val headers = mapOf(
            "Content-Type" to "application/json",
            "Authorization" to "Bearer ${config.apiKey.trim()}",
            "X-Title" to "Slide-X"
        )
        suspend fun postOnce(includeResponseFormat: Boolean): HttpResponse {
            val payload = linkedMapOf<String, Any?>(
                "model" to model,
                "temperature" to 0.0,
                "max_tokens" to 512,
                "messages" to MiniJson.arr(
                    MiniJson.obj("role" to "system", "content" to systemPrompt),
                    MiniJson.obj("role" to "user", "content" to contentParts)
                ),
                "provider" to MiniJson.obj(
                    "allow_fallbacks" to true,
                    "ignore" to ProviderPolicyGuard.OPENROUTER_IGNORED_PROVIDERS
                )
            )
            if (includeResponseFormat) {
                payload["response_format"] = MiniJson.obj("type" to "json_object")
            }
            return transport.execute(
                HttpRequest(
                    method = "POST",
                    url = url,
                    headers = headers,
                    body = MiniJson.stringify(payload),
                    timeoutMs = config.timeoutMs.coerceIn(4_000, 14_000)
                )
            )
        }
        var resp = postOnce(includeResponseFormat = true)
        if (!resp.isSuccessful && (resp.code == 400 || resp.code == 422)) {
            val lower = resp.body.lowercase()
            if (lower.contains("response_format") || lower.contains("json_object") || lower.contains("json mode")) {
                resp = postOnce(includeResponseFormat = false)
            }
        }
        if (!resp.isSuccessful) {
            throw buildHttpStatusException(spec, model, resp.code, resp.body, config.apiKey.trim())
        }
        return extractAssistantText(ApiStyle.OPENAI_COMPAT, resp.body)
    }

    private fun buildMultipartWavBody(
        boundary: String,
        model: String,
        wavBytes: ByteArray
    ): ByteArray {
        val out = ByteArrayOutputStream(wavBytes.size + 512)
        fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.UTF_8))
        fun addTextField(name: String, value: String) {
            writeAscii("--$boundary\r\n")
            writeAscii("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
            writeAscii("$value\r\n")
        }
        addTextField("model", model)
        // Omit fixed "language" so OpenAI/Groq auto-detect English, Hindi, and Hinglish.
        addTextField("prompt", PromptBuilder.WHISPER_MULTILINGUAL_PROMPT)
        addTextField("response_format", "json")
        writeAscii("--$boundary\r\n")
        writeAscii("Content-Disposition: form-data; name=\"file\"; filename=\"command.wav\"\r\n")
        writeAscii("Content-Type: audio/wav\r\n\r\n")
        out.write(wavBytes)
        writeAscii("\r\n--$boundary--\r\n")
        return out.toByteArray()
    }

    private fun parseLooseJsonObject(raw: String): Map<String, Any?>? {
        val stripped = raw.replace("```json", "", ignoreCase = true).replace("```", "").trim()
        val start = stripped.indexOf('{')
        val end = stripped.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            MiniJson.parseObject(stripped.substring(start, end + 1))
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun testConnection(config: ProviderConfig): ConnectionTestResult {
        val start = System.currentTimeMillis()
        val spec = ProviderRegistry.get(config.providerId)
        val model = normalizeModel(spec, config.model)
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - start
            val msg = when (e) {
                is java.net.UnknownHostException -> "No internet or host unreachable for ${spec.displayName}."
                is java.net.SocketTimeoutException -> "Connection timed out for ${spec.displayName}."
                else -> e.message ?: "Connection failed"
            }
            ConnectionTestResult(false, elapsed, msg, model)
        }
    }

    override suspend fun listModels(config: ProviderConfig): List<String> {
        val spec = ProviderRegistry.get(config.providerId)
        val rawBase = config.baseUrl.ifBlank { spec.defaultBaseUrl }.trim().trimEnd('/')

        // Providers without a standard runtime /models listing return their curated vision-only fallback catalog
        if (spec.apiStyle == ApiStyle.AWS_BEDROCK_CONVERSE ||
            spec.apiStyle == ApiStyle.AZURE_FOUNDRY ||
            spec.apiStyle == ApiStyle.REPLICATE
        ) {
            return ModelCapabilityFilter.filterAndSort(spec.suggestedModels, spec.id)
        }

        if (!spec.isLocal && config.apiKey.isBlank()) {
            return ModelCapabilityFilter.filterAndSort(spec.suggestedModels, spec.id)
        }

        val url = when {
            spec.apiStyle == ApiStyle.GEMINI -> "$rawBase/models?pageSize=200"
            spec.apiStyle == ApiStyle.ANTHROPIC -> "$rawBase/models?limit=100"
            spec.apiStyle == ApiStyle.COHERE_V2 -> "$rawBase/models?page_size=100"
            spec.apiStyle == ApiStyle.OLLAMA_NATIVE -> "$rawBase/api/tags"
            spec.id == ProviderId.OPENROUTER -> "$rawBase/models?input_modalities=image"
            else -> "$rawBase/models"
        }

        val guard = ProviderPolicyGuard.validate(spec, config, url, spec.defaultModel)
        if (!guard.allowed) {
            return ModelCapabilityFilter.filterAndSort(spec.suggestedModels, spec.id)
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
                return ModelCapabilityFilter.filterAndSort(spec.suggestedModels, spec.id)
            }
            val parsed = if (spec.apiStyle == ApiStyle.OLLAMA_NATIVE) {
                parseOllamaVisionModels(rawBase, headers, resp.body)
            } else {
                parseModelList(spec, resp.body)
            }
            if (parsed.isNotEmpty()) parsed else ModelCapabilityFilter.filterAndSort(spec.suggestedModels, spec.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ModelCapabilityFilter.filterAndSort(spec.suggestedModels, spec.id)
        }
    }

    private suspend fun parseOllamaVisionModels(
        rawBase: String,
        headers: Map<String, String>,
        tagsBody: String
    ): List<String> {
        val root = MiniJson.parseObject(tagsBody)
        val installed = root.arr("models").orEmpty().mapNotNull { entry ->
            val obj = entry as? Map<*, *> ?: return@mapNotNull null
            (obj.str("name") ?: obj.str("model"))?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()

        // Skip policy-blocked or obviously non-vision/embed/guard models before querying /api/show
        val probeCandidates = installed.filter {
            ModelCapabilityFilter.isVisionAgentCapable(
                it,
                providerId = ProviderId.OLLAMA_LOCAL,
                hasVerifiedVisionMetadata = true
            )
        }
        if (probeCandidates.isEmpty()) return emptyList()

        if (probeCandidates.size > 30) {
            return ModelCapabilityFilter.filterAndSort(probeCandidates, ProviderId.OLLAMA_LOCAL)
        }

        val verified = mutableListOf<String>()
        for (modelName in probeCandidates) {
            val hasVision = try {
                val showResp = transport.execute(
                    HttpRequest(
                        method = "POST",
                        url = "$rawBase/api/show",
                        headers = headers + ("Content-Type" to "application/json"),
                        body = MiniJson.stringify(MiniJson.obj("model" to modelName)),
                        timeoutMs = 2_500
                    )
                )
                if (!showResp.isSuccessful) {
                    ModelCapabilityFilter.isVisionAgentCapable(modelName, ProviderId.OLLAMA_LOCAL)
                } else {
                    val info = MiniJson.parseObject(showResp.body)
                    val caps = info.arr("capabilities")?.mapNotNull { it?.toString()?.lowercase() }.orEmpty()
                    if (caps.isNotEmpty()) {
                        caps.contains("vision")
                    } else {
                        ModelCapabilityFilter.isVisionAgentCapable(modelName, ProviderId.OLLAMA_LOCAL)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ModelCapabilityFilter.isVisionAgentCapable(modelName, ProviderId.OLLAMA_LOCAL)
            }
            if (hasVision) verified.add(modelName)
        }
        return verified.distinct().sortedBy { it.lowercase() }
    }

    private fun parseModelList(spec: ProviderSpec, responseBody: String): List<String> {
        val root = MiniJson.parseObject(responseBody)
        val accepted = mutableListOf<String>()
        when (spec.apiStyle) {
            ApiStyle.GEMINI -> {
                root.arr("models").orEmpty().forEach { entry ->
                    val obj = entry as? Map<*, *> ?: return@forEach
                    val methods = obj.arr("supportedGenerationMethods")?.mapNotNull { it?.toString() }.orEmpty()
                    if (methods.isNotEmpty() && !methods.contains("generateContent")) return@forEach
                    val id = obj.str("name")?.removePrefix("models/") ?: return@forEach
                    if (ModelCapabilityFilter.isVisionAgentCapable(id, spec.id)) {
                        accepted.add(id)
                    }
                }
            }
            ApiStyle.COHERE_V2 -> {
                root.arr("models").orEmpty().forEach { entry ->
                    val obj = entry as? Map<*, *> ?: return@forEach
                    val endpoints = obj.arr("endpoints")?.mapNotNull { it?.toString() }.orEmpty()
                    if (endpoints.isNotEmpty() && !endpoints.contains("chat")) return@forEach
                    val id = obj.str("name") ?: obj.str("id") ?: return@forEach
                    if (ModelCapabilityFilter.isVisionAgentCapable(id, spec.id)) {
                        accepted.add(id)
                    }
                }
            }
            ApiStyle.OLLAMA_NATIVE -> {
                root.arr("models").orEmpty().forEach { entry ->
                    val obj = entry as? Map<*, *> ?: return@forEach
                    val id = obj.str("name") ?: obj.str("model") ?: return@forEach
                    if (ModelCapabilityFilter.isVisionAgentCapable(id, spec.id)) {
                        accepted.add(id)
                    }
                }
            }
            else -> {
                root.arr("data").orEmpty().forEach { entry ->
                    val obj = entry as? Map<*, *> ?: return@forEach
                    val id = obj.str("id") ?: obj.str("name") ?: return@forEach

                    // Prefer authoritative runtime vision metadata when exposed by the provider API
                    val arch = obj.obj("architecture")
                    val inputMods = arch?.arr("input_modalities")?.mapNotNull { it?.toString()?.lowercase() }
                    val outputMods = arch?.arr("output_modalities")?.mapNotNull { it?.toString()?.lowercase() }
                    val caps = obj.obj("capabilities")
                    val visionCap = caps?.get("vision") as? Boolean

                    val keep = when {
                        inputMods != null -> {
                            val hasImageIn = inputMods.contains("image")
                            val hasTextOut = outputMods.isNullOrEmpty() || outputMods.contains("text")
                            hasImageIn && hasTextOut &&
                                ModelCapabilityFilter.isVisionAgentCapable(id, spec.id, hasVerifiedVisionMetadata = true)
                        }
                        visionCap != null -> {
                            visionCap &&
                                ModelCapabilityFilter.isVisionAgentCapable(id, spec.id, hasVerifiedVisionMetadata = true)
                        }
                        else -> ModelCapabilityFilter.isVisionAgentCapable(id, spec.id)
                    }
                    if (keep) accepted.add(id)
                }
            }
        }
        return accepted.distinct().sortedBy { it.lowercase() }
    }

    internal fun resolveEndpointUrl(spec: ProviderSpec, config: ProviderConfig, model: String): String {
        val rawBase = config.baseUrl.ifBlank { spec.defaultBaseUrl }.trim().trimEnd('/')
        return when (spec.apiStyle) {
            ApiStyle.GEMINI -> "$rawBase/models/$model:generateContent"
            ApiStyle.ANTHROPIC -> "$rawBase/messages"
            ApiStyle.COHERE_V2 -> "$rawBase/chat"
            ApiStyle.PERPLEXITY_RESPONSES -> "$rawBase/responses"
            ApiStyle.OLLAMA_NATIVE -> "$rawBase/api/chat"
            ApiStyle.REPLICATE -> "$rawBase/models/$model/predictions"
            ApiStyle.AZURE_FOUNDRY -> {
                val ver = config.azureApiVersion.ifBlank { "2024-10-21" }
                "$rawBase/openai/deployments/$model/chat/completions?api-version=$ver"
            }
            ApiStyle.AWS_BEDROCK_CONVERSE -> {
                val region = config.region.ifBlank { "us-east-1" }.trim()
                val defaultRegionalBase = "https://bedrock-runtime.$region.amazonaws.com"
                val isDefaultRegionalHost = AWS_BEDROCK_REGIONAL_BASE_REGEX.matches(rawBase)
                val base = if (rawBase.isNotBlank() && !isDefaultRegionalHost) rawBase else defaultRegionalBase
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

        suspend fun sendOnce(
            includeImage: Boolean,
            includeResponseFormat: Boolean,
            includeReasoningEffort: Boolean,
            retries: Int
        ): String {
            val body = buildRequestBody(
                spec = spec,
                model = model,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                imageBase64 = if (includeImage) imageBase64 else null,
                includeResponseFormat = includeResponseFormat,
                includeReasoningEffort = includeReasoningEffort
            )
            val response = transport.executeWithRetry(
                HttpRequest(
                    method = "POST",
                    url = url,
                    headers = headers,
                    body = body,
                    timeoutMs = config.timeoutMs.coerceIn(4_000, 18_000)
                ),
                maxRetries = retries
            )
            if (!response.isSuccessful) {
                throw buildHttpStatusException(spec, model, response.code, response.body, config.apiKey.trim())
            }
            return extractAssistantText(spec.apiStyle, response.body)
        }

        val hasImage = !imageBase64.isNullOrBlank()
        // Cap POST action retries to 1 (and 0 on fallbacks) so a single step never spirals into 9 hung HTTP calls.
        val primaryRetries = config.maxRetries.coerceIn(0, 1)
        return try {
            sendOnce(
                includeImage = hasImage,
                includeResponseFormat = true,
                includeReasoningEffort = true,
                retries = primaryRetries
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            // Fallback 1: Drop optional response_format or reasoning_effort when a model/server rejects them
            val dropFormat = isResponseFormatUnsupported(e)
            val dropReasoning = isReasoningEffortUnsupported(e)
            if (dropFormat || dropReasoning) {
                try {
                    return sendOnce(
                        includeImage = hasImage,
                        includeResponseFormat = !dropFormat,
                        includeReasoningEffort = !dropReasoning,
                        retries = 0
                    )
                } catch (e2: CancellationException) {
                    throw e2
                } catch (e2: HttpStatusException) {
                    if (hasImage && shouldFallbackToTreeOnly(e2)) {
                        if (isImageSafetyScreeningOutage(e2)) {
                            imageScreeningCooldownUntil[spec.id] = System.currentTimeMillis() + IMAGE_SCREENING_COOLDOWN_MS
                        }
                        return sendOnce(
                            includeImage = false,
                            includeResponseFormat = !dropFormat,
                            includeReasoningEffort = !dropReasoning,
                            retries = 0
                        )
                    }
                    throw e2
                }
            }
            // Fallback 2: If upstream image safety screening (e.g. NVIDIA NIM 503) or image input fails,
            // fall back cleanly to the live Accessibility UI tree so the command still runs on screen.
            if (hasImage && shouldFallbackToTreeOnly(e)) {
                if (isImageSafetyScreeningOutage(e)) {
                    imageScreeningCooldownUntil[spec.id] = System.currentTimeMillis() + IMAGE_SCREENING_COOLDOWN_MS
                }
                return sendOnce(
                    includeImage = false,
                    includeResponseFormat = true,
                    includeReasoningEffort = true,
                    retries = 0
                )
            }
            throw e
        }
    }

    private fun isResponseFormatUnsupported(e: HttpStatusException): Boolean {
        if (e.code != 400 && e.code != 422) return false
        val lower = e.detail.lowercase()
        return lower.contains("response_format") ||
            lower.contains("json_object") ||
            lower.contains("responsemimetype") ||
            lower.contains("json mode") ||
            lower.contains("developer instruction") ||
            lower.contains("system_instruction")
    }

    private fun isReasoningEffortUnsupported(e: HttpStatusException): Boolean {
        if (e.code != 400 && e.code != 422) return false
        val lower = e.detail.lowercase()
        return lower.contains("reasoning_effort") || lower.contains("reasoning effort")
    }

    private fun isImageSafetyScreeningOutage(e: HttpStatusException): Boolean {
        if (e.code !in setOf(502, 503, 504)) return false
        val lower = e.detail.lowercase()
        return lower.contains("content safety") || lower.contains("safety screening") || lower.contains("screening")
    }

    private fun shouldFallbackToTreeOnly(e: HttpStatusException): Boolean {
        val lower = e.detail.lowercase()
        if (e.code in setOf(502, 503, 504)) {
            return lower.contains("content safety") ||
                lower.contains("safety screening") ||
                lower.contains("screening") ||
                lower.contains("image") ||
                lower.contains("vision") ||
                lower.contains("multimodal") ||
                lower.contains("temporarily unavailable")
        }
        if (e.code in setOf(400, 415, 422)) {
            return lower.contains("image") ||
                lower.contains("vision") ||
                lower.contains("multimodal") ||
                lower.contains("content safety")
        }
        return false
    }

    private fun buildHttpStatusException(
        spec: ProviderSpec,
        model: String,
        code: Int,
        rawBody: String,
        apiKey: String
    ): HttpStatusException {
        val redactedRaw = redactSecrets(rawBody.replace(Regex("\\s+"), " ").take(240), apiKey)
        val extractedMsg = extractReadableErrorDetail(rawBody)?.let {
            redactSecrets(it.replace(Regex("\\s+"), " "), apiKey).take(160)
        }.orEmpty()
        val detail = extractedMsg.ifBlank { redactedRaw }
        val lower = detail.lowercase()
        val isAuthFailure = code == 401 ||
            ((code == 400 || code == 403) && (
                lower.contains("api key") ||
                    lower.contains("api_key") ||
                    lower.contains("apikey") ||
                    lower.contains("invalid key") ||
                    lower.contains("incorrect api key") ||
                    lower.contains("unauthorized") ||
                    lower.contains("unauthenticated") ||
                    lower.contains("invalid credentials") ||
                    lower.contains("authentication")
                ))
        val friendlyMessage = when {
            isAuthFailure -> if (detail.isNotBlank()) {
                "Invalid API key for ${spec.displayName}: $detail"
            } else {
                "Invalid API key for ${spec.displayName}. Please check your key."
            }
            code == 429 || lower.contains("insufficient_quota") ->
                "Rate limit or quota reached for ${spec.displayName}: $detail"
            code == 404 || (code == 400 && lower.contains("model") && lower.contains("not found")) ->
                "Model \"$model\" not found on ${spec.displayName}: $detail"
            else -> "HTTP $code from ${spec.displayName}: $detail"
        }
        return HttpStatusException(code = code, detail = redactedRaw, message = friendlyMessage)
    }

    private fun extractReadableErrorDetail(rawBody: String): String? {
        val root = try {
            MiniJson.parseObject(rawBody)
        } catch (_: Exception) {
            return null
        }
        val nestedErr = root.obj("error")
        val direct = nestedErr?.str("message")
            ?: root.str("error")
            ?: root.str("message")
            ?: root.str("detail")
            ?: nestedErr?.str("status")
        return direct?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun redactSecrets(raw: String, apiKey: String): String {
        var out = raw
        if (apiKey.length >= 6) {
            out = out.replace(apiKey, "[REDACTED]")
        }
        out = out.replace(Regex("(?i)(bearer\\s+)[A-Za-z0-9._\\-+/=]+"), "$1[REDACTED]")
        out = out.replace(Regex("\\b(AIza[0-9A-Za-z\\-_]{20,}|sk-[0-9A-Za-z\\-_]{16,}|gsk_[0-9A-Za-z\\-_]{16,}|hf_[0-9A-Za-z\\-_]{16,})\\b"), "[REDACTED]")
        return out
    }

    private fun buildRequestBody(
        spec: ProviderSpec,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        imageBase64: String?,
        includeResponseFormat: Boolean = true,
        includeReasoningEffort: Boolean = true
    ): String {
        val payload: Map<String, Any?> = when (spec.apiStyle) {
            ApiStyle.GEMINI -> {
                val isGemma = isGemmaModel(model)
                val useStrictGeminiJson = includeResponseFormat && !isGemma
                val effectivePrompt = if (useStrictGeminiJson) userPrompt else "$systemPrompt\n\n$userPrompt"
                val parts = mutableListOf<Any?>(MiniJson.obj("text" to effectivePrompt))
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
                val isGemini25 = !isGemma && model.contains("gemini-2.5", ignoreCase = true)
                val isPro = !isGemma && model.contains("pro", ignoreCase = true)
                val isGemini3 = !isGemma && model.contains("gemini-3", ignoreCase = true)
                val maxOut = if (isPro || isGemini3) 1024 else 512
                val genConfig = linkedMapOf<String, Any?>(
                    "maxOutputTokens" to maxOut
                )
                if (useStrictGeminiJson) {
                    genConfig["responseMimeType"] = "application/json"
                }
                if (!isGemini3) {
                    // Gemini 3.x deprecates/ignores temperature; omit for clean future-proof requests.
                    genConfig["temperature"] = 0.0
                }
                // Minimize hidden reasoning latency so JSON output never starves/truncates
                if (isGemini3) {
                    // Gemini 3.x uses thinkingLevel (avoid "minimal" since models like gemini-3.8-flash reject it)
                    genConfig["thinkingConfig"] = MiniJson.obj("thinkingLevel" to "low")
                } else if (isGemini25 && !isPro) {
                    genConfig["thinkingConfig"] = MiniJson.obj("thinkingBudget" to 0)
                } else if (isGemini25 && isPro) {
                    genConfig["thinkingConfig"] = MiniJson.obj("thinkingBudget" to 128)
                }
                val reqMap = linkedMapOf<String, Any?>(
                    "contents" to MiniJson.arr(MiniJson.obj("role" to "user", "parts" to parts)),
                    "generationConfig" to genConfig
                )
                if (useStrictGeminiJson) {
                    reqMap["system_instruction"] = MiniJson.obj("parts" to MiniJson.arr(MiniJson.obj("text" to systemPrompt)))
                }
                reqMap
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
                val isClaude5 = Regex("claude-(?:haiku|sonnet|opus|fable)-5", RegexOption.IGNORE_CASE).containsMatchIn(model)
                val isClaude45Plus = isClaude5 || Regex("claude-(?:haiku|sonnet|opus)-4[.-][5-9]", RegexOption.IGNORE_CASE).containsMatchIn(model)
                val body = linkedMapOf<String, Any?>(
                    "model" to model,
                    "max_tokens" to if (isClaude5) 1024 else 512,
                    "system" to systemPrompt,
                    "messages" to MiniJson.arr(MiniJson.obj("role" to "user", "content" to content))
                )
                // Claude 5.x (and 4.5+ adaptive thinking) rejects temperature with HTTP 400.
                if (!isClaude45Plus) {
                    body["temperature"] = 0.0
                }
                body
            }

            ApiStyle.COHERE_V2 -> {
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
                MiniJson.obj(
                    "model" to model,
                    "temperature" to 0.0,
                    "max_tokens" to 512,
                    "messages" to MiniJson.arr(
                        MiniJson.obj("role" to "system", "content" to systemPrompt),
                        MiniJson.obj("role" to "user", "content" to userContent)
                    )
                )
            }

            ApiStyle.PERPLEXITY_RESPONSES -> {
                val content = mutableListOf<Any?>(
                    MiniJson.obj("type" to "input_text", "text" to userPrompt)
                )
                if (!imageBase64.isNullOrBlank()) {
                    content.add(
                        MiniJson.obj(
                            "type" to "input_image",
                            "image_url" to "data:image/jpeg;base64,$imageBase64"
                        )
                    )
                }
                MiniJson.obj(
                    "model" to model,
                    "instructions" to systemPrompt,
                    "max_output_tokens" to 512,
                    "input" to MiniJson.arr(
                        MiniJson.obj("role" to "user", "content" to content)
                    )
                )
            }

            ApiStyle.OLLAMA_NATIVE -> {
                val msg = linkedMapOf<String, Any?>("role" to "user", "content" to userPrompt)
                if (!imageBase64.isNullOrBlank()) {
                    msg["images"] = listOf(imageBase64)
                }
                MiniJson.obj(
                    "model" to model,
                    "stream" to false,
                    "format" to "json",
                    "options" to MiniJson.obj("temperature" to 0.0, "num_predict" to 512),
                    "messages" to MiniJson.arr(
                        MiniJson.obj("role" to "system", "content" to systemPrompt),
                        msg
                    )
                )
            }

            ApiStyle.AWS_BEDROCK_CONVERSE -> MiniJson.obj(
                "system" to MiniJson.arr(MiniJson.obj("text" to systemPrompt)),
                "inferenceConfig" to MiniJson.obj("maxTokens" to 512, "temperature" to 0.0),
                "messages" to MiniJson.arr(
                    MiniJson.obj(
                        "role" to "user",
                        "content" to buildBedrockContent(userPrompt, imageBase64)
                    )
                )
            )

            ApiStyle.REPLICATE -> {
                val isGoogleModel = model.startsWith("google/", ignoreCase = true)
                val isAnthropicModel = model.startsWith("anthropic/", ignoreCase = true)
                val isClaude5 = isAnthropicModel && Regex("claude-(?:haiku|sonnet|opus|fable)-5", RegexOption.IGNORE_CASE).containsMatchIn(model)
                val inputMap = when {
                    isGoogleModel -> linkedMapOf<String, Any?>(
                        "system_instruction" to systemPrompt,
                        "prompt" to userPrompt,
                        "max_output_tokens" to 1024,
                        "thinking_level" to "none"
                    )
                    isAnthropicModel -> linkedMapOf<String, Any?>(
                        "system_prompt" to systemPrompt,
                        "prompt" to userPrompt,
                        "max_tokens" to 1024,
                        "effort" to "low"
                    ).apply {
                        if (!isClaude5) put("temperature", 0.0)
                    }
                    else -> linkedMapOf<String, Any?>(
                        "system_prompt" to systemPrompt,
                        "prompt" to userPrompt,
                        "temperature" to 0.0,
                        "max_tokens" to 512
                    )
                }
                if (!imageBase64.isNullOrBlank()) {
                    val dataUri = "data:image/jpeg;base64,$imageBase64"
                    if (isGoogleModel) {
                        inputMap["images"] = listOf(dataUri)
                    } else {
                        inputMap["image"] = dataUri
                    }
                }
                MiniJson.obj("input" to inputMap)
            }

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

                val isOpenAiReasoning = (spec.id == ProviderId.OPENAI || spec.apiStyle == ApiStyle.AZURE_FOUNDRY) &&
                    Regex("^(?:o[134](?:-|$)|gpt-5(?:[.\\-]|$)|gpt-6(?:[.\\-]|$))", RegexOption.IGNORE_CASE).containsMatchIn(model)
                val map = linkedMapOf<String, Any?>(
                    "messages" to MiniJson.arr(
                        MiniJson.obj("role" to "system", "content" to systemPrompt),
                        MiniJson.obj("role" to "user", "content" to userContent)
                    )
                )
                if (isOpenAiReasoning) {
                    map["max_completion_tokens"] = 1024
                    if (includeReasoningEffort) {
                        map["reasoning_effort"] = "low"
                    }
                } else {
                    map["temperature"] = 0.0
                    map["max_tokens"] = 512
                }
                if (spec.apiStyle != ApiStyle.AZURE_FOUNDRY) {
                    map["model"] = model
                }
                if (includeResponseFormat && spec.id != ProviderId.PERPLEXITY && spec.apiStyle != ApiStyle.MISTRAL) {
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
                val parts = cand?.obj("content")?.arr("parts").orEmpty()
                // Skip Gemini thinking parts ("thought": true) so we always extract the final JSON answer
                val answerParts = parts.mapNotNull { entry ->
                    val part = entry as? Map<*, *> ?: return@mapNotNull null
                    if (part["thought"] == true) return@mapNotNull null
                    part.str("text")
                }
                if (answerParts.isNotEmpty()) {
                    answerParts.joinToString("")
                } else {
                    (parts.firstOrNull() as? Map<*, *>)?.str("text").orEmpty()
                }
            }
            ApiStyle.ANTHROPIC -> {
                val content = root.arr("content")
                content?.mapNotNull { entry ->
                    val block = entry as? Map<*, *> ?: return@mapNotNull null
                    val blockType = block.str("type")
                    if (blockType == null || blockType == "text") block.str("text") else null
                }?.joinToString("").orEmpty()
            }
            ApiStyle.COHERE_V2 -> {
                val content = root.obj("message")?.arr("content")
                (content?.firstOrNull() as? Map<*, *>)?.str("text").orEmpty()
            }
            ApiStyle.PERPLEXITY_RESPONSES -> {
                val direct = root.str("output_text")?.takeIf { it.isNotBlank() }
                if (direct != null) {
                    direct
                } else {
                    val outItems = root.arr("output").orEmpty()
                    val chunks = mutableListOf<String>()
                    for (entry in outItems) {
                        val msg = entry as? Map<*, *> ?: continue
                        val content = msg.arr("content").orEmpty()
                        for (part in content) {
                            val obj = part as? Map<*, *> ?: continue
                            val txt = obj.str("text")
                            val partType = obj.str("type")
                            if (!txt.isNullOrEmpty() && (partType == "output_text" || partType == "text" || partType == null)) {
                                chunks.add(txt)
                            }
                        }
                    }
                    chunks.joinToString("")
                }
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

    private companion object {
        const val IMAGE_SCREENING_COOLDOWN_MS = 15_000L
        const val MAX_AUDIO_BYTES = 4 * 1024 * 1024
        val AUDIO_FALLBACK_IGNORE_REASONS = setOf(
            "invalid_model_output",
            "invalid_json",
            "unknown_action",
            "empty_app",
            "unknown_global"
        )
        val AWS_BEDROCK_REGIONAL_BASE_REGEX = Regex(
            "^https://bedrock-runtime\\.[a-z0-9-]+\\.amazonaws\\.com$",
            RegexOption.IGNORE_CASE
        )
    }
}
