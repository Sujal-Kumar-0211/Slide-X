package com.slidex.core.providers

/**
 * Filters raw provider /models catalogs so only text/vision/reasoning chat models
 * usable for screen-control actions are shown. Excludes image-gen, video-gen,
 * audio/TTS/STT/music, embedding, rerank, OCR, and moderation/guard models.
 */
object ModelCapabilityFilter {

    private val NON_AGENT_KEYWORDS = listOf(
        // Image generation & vision encoders
        "imagen", "dall-e", "dalle", "gpt-image", "sdxl", "stable-diffusion",
        "flux", "midjourney", "ideogram", "recraft", "seedream", "aurora",
        "grok-2-image", "grok-image", "kolors", "playground-v", "janus",
        "image-gen", "text-to-image", "inpaint", "upscale", "dreamshaper",
        "kontext", "schnell", "dev-fp8", "chameleon", "hidream", "icedit",
        "photomaker", "instantid", "clip-", "siglip", "dino", "sam-",
        // Video generation
        "veo", "sora", "runway", "kling", "luma", "pika", "hailuo", "wan2",
        "hunyuan-video", "mochi", "cogvideo", "text-to-video", "image-to-video",
        "gen-3", "gen-4", "ray-2", "video-gen",
        // Audio / Speech / TTS / STT / Music
        "whisper", "tts", "transcribe", "speech", "lyria", "suno", "udio",
        "elevenlabs", "playht", "parakeet", "canary", "bark", "kokoro", "music",
        "audio-preview", "gpt-4o-audio", "gpt-4o-realtime", "gpt-4o-mini-audio",
        "orpheus", "chatterbox", "cosyvoice", "vox", "melotts", "riva", "asr",
        // Embeddings, Reranking, Moderation, Safety Guards, OCR, Utility
        "embed", "embedding", "rerank", "ranker", "retriever", "bge-", "e5-",
        "nv-embed", "text-embedding", "aqa", "moderation", "omni-moderation",
        "llama-guard", "llamaguard", "shield", "safeguard", "prompt-guard",
        "nemotron-content-safety", "content-safety", "safety", "reward",
        "ocr", "paddle", "trocr", "got-ocr", "parse", "deplot", "kosmos",
        "classifier", "detector", "segmentation", "depth", "pose", "3d",
        "babbage-002", "davinci-002", "codex-mini"
    )

    fun isAgentCapable(modelId: String): Boolean {
        val id = modelId.trim().lowercase()
        if (id.isEmpty()) return false
        if (NON_AGENT_KEYWORDS.any { id.contains(it) }) return false
        // Silently enforce policy filter
        if (ProviderPolicyGuard.checkModelAllowed(id) != null) return false
        return true
    }

    fun filterAndSort(models: Collection<String>): List<String> {
        return models
            .map { it.trim().removePrefix("models/") }
            .filter { isAgentCapable(it) }
            .distinct()
            .sortedBy { it.lowercase() }
    }
}
