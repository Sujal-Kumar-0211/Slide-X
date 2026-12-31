package com.slidex.core.providers

import com.slidex.core.model.ApiStyle
import com.slidex.core.model.AuthMode
import com.slidex.core.model.LatencyTier
import com.slidex.core.model.ProviderId
import com.slidex.core.model.ProviderSpec

/**
 * Vision-only registry of 16 non-Chinese cloud providers + Ollama + OpenAI-compatible local servers.
 * Every defaultModel and suggestedModel is strictly verified for multimodal vision input
 * (image -> text/JSON action control) and active non-retired availability (Dec 2026 audit).
 */
object ProviderRegistry {

    val all: List<ProviderSpec> = listOf(
        ProviderSpec(
            id = ProviderId.GOOGLE_GEMINI,
            displayName = "Google Gemini",
            apiStyle = ApiStyle.GEMINI,
            authMode = AuthMode.GEMINI_KEY,
            defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
            defaultModel = "gemini-3.8-flash",
            suggestedModels = listOf(
                "gemini-3.8-flash",
                "gemini-3.5-flash-lite",
                "gemini-3.6-flash",
                "gemini-3-flash-preview",
                "gemini-3.1-pro-preview"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.ULTRA_FAST,
            allowedDomains = setOf("generativelanguage.googleapis.com"),
            notes = "Fast Gemini 3 multimodal vision + JSON screen control. Text-only & retired models excluded."
        ),
        ProviderSpec(
            id = ProviderId.GROQ,
            displayName = "Groq",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "meta-models/muse-spark-open",
            suggestedModels = listOf(
                "meta-models/muse-spark-open"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.ULTRA_FAST,
            allowedDomains = setOf("api.groq.com"),
            notes = "Limited-preview vision model on Groq (text-only & retired Llama 4 Scout/Maverick removed)."
        ),
        ProviderSpec(
            id = ProviderId.OPENAI,
            displayName = "OpenAI",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-5.4-mini",
            suggestedModels = listOf(
                "gpt-5.4-mini",
                "gpt-5.4-nano",
                "gpt-5.4",
                "gpt-4.1-mini",
                "gpt-4.1"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.openai.com"),
            notes = "Active vision + JSON models only (text-only o3-mini & retired/retiring snapshots removed)."
        ),
        ProviderSpec(
            id = ProviderId.ANTHROPIC,
            displayName = "Anthropic",
            apiStyle = ApiStyle.ANTHROPIC,
            authMode = AuthMode.ANTHROPIC_KEY,
            defaultBaseUrl = "https://api.anthropic.com/v1",
            defaultModel = "claude-haiku-5-5",
            suggestedModels = listOf(
                "claude-haiku-5-5",
                "claude-sonnet-5-6",
                "claude-opus-5-6",
                "claude-fable-5-2",
                "claude-haiku-4-5"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.anthropic.com"),
            notes = "Active Claude native-vision models (retired 3.x / 4.1 / Sonnet 4.5 removed)."
        ),
        ProviderSpec(
            id = ProviderId.NVIDIA,
            displayName = "NVIDIA APIs (NIM)",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
            defaultModel = "nvidia/nemotron-3.5-super-vl-120b-a12b",
            suggestedModels = listOf(
                "nvidia/nemotron-3.5-super-vl-120b-a12b",
                "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning",
                "meta/llama-3.2-11b-vision-instruct",
                "meta/llama-3.2-90b-vision-instruct",
                "mistralai/mistral-small-3.1-24b-instruct-2503"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("integrate.api.nvidia.com"),
            notes = "Multimodal vision NIM models only (text-only Nemotron/Llama, OCR & embed models removed)."
        ),
        ProviderSpec(
            id = ProviderId.MISTRAL,
            displayName = "Mistral AI",
            apiStyle = ApiStyle.MISTRAL,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.mistral.ai/v1",
            defaultModel = "mistral-small-2506",
            suggestedModels = listOf(
                "mistral-small-2506",
                "mistral-medium-2508",
                "mistral-large-4-0",
                "ministral-3b-2512",
                "ministral-8b-2512",
                "ministral-14b-2512"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.mistral.ai"),
            notes = "Verified capabilities.vision=true models only (deprecated Pixtral & text-only models removed)."
        ),
        ProviderSpec(
            id = ProviderId.COHERE,
            displayName = "Cohere",
            apiStyle = ApiStyle.COHERE_V2,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.cohere.com/v2",
            defaultModel = "command-a-vision-07-2025",
            suggestedModels = listOf(
                "command-a-vision-07-2025"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.BALANCED,
            allowedDomains = setOf("api.cohere.com"),
            notes = "Native v2 vision chat via image_url blocks (text-only Command A/R models removed)."
        ),
        ProviderSpec(
            id = ProviderId.XAI,
            displayName = "xAI",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.x.ai/v1",
            defaultModel = "grok-4.3",
            suggestedModels = listOf(
                "grok-4.3",
                "grok-4.7"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.x.ai"),
            notes = "Active Grok 4 multimodal vision models (retired Grok 2/3 & image-gen models removed)."
        ),
        ProviderSpec(
            id = ProviderId.TOGETHER,
            displayName = "Together AI",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.together.xyz/v1",
            defaultModel = "meta-llama/Llama-4-Scout-17B-16E-Instruct",
            suggestedModels = listOf(
                "meta-llama/Llama-4-Scout-17B-16E-Instruct",
                "meta-llama/Llama-4-Maverick-17B-128E-Instruct",
                "google/gemma-4-31B-it",
                "google/gemma-4-26B-A4B-it",
                "google/gemma-4-E4B-it",
                "nvidia/NVIDIA-Nemotron-3.5-Super-VL"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.together.xyz"),
            notes = "Vision-language models only (text-only Llama 3.1/3.3 removed)."
        ),
        ProviderSpec(
            id = ProviderId.FIREWORKS,
            displayName = "Fireworks AI",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.fireworks.ai/inference/v1",
            defaultModel = "accounts/fireworks/models/gemma-4-31b-it",
            suggestedModels = listOf(
                "accounts/fireworks/models/gemma-4-31b-it",
                "accounts/fireworks/models/llama4-scout-instruct-basic",
                "accounts/fireworks/models/llama4-maverick-instruct-basic"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.ULTRA_FAST,
            allowedDomains = setOf("api.fireworks.ai"),
            notes = "Native vision-language models only (text-only Llama 3.3 & Mixtral removed)."
        ),
        ProviderSpec(
            id = ProviderId.PERPLEXITY,
            displayName = "Perplexity",
            apiStyle = ApiStyle.PERPLEXITY_RESPONSES,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.perplexity.ai/v1",
            defaultModel = "openai/gpt-6-luna",
            suggestedModels = listOf(
                "openai/gpt-6-luna",
                "openai/gpt-6.1-terra"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.perplexity.ai"),
            notes = "Uses Agent API (/v1/responses) with input_image support. Legacy Sonar chat models removed."
        ),
        ProviderSpec(
            id = ProviderId.AWS_BEDROCK,
            displayName = "Amazon Bedrock / AWS AI",
            apiStyle = ApiStyle.AWS_BEDROCK_CONVERSE,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://bedrock-runtime.us-east-1.amazonaws.com",
            defaultModel = "us.anthropic.claude-haiku-4-5-20251001-v1:0",
            suggestedModels = listOf(
                "us.anthropic.claude-haiku-4-5-20251001-v1:0",
                "us.anthropic.claude-sonnet-4-6",
                "us.anthropic.claude-sonnet-5",
                "us.amazon.nova-2-lite-v1:0",
                "amazon.nova-lite-v1:0",
                "amazon.nova-pro-v1:0",
                "us.meta.llama3-2-11b-instruct-v1:0"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.BALANCED,
            allowedDomains = setOf("amazonaws.com"),
            notes = "Converse API vision models only (text-only Nova Micro, Llama 3.3 & Mistral Large 2407 removed)."
        ),
        ProviderSpec(
            id = ProviderId.AZURE_FOUNDRY,
            displayName = "Microsoft Azure OpenAI / Foundry",
            apiStyle = ApiStyle.AZURE_FOUNDRY,
            authMode = AuthMode.AZURE_API_KEY,
            defaultBaseUrl = "https://YOUR-RESOURCE.openai.azure.com",
            defaultModel = "gpt-5.4-mini",
            suggestedModels = listOf(
                "gpt-5.4-mini",
                "gpt-5.4-nano",
                "gpt-5.4",
                "gpt-4.1-mini",
                "gpt-4.1"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("openai.azure.com", "services.ai.azure.com", "cognitiveservices.azure.com"),
            notes = "Enter your Azure resource URL & vision deployment name (retired snapshots removed)."
        ),
        ProviderSpec(
            id = ProviderId.HUGGING_FACE,
            displayName = "Hugging Face Inference",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://router.huggingface.co/v1",
            defaultModel = "google/gemma-4-31B-it",
            suggestedModels = listOf(
                "google/gemma-4-31B-it",
                "google/gemma-3-27b-it",
                "meta-llama/Llama-3.2-11B-Vision-Instruct",
                "meta-llama/Llama-3.2-90B-Vision-Instruct",
                "meta-llama/Llama-4-Scout-17B-16E-Instruct",
                "mistralai/Mistral-Small-3.2-24B-Instruct-2506"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.BALANCED,
            allowedDomains = setOf("router.huggingface.co", "api-inference.huggingface.co"),
            notes = "Verified image-input router models only (text-only Llama/Mistral removed)."
        ),
        ProviderSpec(
            id = ProviderId.REPLICATE,
            displayName = "Replicate",
            apiStyle = ApiStyle.REPLICATE,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.replicate.com/v1",
            defaultModel = "google/gemini-3.5-flash",
            suggestedModels = listOf(
                "google/gemini-3.5-flash",
                "google/gemini-3.1-pro",
                "anthropic/claude-sonnet-5",
                "anthropic/claude-opus-4.7",
                "anthropic/claude-fable-5.2"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.BALANCED,
            allowedDomains = setOf("api.replicate.com"),
            notes = "Official Replicate vision models with image/images input & sync Prefer: wait header."
        ),
        ProviderSpec(
            id = ProviderId.OPENROUTER,
            displayName = "OpenRouter",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "google/gemini-3.8-flash",
            suggestedModels = listOf(
                "google/gemini-3.8-flash",
                "google/gemini-3.5-flash-lite",
                "google/gemini-3.1-pro-preview",
                "openai/gpt-5.4-mini",
                "openai/gpt-5.4",
                "openai/gpt-4.1-mini",
                "anthropic/claude-haiku-5.5",
                "anthropic/claude-sonnet-5.6",
                "mistralai/mistral-small-2506",
                "x-ai/grok-4.3"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("openrouter.ai"),
            notes = "Queries ?input_modalities=image and verifies text output. Text-only & image-gen excluded."
        ),
        ProviderSpec(
            id = ProviderId.OLLAMA_LOCAL,
            displayName = "Ollama (Local / LAN)",
            apiStyle = ApiStyle.OLLAMA_NATIVE,
            authMode = AuthMode.OPTIONAL_BEARER,
            defaultBaseUrl = "http://192.168.1.10:11434",
            defaultModel = "gemma3:4b",
            suggestedModels = listOf(
                "gemma4:e4b",
                "gemma4:12b",
                "gemma3:4b",
                "gemma3:12b",
                "gemma3:27b",
                "llama3.2-vision:11b",
                "llava:7b",
                "mistral-small3.2:24b",
                "mistral-small3.1:24b",
                "ministral-3:8b",
                "ministral-3:14b"
            ),
            isLocal = true,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = emptySet(),
            notes = "Checks /api/show capabilities for \"vision\". Text-only local models (llama3.2:3b, mistral:7b, phi4-mini) removed."
        ),
        ProviderSpec(
            id = ProviderId.LOCAL_OPENAI_COMPAT,
            displayName = "Local OpenAI-Compat (llama.cpp / LM Studio)",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.OPTIONAL_BEARER,
            defaultBaseUrl = "http://192.168.1.10:1234/v1",
            defaultModel = "gemma-3-4b-it",
            suggestedModels = listOf(
                "gemma-4-e4b-it",
                "gemma-4-12b-it",
                "gemma-3-4b-it",
                "gemma-3-12b-it",
                "gemma-3-27b-it",
                "llama-3.2-11b-vision-instruct",
                "mistral-small-3.2-24b-instruct-2506",
                "ministral-3-8b-instruct-2512"
            ),
            isLocal = true,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = emptySet(),
            notes = "Vision-capable LM Studio, llama.cpp, or vLLM models only (text-only models excluded)."
        )
    )

    fun get(id: ProviderId): ProviderSpec = all.first { it.id == id }
}
