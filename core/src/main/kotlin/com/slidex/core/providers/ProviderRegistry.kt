package com.slidex.core.providers

import com.slidex.core.model.ApiStyle
import com.slidex.core.model.AuthMode
import com.slidex.core.model.LatencyTier
import com.slidex.core.model.ProviderId
import com.slidex.core.model.ProviderSpec

/**
 * Complete registry of 16 cloud providers + Ollama + OpenAI-compatible local servers.
 * Live model catalogs are fetched directly from each provider's API when a key or URL is provided;
 * suggestedModels act as clean initial fallbacks for providers without a public key-scoped list.
 */
object ProviderRegistry {

    val all: List<ProviderSpec> = listOf(
        ProviderSpec(
            id = ProviderId.GOOGLE_GEMINI,
            displayName = "Google Gemini",
            apiStyle = ApiStyle.GEMINI,
            authMode = AuthMode.GEMINI_KEY,
            defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
            defaultModel = "gemini-2.5-flash",
            suggestedModels = listOf(
                "gemini-2.5-flash",
                "gemini-2.5-flash-lite",
                "gemini-2.5-pro",
                "gemini-2.0-flash",
                "gemini-2.0-flash-lite"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.ULTRA_FAST,
            allowedDomains = setOf("generativelanguage.googleapis.com"),
            notes = "Fast vision + UI-tree JSON control. Tap Fetch to load all models for your key."
        ),
        ProviderSpec(
            id = ProviderId.GROQ,
            displayName = "Groq",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "llama-3.3-70b-versatile",
            suggestedModels = listOf(
                "llama-3.3-70b-versatile",
                "meta-llama/llama-4-scout-17b-16e-instruct",
                "meta-llama/llama-4-maverick-17b-128e-instruct",
                "llama-3.1-8b-instant",
                "gemma2-9b-it"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.ULTRA_FAST,
            allowedDomains = setOf("api.groq.com"),
            notes = "Ultra-low latency inference. Tap Fetch to load every chat/vision model."
        ),
        ProviderSpec(
            id = ProviderId.OPENAI,
            displayName = "OpenAI",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4.1-mini",
            suggestedModels = listOf(
                "gpt-4.1-mini",
                "gpt-4.1-nano",
                "gpt-4.1",
                "gpt-4o-mini",
                "gpt-4o",
                "o4-mini",
                "o3-mini"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.openai.com"),
            notes = "Strong vision + JSON control. Tap Fetch to load all chat/reasoning models."
        ),
        ProviderSpec(
            id = ProviderId.ANTHROPIC,
            displayName = "Anthropic",
            apiStyle = ApiStyle.ANTHROPIC,
            authMode = AuthMode.ANTHROPIC_KEY,
            defaultBaseUrl = "https://api.anthropic.com/v1",
            defaultModel = "claude-haiku-4-5",
            suggestedModels = listOf(
                "claude-haiku-4-5",
                "claude-sonnet-4-5",
                "claude-opus-4-1",
                "claude-3-7-sonnet-latest",
                "claude-3-5-haiku-latest"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.anthropic.com"),
            notes = "High GUI reasoning precision. Tap Fetch to load all Claude models."
        ),
        ProviderSpec(
            id = ProviderId.NVIDIA,
            displayName = "NVIDIA APIs (NIM)",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
            defaultModel = "nvidia/llama-3.3-nemotron-super-49b-v1",
            suggestedModels = listOf(
                "nvidia/llama-3.3-nemotron-super-49b-v1",
                "nvidia/llama-3.1-nemotron-nano-8b-v1",
                "meta/llama-3.3-70b-instruct",
                "meta/llama-3.1-8b-instruct",
                "mistralai/mistral-small-3.1-24b-instruct-2503"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("integrate.api.nvidia.com"),
            notes = "Tap Fetch to load all available NVIDIA NIM chat/vision models."
        ),
        ProviderSpec(
            id = ProviderId.MISTRAL,
            displayName = "Mistral AI",
            apiStyle = ApiStyle.MISTRAL,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.mistral.ai/v1",
            defaultModel = "mistral-small-latest",
            suggestedModels = listOf(
                "mistral-small-latest",
                "mistral-medium-latest",
                "mistral-large-latest",
                "pixtral-12b-2409",
                "pixtral-large-latest",
                "ministral-8b-latest"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.mistral.ai"),
            notes = "Fast chat and Pixtral vision models. Tap Fetch to load full catalog."
        ),
        ProviderSpec(
            id = ProviderId.COHERE,
            displayName = "Cohere",
            apiStyle = ApiStyle.COHERE_V2,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.cohere.com/v2",
            defaultModel = "command-a-03-2025",
            suggestedModels = listOf(
                "command-a-03-2025",
                "command-r-plus-08-2024",
                "command-r-08-2024",
                "command-r7b-12-2024"
            ),
            isLocal = false,
            supportsVision = false,
            latencyTier = LatencyTier.BALANCED,
            allowedDomains = setOf("api.cohere.com"),
            notes = "Native v2 chat endpoint; best in UI-tree mode. Tap Fetch for all chat models."
        ),
        ProviderSpec(
            id = ProviderId.XAI,
            displayName = "xAI",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.x.ai/v1",
            defaultModel = "grok-3-mini",
            suggestedModels = listOf(
                "grok-3-mini",
                "grok-3",
                "grok-2-vision-1212",
                "grok-2-1212"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.x.ai"),
            notes = "Fast Grok chat and vision models. Tap Fetch to load all available models."
        ),
        ProviderSpec(
            id = ProviderId.TOGETHER,
            displayName = "Together AI",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.together.xyz/v1",
            defaultModel = "meta-llama/Llama-3.3-70B-Instruct-Turbo",
            suggestedModels = listOf(
                "meta-llama/Llama-3.3-70B-Instruct-Turbo",
                "meta-llama/Llama-4-Scout-17B-16E-Instruct",
                "meta-llama/Llama-4-Maverick-17B-128E-Instruct-FP8",
                "meta-llama/Meta-Llama-3.1-8B-Instruct-Turbo"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("api.together.xyz"),
            notes = "Tap Fetch to load all available Together chat and vision models."
        ),
        ProviderSpec(
            id = ProviderId.FIREWORKS,
            displayName = "Fireworks AI",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.fireworks.ai/inference/v1",
            defaultModel = "accounts/fireworks/models/llama-v3p3-70b-instruct",
            suggestedModels = listOf(
                "accounts/fireworks/models/llama-v3p3-70b-instruct",
                "accounts/fireworks/models/llama4-scout-instruct-basic",
                "accounts/fireworks/models/llama4-maverick-instruct-basic",
                "accounts/fireworks/models/mixtral-8x22b-instruct"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.ULTRA_FAST,
            allowedDomains = setOf("api.fireworks.ai"),
            notes = "Ultra-fast inference. Tap Fetch to load all available Fireworks chat models."
        ),
        ProviderSpec(
            id = ProviderId.PERPLEXITY,
            displayName = "Perplexity",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.perplexity.ai",
            defaultModel = "sonar",
            suggestedModels = listOf(
                "sonar",
                "sonar-pro",
                "sonar-reasoning",
                "sonar-reasoning-pro"
            ),
            isLocal = false,
            supportsVision = false,
            latencyTier = LatencyTier.SEARCH_LIMITED,
            allowedDomains = setOf("api.perplexity.ai"),
            notes = "Search-oriented text models (UI-tree mode only)."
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
                "us.anthropic.claude-sonnet-4-5-20250929-v1:0",
                "amazon.nova-micro-v1:0",
                "amazon.nova-lite-v1:0",
                "amazon.nova-pro-v1:0",
                "us.meta.llama3-3-70b-instruct-v1:0",
                "us.meta.llama3-2-11b-instruct-v1:0",
                "mistral.mistral-large-2407-v1:0"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.BALANCED,
            allowedDomains = setOf("amazonaws.com"),
            notes = "Uses Bedrock Converse API with API Key (Bearer token) + AWS region."
        ),
        ProviderSpec(
            id = ProviderId.AZURE_FOUNDRY,
            displayName = "Microsoft Azure OpenAI / Foundry",
            apiStyle = ApiStyle.AZURE_FOUNDRY,
            authMode = AuthMode.AZURE_API_KEY,
            defaultBaseUrl = "https://YOUR-RESOURCE.openai.azure.com",
            defaultModel = "gpt-4o-mini",
            suggestedModels = listOf(
                "gpt-4.1-mini",
                "gpt-4.1-nano",
                "gpt-4.1",
                "gpt-4o-mini",
                "gpt-4o",
                "o4-mini"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("openai.azure.com", "services.ai.azure.com", "cognitiveservices.azure.com"),
            notes = "Enter your Azure resource base URL and deployment name."
        ),
        ProviderSpec(
            id = ProviderId.HUGGING_FACE,
            displayName = "Hugging Face Inference",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://router.huggingface.co/v1",
            defaultModel = "meta-llama/Llama-3.3-70B-Instruct",
            suggestedModels = listOf(
                "meta-llama/Llama-3.3-70B-Instruct",
                "meta-llama/Llama-3.1-8B-Instruct",
                "mistralai/Mistral-Small-24B-Instruct-2501",
                "google/gemma-3-27b-it"
            ),
            isLocal = false,
            supportsVision = false,
            latencyTier = LatencyTier.BALANCED,
            allowedDomains = setOf("router.huggingface.co", "api-inference.huggingface.co"),
            notes = "Tap Fetch to load available Hugging Face chat models."
        ),
        ProviderSpec(
            id = ProviderId.REPLICATE,
            displayName = "Replicate",
            apiStyle = ApiStyle.REPLICATE,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://api.replicate.com/v1",
            defaultModel = "meta/meta-llama-3.1-70b-instruct",
            suggestedModels = listOf(
                "meta/meta-llama-3.1-70b-instruct",
                "meta/meta-llama-3-8b-instruct",
                "anthropic/claude-3.5-haiku",
                "anthropic/claude-3.7-sonnet",
                "google/gemini-2.5-flash"
            ),
            isLocal = false,
            supportsVision = false,
            latencyTier = LatencyTier.BALANCED,
            allowedDomains = setOf("api.replicate.com"),
            notes = "Uses sync Prefer: wait header for fast predictions."
        ),
        ProviderSpec(
            id = ProviderId.OPENROUTER,
            displayName = "OpenRouter",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.BEARER,
            defaultBaseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "google/gemini-2.5-flash",
            suggestedModels = listOf(
                "google/gemini-2.5-flash",
                "google/gemini-2.5-pro",
                "openai/gpt-4.1-mini",
                "openai/gpt-4o-mini",
                "anthropic/claude-haiku-4.5",
                "anthropic/claude-sonnet-4.5",
                "meta-llama/llama-3.3-70b-instruct",
                "mistralai/mistral-small-3.1-24b-instruct"
            ),
            isLocal = false,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = setOf("openrouter.ai"),
            notes = "Tap Fetch to load all available chat, reasoning, and vision models."
        ),
        ProviderSpec(
            id = ProviderId.OLLAMA_LOCAL,
            displayName = "Ollama (Local / LAN)",
            apiStyle = ApiStyle.OLLAMA_NATIVE,
            authMode = AuthMode.OPTIONAL_BEARER,
            defaultBaseUrl = "http://192.168.1.10:11434",
            defaultModel = "llama3.2:3b",
            suggestedModels = listOf(
                "llama3.2:3b",
                "gemma3:4b",
                "gemma3:12b",
                "llava:7b",
                "mistral:7b",
                "phi4-mini"
            ),
            isLocal = true,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = emptySet(),
            notes = "Self-hosted LAN/PC Ollama server. Tap Fetch to list every installed local model."
        ),
        ProviderSpec(
            id = ProviderId.LOCAL_OPENAI_COMPAT,
            displayName = "Local OpenAI-Compat (llama.cpp / LM Studio)",
            apiStyle = ApiStyle.OPENAI_COMPAT,
            authMode = AuthMode.OPTIONAL_BEARER,
            defaultBaseUrl = "http://192.168.1.10:1234/v1",
            defaultModel = "gemma-3-4b-it",
            suggestedModels = listOf(
                "gemma-3-4b-it",
                "llama-3.2-3b-instruct",
                "mistral-7b-instruct"
            ),
            isLocal = true,
            supportsVision = true,
            latencyTier = LatencyTier.FAST,
            allowedDomains = emptySet(),
            notes = "Compatible with LM Studio, llama.cpp server, or vLLM. Tap Fetch to load local models."
        )
    )

    fun get(id: ProviderId): ProviderSpec = all.first { it.id == id }
}
