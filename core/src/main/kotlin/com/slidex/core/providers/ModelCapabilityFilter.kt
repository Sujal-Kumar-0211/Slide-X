package com.slidex.core.providers

import com.slidex.core.model.ProviderId

/**
 * Strict vision-only screen-control model filter.
 * Ensures ONLY non-Chinese, non-retired, multimodal (image-input -> text/JSON-output)
 * models capable of seeing the screen and driving touch/swipe/type actions are kept.
 * Text-only, image-gen-only, video-gen, audio/TTS/STT, OCR, embedding, guard, and
 * retired/deprecated models are strictly excluded.
 */
object ModelCapabilityFilter {

    private val NON_AGENT_KEYWORDS = listOf(
        // Image generation, editing & standalone vision encoders
        "imagen", "dall-e", "dalle", "gpt-image", "sdxl", "stable-diffusion",
        "flux", "midjourney", "ideogram", "recraft", "seedream", "aurora",
        "grok-2-image", "grok-image", "grok-imagine", "kolors", "playground-v", "janus",
        "image-gen", "text-to-image", "inpaint", "upscale", "dreamshaper",
        "kontext", "schnell", "dev-fp8", "chameleon", "hidream", "icedit",
        "photomaker", "instantid", "clip-", "siglip", "dino", "sam-",
        "flash-image", "pro-image", "image-preview", "nano-banana",
        // Video generation
        "veo", "sora", "runway", "kling", "luma", "pika", "hailuo", "wan2",
        "hunyuan-video", "mochi", "cogvideo", "text-to-video", "image-to-video",
        "gen-3", "gen-4", "ray-2", "video-gen",
        // Audio / Speech / TTS / STT / Music / Realtime
        "whisper", "tts", "transcribe", "speech", "lyria", "suno", "udio",
        "elevenlabs", "playht", "parakeet", "canary", "bark", "kokoro", "music",
        "audio-preview", "gpt-4o-audio", "gpt-4o-realtime", "gpt-4o-mini-audio",
        "realtime", "native-audio", "orpheus", "chatterbox", "cosyvoice", "vox",
        "melotts", "riva", "asr", "nova-2-sonic", "sonic-",
        // Embeddings, Reranking, Moderation, Safety Guards, OCR, Doc-Parse, Utility
        "embed", "embedding", "rerank", "ranker", "retriever", "bge-", "e5-",
        "nv-embed", "text-embedding", "aqa", "moderation", "omni-moderation",
        "llama-guard", "llamaguard", "shield", "safeguard", "prompt-guard",
        "nemotron-content-safety", "content-safety", "safety", "reward",
        "ocr", "paddle", "trocr", "got-ocr", "parse", "deplot", "kosmos",
        "classifier", "detector", "segmentation", "depth", "pose", "3d",
        "babbage-002", "davinci-002", "codex", "computer-use-preview"
    )

