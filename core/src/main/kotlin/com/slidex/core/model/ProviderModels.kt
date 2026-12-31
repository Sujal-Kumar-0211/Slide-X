package com.slidex.core.model

enum class ProviderId(val wireId: String) {
    NVIDIA("nvidia"),
    GOOGLE_GEMINI("google_gemini"),
    OPENAI("openai"),
    ANTHROPIC("anthropic"),
    MISTRAL("mistral"),
    COHERE("cohere"),
    XAI("xai"),
    GROQ("groq"),
    TOGETHER("together"),
    FIREWORKS("fireworks"),
    PERPLEXITY("perplexity"),
    AWS_BEDROCK("aws_bedrock"),
    AZURE_FOUNDRY("azure_foundry"),
    HUGGING_FACE("hugging_face"),
    REPLICATE("replicate"),
    OPENROUTER("openrouter"),
    OLLAMA_LOCAL("ollama_local"),
    LOCAL_OPENAI_COMPAT("local_openai_compat");

    companion object {
        fun fromWireId(id: String?): ProviderId =
            values().firstOrNull { it.wireId == id } ?: GOOGLE_GEMINI
    }
}

enum class ApiStyle {
    OPENAI_COMPAT,
    GEMINI,
    ANTHROPIC,
    MISTRAL,
    COHERE_V2,
    PERPLEXITY_RESPONSES,
    AZURE_FOUNDRY,
    AWS_BEDROCK_CONVERSE,
    REPLICATE,
    OLLAMA_NATIVE
}

enum class AuthMode {
    BEARER,
    GEMINI_KEY,
    ANTHROPIC_KEY,
    AZURE_API_KEY,
    OPTIONAL_BEARER
}

enum class LatencyTier(val label: String) {
    ULTRA_FAST("Ultra Fast"),
    FAST("Fast"),
    BALANCED("Balanced"),
    SEARCH_LIMITED("Limited (Text/Search)")
}

data class ProviderSpec(
    val id: ProviderId,
    val displayName: String,
    val apiStyle: ApiStyle,
    val authMode: AuthMode,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val isLocal: Boolean,
    val supportsVision: Boolean,
    val latencyTier: LatencyTier,
    val allowedDomains: Set<String>,
    val notes: String,
    val supportsCustomBaseUrl: Boolean = isLocal || id == ProviderId.AZURE_FOUNDRY || id == ProviderId.AWS_BEDROCK
)

data class ProviderConfig(
    val providerId: ProviderId,
    val apiKey: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val region: String = "us-east-1",
    val azureApiVersion: String = "2024-10-21",
    val timeoutMs: Int = 15_000,
    val maxRetries: Int = 1
)

data class ConnectionTestResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String,
    val modelUsed: String = ""
)
