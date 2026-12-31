package com.slidex.android.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slidex.android.R
import com.slidex.core.model.ProviderId

@DrawableRes
fun providerLogoRes(id: ProviderId): Int = when (id) {
    ProviderId.GOOGLE_GEMINI -> R.drawable.ic_provider_google_gemini
    ProviderId.GROQ -> R.drawable.ic_provider_groq
    ProviderId.OPENAI -> R.drawable.ic_provider_openai
    ProviderId.ANTHROPIC -> R.drawable.ic_provider_anthropic
    ProviderId.NVIDIA -> R.drawable.ic_provider_nvidia
    ProviderId.MISTRAL -> R.drawable.ic_provider_mistral
    ProviderId.COHERE -> R.drawable.ic_provider_cohere
    ProviderId.XAI -> R.drawable.ic_provider_xai
    ProviderId.TOGETHER -> R.drawable.ic_provider_together
    ProviderId.FIREWORKS -> R.drawable.ic_provider_fireworks
    ProviderId.PERPLEXITY -> R.drawable.ic_provider_perplexity
    ProviderId.AWS_BEDROCK -> R.drawable.ic_provider_aws_bedrock
    ProviderId.AZURE_FOUNDRY -> R.drawable.ic_provider_azure_foundry
    ProviderId.HUGGING_FACE -> R.drawable.ic_provider_hugging_face
    ProviderId.REPLICATE -> R.drawable.ic_provider_replicate
    ProviderId.OPENROUTER -> R.drawable.ic_provider_openrouter
    ProviderId.OLLAMA_LOCAL -> R.drawable.ic_provider_ollama_local
    ProviderId.LOCAL_OPENAI_COMPAT -> R.drawable.ic_provider_local_openai_compat
}

@Composable
fun ProviderLogo(
    providerId: ProviderId,
    size: Dp = 22.dp,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    Icon(
        painter = painterResource(providerLogoRes(providerId)),
        contentDescription = null,
        tint = tint,
        modifier = modifier.size(size)
    )
}