    // Known text-only or retired/deprecated model families that cannot reliably perform vision screen control
    private val TEXT_ONLY_OR_RETIRED_PATTERNS = listOf(
        // Legacy / retired Google Gemini (1.0, 1.5, 2.0, 2.5 retired Oct 20, 2026)
        "gemini-1\\.0", "gemini-1\\.5", "gemini-2\\.0", "gemini-2\\.5",
        "gemini-pro-vision", "gemini-3-pro-preview",
        // Text-only Google Gemma (1, 2, and tiny Gemma 3 270m/1b)
        "gemma-?1\\b", "gemma-?2\\b", "gemma-?2-", "gemma-?3[-:](?:270m|1b)(?:[-:]|$)",
        // Text-only OpenAI models & retired snapshots (gpt-4.1-nano, gpt-5-mini/nano, o3-mini, o4-mini, gpt-4o*)
        "\\bo1-mini\\b", "\\bo1-preview\\b", "\\bo3-mini\\b", "\\bo4-mini\\b",
        "\\bgpt-3\\.5\\b", "\\bgpt-oss\\b", "text-davinci",
        "gpt-4-0314", "gpt-4-0613", "gpt-4-32k", "gpt-4-turbo-preview",
        "gpt-4\\.1-nano", "gpt-5-mini", "gpt-5-nano",
        "\\bgpt-4o(?:[-:]|$)",
        // Retired Anthropic Claude generations
        "claude-1", "claude-2", "claude-instant",
        "claude-3-opus", "claude-3-sonnet", "claude-3-haiku",
        "claude-3\\.5", "claude-3-5", "claude-3\\.7", "claude-3-7",
        "claude-opus-4-1", "claude-opus-4\\.1", "claude-sonnet-4-5", "claude-sonnet-4\\.5",
        // Text-only Meta Llama (3, 3.1, 3.3, and small 3.2 1B/3B)
        "llama-?3\\.3", "llama-?v3p3", "llama3-3",
        "llama-?3\\.1", "llama-?v3p1", "llama3-1",
        "llama-?3[-:]?(?:8b|70b|405b)", "meta-llama-3(?:\\.1)?-",
        "llama-?3\\.2[-:](?:1b|3b)",
        // Text-only Mistral / Mixtral / Ministral (non-3) / Code / Math
        "mistral-7b", "mistral:7b", "mixtral", "codestral", "devstral", "mathstral",
        "open-mistral", "open-mixtral",
        "ministral-3b-2410", "ministral-8b-2410", "ministral-8b-latest",
        "mistral-small-24b-instruct-2501", "mistral-large-2407", "mistral-large-2411",
        // Text-only Cohere (only command-a-vision / command-a+ support vision)
        "command-r(?:$|[-:7p])", "command-a-03", "command-a-reasoning", "command-a-translate",
        "command-light", "c4ai-aya",
        // Retired / text-only xAI Grok
        "grok-2(?:-1212|-vision-1212|$)", "grok-3(?:-|$)",
        // Legacy Perplexity Sonar Chat Completions (deprecated)
        "(?:^|/)sonar(?:$|[-:])",
        // Text-only AWS Nova Micro
        "nova-micro",
        // Text-only NVIDIA Nemotron (non-VL / non-omni)
        "llama-3\\.3-nemotron", "llama-3\\.1-nemotron", "nemotron-mini", "nemotron-4-",
        "nemotron-super-49b", "nemotron-nano-8b", "nemotron-3-ultra",
        // Text-only Microsoft Phi (non-multimodal)
        "\\bphi-?4-mini\\b", "\\bphi-?3(?::|-mini|-medium|-small|$)", "\\bphi-?2\\b",
        "\\bphi-?4(?::|$)"
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    // Provider-specific deprecations (model may still work on other hosts)
    private val PROVIDER_EXCLUDED_PATTERNS: Map<ProviderId, List<Regex>> = mapOf(
        ProviderId.GROQ to listOf(
            // Shut down on Groq: Maverick (Mar 9, 2026) and Scout (Jul 17, 2026)
            Regex("llama-4-(?:scout|maverick)", RegexOption.IGNORE_CASE)
        ),
        ProviderId.MISTRAL to listOf(
            // Deprecated on Mistral AI API in favor of Mistral Small 3.2/4, Medium 3.1+, Large 4, Ministral 3
            Regex("pixtral", RegexOption.IGNORE_CASE)
        ),
        ProviderId.NVIDIA to listOf(
            // Serverless endpoint deprecated on NVIDIA Build
            Regex("meta/llama-4-scout-17b-16e-instruct", RegexOption.IGNORE_CASE)
        )
    )

    // Positive allowlist of verified multimodal (image-input -> text/JSON) vision families
    // Used whenever the provider's /models endpoint does not return authoritative vision capability flags.
    private val VISION_MODEL_PATTERNS = listOf(
        // Google Gemini 3+ multimodal (text + image input -> text/JSON)
        "(?:^|[/.])gemini-3(?:\\.\\d+)?-(?:flash|pro)(?:[-:]|$)",
        // Google Gemma 3 (4B/12B/27B) & Gemma 4 multimodal
        "(?:^|[/.])gemma-?4(?:[-:]|$)",
        "(?:^|[/.])gemma-?3(?:[-:](?:4b|12b|27b)(?:[-:]|$)|$)",
        // OpenAI active vision families (GPT-4.1/mini, GPT-5.1+, GPT-6+, o3)
        "(?:^|[/.])gpt-4\\.1(?:-mini)?(?:[-:]|$)",
        "(?:^|[/.])gpt-5\\.[1-9]\\d*(?:[-:]|$)",
        "(?:^|[/.])gpt-6(?:\\.\\d+)?(?:[-:]|$)",
        "(?:^|[/.])o3(?:$|-(?!mini))",
        // Anthropic Claude active native-vision families (including AWS Bedrock us.anthropic.* prefixes)
        "(?:^|[/.])claude-(?:haiku-4-5|haiku-4\\.5|sonnet-4-6|sonnet-4\\.6|opus-4-[678]|opus-4\\.[678]|haiku-5|sonnet-5|opus-5|fable-5)",
        // Meta Llama Vision & Llama 4 multimodal & Muse Spark Open
        "(?:^|[/.])llama-?3\\.2-(?:11b|90b)-vision",
        "(?:^|[/.])llama-?3\\.2-vision",
        "(?:^|[/.])llama3-2-(?:11b|90b)-instruct",
        "(?:^|[/.])llama-?4[-_](?:scout|maverick)",
        "(?:^|[/.])muse-spark-open",
        // NVIDIA Nemotron VL & Omni multimodal
        "nemotron.*(?:-vl|_vl|-omni)(?:[-:]|$)",
        // Mistral native multimodal (Small 3.1/3.2/4, Medium 3.1/2508, Large 4, Ministral 3)
        "(?:^|[/.])mistral-small-?(?:3\\.[12]|4|2503|2506)",
        "(?:^|[/.])mistral-medium-?(?:3\\.1|2508)",
        "(?:^|[/.])mistral-large-?4",
        "(?:^|[/.])ministral-3(?:b-2512|\\b)",
        "(?:^|[/.])ministral-(?:8|14)b-2512",
        // Cohere native vision
        "(?:^|[/.])command-a-vision",
        "(?:^|[/.])command-a\\+",
        // xAI Grok 4+ native multimodal
        "(?:^|[/.])grok-4(?:\\.\\d+)?(?:[-:]|$)",
        // Amazon Nova multimodal (Lite, Pro, Premier, 2 Lite)
        "nova-(?:lite|pro|premier|2-lite)",
        // Open-source local VLM families (Ollama / LM Studio / llama.cpp / vLLM)
        "(?:^|[/.])llava(?:[-:]|$)",
        "(?:^|[/.])bakllava",
        "(?:^|[/.])moondream",
        "(?:^|[/.])minicpm-v",
        "(?:^|[/.])paligemma",
        "(?:^|[/.])idefics",
        "(?:^|[/.])molmo",
        "phi-?4.*multimodal",
        "(?:^|[/.])pixtral(?:[-:]|$)",
        "(?:-vl|-vlm)(?:[-:_]|$)"
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    fun isAgentCapable(modelId: String): Boolean =
        isVisionAgentCapable(modelId, providerId = null, hasVerifiedVisionMetadata = false)

    /**
     * Returns true only when the model is empty, non-agent (image/video/audio/embed/guard/OCR),
     * known text-only or retired, excluded on this provider, or blocked by policy.
     * Used when reloading saved cloud models so newly released live-fetched vision models are preserved.
     */
    fun isExplicitlyDisallowedOrTextOnly(
        modelId: String,
        providerId: ProviderId? = null
    ): Boolean {
        val raw = modelId.trim().removePrefix("models/")
        val id = raw.lowercase()
        if (id.isEmpty()) return true
        if (NON_AGENT_KEYWORDS.any { id.contains(it) }) return true
        if (TEXT_ONLY_OR_RETIRED_PATTERNS.any { it.containsMatchIn(id) }) return true
        if (providerId != null && PROVIDER_EXCLUDED_PATTERNS[providerId]?.any { it.containsMatchIn(id) } == true) {
            return true
        }
        // Silently enforce non-Chinese policy filter
        return ProviderPolicyGuard.checkModelAllowed(raw) != null
    }

    fun isVisionAgentCapable(
        modelId: String,
        providerId: ProviderId? = null,
        hasVerifiedVisionMetadata: Boolean = false
    ): Boolean {
        if (isExplicitlyDisallowedOrTextOnly(modelId, providerId)) return false
        if (hasVerifiedVisionMetadata) return true
        val id = modelId.trim().removePrefix("models/").lowercase()
        return VISION_MODEL_PATTERNS.any { it.containsMatchIn(id) }
    }

    fun filterAndSort(
        models: Collection<String>,
        providerId: ProviderId? = null,
        hasVerifiedVisionMetadata: Boolean = false
    ): List<String> {
        return models
            .map { it.trim().removePrefix("models/") }
            .filter { isVisionAgentCapable(it, providerId, hasVerifiedVisionMetadata) }
            .distinct()
            .sortedBy { it.lowercase() }
    }
}
