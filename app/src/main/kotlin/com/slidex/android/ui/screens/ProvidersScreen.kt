@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.slidex.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slidex.android.data.SettingsRepository
import com.slidex.android.ui.registerTextInputBounds
import com.slidex.android.ui.theme.BrandForest
import com.slidex.android.ui.theme.BrandGreen
import com.slidex.android.ui.theme.EyeToggleIcon
import com.slidex.android.ui.theme.KeyLineIcon
import com.slidex.android.ui.theme.ProviderLogo
import com.slidex.android.ui.theme.SafetyRed
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderId
import com.slidex.core.providers.AgentLlmClient
import com.slidex.core.providers.ProviderRegistry
import java.util.Locale
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProvidersScreen(
    settings: SettingsRepository,
    llmClient: AgentLlmClient,
    activeProviderId: ProviderId,
    providerVersion: Int = 0,
    isActiveTab: Boolean = true,
    serviceRunning: Boolean = false,
    onBack: () -> Unit
) {
    var selectedId by remember { mutableStateOf(activeProviderId) }
    val selectedSpec = remember(selectedId) { ProviderRegistry.get(selectedId) }
    val initialCfg = remember(selectedId) {
        settings.getCachedProviderConfig(selectedId)
            ?: ProviderConfig(
                providerId = selectedId,
                baseUrl = settings.getBaseUrlFast(selectedId),
                model = settings.getModelFast(selectedId)
            )
    }

    var apiKey by remember(selectedId) { mutableStateOf(initialCfg.apiKey) }
    var showApiKey by remember(selectedId) { mutableStateOf(false) }
    var baseUrl by remember(selectedId) { mutableStateOf(initialCfg.baseUrl) }
    var model by remember(selectedId) { mutableStateOf(initialCfg.model) }
    var region by remember(selectedId) { mutableStateOf(initialCfg.region) }
    var azureApiVer by remember(selectedId) { mutableStateOf(initialCfg.azureApiVersion) }
    var fieldsEdited by remember(selectedId) { mutableStateOf(false) }

    var availableModels by remember(selectedId) { mutableStateOf(selectedSpec.suggestedModels) }
    var modelQuery by remember(selectedId) { mutableStateOf("") }
    var fetchingModels by remember(selectedId) { mutableStateOf(false) }

    var statusMsg by remember(selectedId) { mutableStateOf("") }
    var statusOk by remember(selectedId) { mutableStateOf(true) }
    var testedLatencyMs by remember(selectedId) { mutableStateOf<Long?>(null) }
    var testing by remember(selectedId) { mutableStateOf(false) }
    val autoFetchedIds = remember { mutableStateMapOf<ProviderId, Boolean>() }

    val latestSelectedId by rememberUpdatedState(selectedId)
    val latestFieldsEdited by rememberUpdatedState(fieldsEdited)
    val latestServiceRunning by rememberUpdatedState(serviceRunning)
    var fetchJob by remember { mutableStateOf<Job?>(null) }
    var testJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(serviceRunning, activeProviderId) {
        if (serviceRunning) {
            selectedId = activeProviderId
            fieldsEdited = false
            fetchJob?.cancel()
            testJob?.cancel()
            fetchingModels = false
            testing = false
        }
    }

    DisposableEffect(selectedId) {
        onDispose {
            fetchJob?.cancel()
            testJob?.cancel()
        }
    }

    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    // Hydrate encrypted Keystore config on IO if prewarm hasn't cached this provider yet
    LaunchedEffect(selectedId, providerVersion) {
        val reqId = selectedId
        val cached = settings.getCachedProviderConfig(reqId)
        val loaded = cached ?: withContext(Dispatchers.IO) { settings.getProviderConfig(reqId) }
        if (latestSelectedId == reqId && !latestFieldsEdited) {
            if (apiKey != loaded.apiKey) apiKey = loaded.apiKey
            if (baseUrl != loaded.baseUrl) baseUrl = loaded.baseUrl
            if (model != loaded.model) model = loaded.model
            if (region != loaded.region) region = loaded.region
            if (azureApiVer != loaded.azureApiVersion) azureApiVer = loaded.azureApiVersion
        }
    }

    val fetchModelsAction = {
        val reqId = selectedId
        val cfg = ProviderConfig(
            providerId = reqId,
            apiKey = apiKey,
            baseUrl = baseUrl,
            model = model,
            region = region,
            azureApiVersion = azureApiVer
        )
        autoFetchedIds[reqId] = true
        fetchJob?.cancel()
        fetchingModels = true
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val fetched = llmClient.listModels(cfg)
                if (latestSelectedId == reqId && fetchJob === job) {
                    availableModels = fetched
                    testedLatencyMs = null
                    statusOk = true
                    statusMsg = "Loaded ${fetched.size} compatible models."
                }
            } finally {
                if (latestSelectedId == reqId && fetchJob === job) {
                    fetchingModels = false
                }
            }
        }
        fetchJob = job
        job.start()
    }

    // Defer live model fetch until user settles on Providers tab, and skip redundant refetches on revisit
    LaunchedEffect(selectedId, isActiveTab, serviceRunning) {
        if (!isActiveTab || serviceRunning) return@LaunchedEffect
        val reqId = selectedId
        if (autoFetchedIds[reqId] == true) return@LaunchedEffect
        delay(220L)
        val latestCfg = settings.getCachedProviderConfig(reqId)
            ?: withContext(Dispatchers.IO) { settings.getProviderConfig(reqId) }
        if (selectedSpec.isLocal || latestCfg.apiKey.isNotBlank()) {
            autoFetchedIds[reqId] = true
            fetchJob?.cancel()
            fetchingModels = true
            lateinit var job: Job
            job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val fetched = llmClient.listModels(latestCfg)
                    if (latestSelectedId == reqId && fetchJob === job) {
                        availableModels = fetched
                    }
                } finally {
                    if (latestSelectedId == reqId && fetchJob === job) {
                        fetchingModels = false
                    }
                }
            }
            fetchJob = job
            job.start()
        }
    }

    val filteredModels = remember(availableModels, modelQuery) {
        val unique = availableModels.distinct()
        val q = modelQuery.trim()
        if (q.isEmpty()) unique else unique.filter { it.contains(q, ignoreCase = true) }
    }
    val onSelectProvider = remember {
        { id: ProviderId ->
            if (!latestServiceRunning && selectedId != id) {
                selectedId = id
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Clean header with back arrow (NO top-right info icon)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = "AI Providers",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        Text(
            "Connect your own API key or local server. Only vision-capable screen-control models are shown; text-only, retired, and non-vision models are filtered out automatically.",
            fontSize = 12.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp)
        )

        if (serviceRunning) {
            ServiceRunningLockBanner("Slide-X is running. Stop Slide-X on Home to edit provider, key, or model.")
        }

        // Editor Card (NO rocket icon, Eye toggle on API key, NO lock icon, NO model stars or chevrons)
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
                .alpha(if (serviceRunning) 0.65f else 1f)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ProviderLogo(providerId = selectedSpec.id, size = 24.dp)
                    Spacer(Modifier.width(16.dp))
                    Text(
                        text = selectedSpec.displayName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(BrandGreen.copy(alpha = 0.16f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (selectedSpec.isLocal) "LOCAL" else selectedSpec.latencyTier.label.uppercase(),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Text(selectedSpec.notes, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                // Key label + rounded API Key input with Eye show/hide toggle (no lock icon)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KeyLineIcon(tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Text(
                        text = if (selectedSpec.isLocal) "Optional Bearer Auth Token" else "API Key (Encrypted in Keystore)",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                OutlinedTextField(
                    value = apiKey,
                    enabled = !serviceRunning,
                    onValueChange = {
                        fieldsEdited = true
                        apiKey = it
                        testedLatencyMs = null
                        statusMsg = ""
                    },
                    placeholder = { Text(if (selectedSpec.isLocal) "Optional token" else "Paste API key") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(enabled = !serviceRunning, onClick = { showApiKey = !showApiKey }) {
                            EyeToggleIcon(
                                visible = showApiKey,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .registerTextInputBounds()
                )

                if (selectedSpec.supportsCustomBaseUrl) {
                    OutlinedTextField(
                        value = baseUrl,
                        enabled = !serviceRunning,
                        onValueChange = {
                            fieldsEdited = true
                            baseUrl = it
                            testedLatencyMs = null
                            statusMsg = ""
                        },
                        label = { Text("Base URL (LAN http:// or https://)") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .registerTextInputBounds()
                    )
                }

                if (selectedId == ProviderId.AWS_BEDROCK) {
                    OutlinedTextField(
                        value = region,
                        enabled = !serviceRunning,
                        onValueChange = { nextRegion ->
                            fieldsEdited = true
                            region = nextRegion
                            val cleanRegion = nextRegion.trim()
                            val trimmedUrl = baseUrl.trim()
                            if (AWS_REGION_REGEX.matches(cleanRegion) &&
                                (trimmedUrl.isEmpty() || AWS_BEDROCK_REGIONAL_BASE_REGEX.matches(trimmedUrl))
                            ) {
                                baseUrl = "https://bedrock-runtime.$cleanRegion.amazonaws.com"
                            }
                            testedLatencyMs = null
                            statusMsg = ""
                        },
                        label = { Text("AWS Region (e.g. us-east-1)") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .registerTextInputBounds()
                    )
                }
                if (selectedId == ProviderId.AZURE_FOUNDRY) {
                    OutlinedTextField(
                        value = azureApiVer,
                        enabled = !serviceRunning,
                        onValueChange = {
                            fieldsEdited = true
                            azureApiVer = it
                            testedLatencyMs = null
                            statusMsg = ""
                        },
                        label = { Text("Azure API Version") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .registerTextInputBounds()
                    )
                }

                Text(
                    text = if (selectedId == ProviderId.AZURE_FOUNDRY) "Deployment Name" else "Selected Model",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                OutlinedTextField(
                    value = model,
                    enabled = !serviceRunning,
                    onValueChange = {
                        fieldsEdited = true
                        model = it
                        testedLatencyMs = null
                        statusMsg = ""
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .registerTextInputBounds()
                )

                // Live Model Catalog Picker (clean text-only rows — NO stars, NO chevrons)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (fetchingModels) "Loading models..." else "Available Models (${availableModels.size})",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (fetchingModels) "Please wait" else "Fetch Models →",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (serviceRunning) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !serviceRunning && !fetchingModels) { fetchModelsAction() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                if (availableModels.size > 5) {
                    OutlinedTextField(
                        value = modelQuery,
                        enabled = !serviceRunning,
                        onValueChange = { modelQuery = it },
                        placeholder = { Text("Search models...") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .registerTextInputBounds()
                    )
                }

                val modelListState = rememberLazyListState()
                val trapModelScroll = remember(modelListState) {
                    object : NestedScrollConnection {
                        private fun isListScrollable(): Boolean {
                            val info = modelListState.layoutInfo
                            val visible = info.visibleItemsInfo
                            if (visible.isEmpty() || info.totalItemsCount == 0) return false
                            return modelListState.firstVisibleItemIndex > 0 ||
                                modelListState.firstVisibleItemScrollOffset > 0 ||
                                visible.last().let {
                                    it.index < info.totalItemsCount - 1 ||
                                        it.offset + it.size > info.viewportEndOffset
                                }
                        }

                        override fun onPostScroll(
                            consumed: Offset,
                            available: Offset,
                            source: NestedScrollSource
                        ): Offset = if (isListScrollable()) Offset(0f, available.y) else Offset.Zero

                        override suspend fun onPostFling(
                            consumed: Velocity,
                            available: Velocity
                        ): Velocity = if (isListScrollable()) Velocity(0f, available.y) else Velocity.Zero
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                        .nestedScroll(trapModelScroll)
                ) {
                    LazyColumn(
                        state = modelListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        if (filteredModels.isEmpty()) {
                            item(key = "__empty__") {
                                Text(
                                    text = "No matching compatible models.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        } else {
                            items(filteredModels, key = { it }) { candidate ->
                                val active = candidate == model
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (active) BrandGreen.copy(alpha = 0.20f) else Color.Transparent)
                                        .clickable(enabled = !serviceRunning) {
                                            fieldsEdited = true
                                            model = candidate
                                            testedLatencyMs = null
                                            statusMsg = ""
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = candidate,
                                        fontSize = 13.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (active) {
                                        Text(
                                            text = "SELECTED",
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (statusMsg.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusMsg,
                            fontSize = 12.5.sp,
                            color = if (statusOk) MaterialTheme.colorScheme.primary else SafetyRed,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        val speedMs = testedLatencyMs
                        if (statusOk && speedMs != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(BrandGreen.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "Speed: ${formatLatencySeconds(speedMs)}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        enabled = !serviceRunning && !testing,
                        onClick = {
                            val reqId = selectedId
                            val cfg = ProviderConfig(
                                providerId = reqId,
                                apiKey = apiKey,
                                baseUrl = baseUrl,
                                model = model,
                                region = region,
                                azureApiVersion = azureApiVer
                            )
                            settings.saveProviderConfig(cfg)
                            fieldsEdited = false
                            testJob?.cancel()
                            testing = true
                            statusOk = true
                            testedLatencyMs = null
                            statusMsg = "Testing model..."
                            lateinit var job: Job
                            job = scope.launch(start = CoroutineStart.LAZY) {
                                try {
                                    val res = llmClient.testConnection(cfg)
                                    if (latestSelectedId == reqId && testJob === job) {
                                        statusOk = res.ok
                                        if (res.ok) {
                                            statusMsg = "Model is working"
                                            testedLatencyMs = res.latencyMs
                                        } else {
                                            statusMsg = res.message.ifBlank { "Model is not working" }
                                            testedLatencyMs = null
                                        }
                                    }
                                } finally {
                                    if (latestSelectedId == reqId && testJob === job) {
                                        testing = false
                                    }
                                }
                            }
                            testJob = job
                            job.start()
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (testing) "Testing..." else "Test", fontWeight = FontWeight.SemiBold)
                    }

                    Button(
                        enabled = !serviceRunning,
                        onClick = {
                            val cfg = ProviderConfig(
                                providerId = selectedId,
                                apiKey = apiKey,
                                baseUrl = baseUrl,
                                model = model,
                                region = region,
                                azureApiVersion = azureApiVer
                            )
                            settings.saveProviderConfig(cfg)
                            settings.setActiveProvider(selectedId)
                            fieldsEdited = false
                            testedLatencyMs = null
                            statusOk = true
                            statusMsg = "Saved & set as active provider."
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandForest, contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save & Use", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        ProvidersListSection(
            settings = settings,
            activeProviderId = activeProviderId,
            selectedId = selectedId,
            providerVersion = providerVersion,
            serviceRunning = serviceRunning,
            onSelect = onSelectProvider
        )

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ProvidersListSection(
    settings: SettingsRepository,
    activeProviderId: ProviderId,
    selectedId: ProviderId,
    providerVersion: Int,
    serviceRunning: Boolean,
    onSelect: (ProviderId) -> Unit
) {
    val cloudProviders = remember { ProviderRegistry.all.filter { !it.isLocal } }
    val localProviders = remember { ProviderRegistry.all.filter { it.isLocal } }

    Spacer(Modifier.height(2.dp))
    Text("Cloud Providers (16)", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
    cloudProviders.forEach { spec ->
        val subtitle = remember(spec.id, providerVersion) {
            "${settings.getModelFast(spec.id)} • ${if (spec.supportsVision) "Vision+Tree" else "Tree only"}"
        }
        val configured = remember(spec.id, providerVersion) {
            settings.hasKeyOrLocalConfiguredFast(spec.id)
        }
        key(spec.id) {
            ProviderRow(
                providerId = spec.id,
                name = spec.displayName,
                subtitle = subtitle,
                isActive = spec.id == activeProviderId,
                isSelected = spec.id == selectedId,
                isConfigured = configured,
                enabled = !serviceRunning,
                onClick = remember(spec.id, onSelect) { { onSelect(spec.id) } }
            )
        }
    }

    Spacer(Modifier.height(4.dp))
    Text("Local / Self-Hosted Providers", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
    localProviders.forEach { spec ->
        val subtitle = remember(spec.id, providerVersion) {
            "${settings.getModelFast(spec.id)} • ${settings.getBaseUrlFast(spec.id)}"
        }
        val configured = remember(spec.id, providerVersion) {
            settings.hasKeyOrLocalConfiguredFast(spec.id)
        }
        key(spec.id) {
            ProviderRow(
                providerId = spec.id,
                name = spec.displayName,
                subtitle = subtitle,
                isActive = spec.id == activeProviderId,
                isSelected = spec.id == selectedId,
                isConfigured = configured,
                enabled = !serviceRunning,
                onClick = remember(spec.id, onSelect) { { onSelect(spec.id) } }
            )
        }
    }
}

private val AWS_REGION_REGEX = Regex("^[a-z]{2}(?:-gov)?-[a-z]+-\\d+$")
private val AWS_BEDROCK_REGIONAL_BASE_REGEX = Regex(
    "^https://bedrock-runtime\\.[a-z0-9-]+\\.amazonaws\\.com$",
    RegexOption.IGNORE_CASE
)

private fun formatLatencySeconds(latencyMs: Long): String {
    if (latencyMs < 100L) return "<0.1s"
    return String.format(Locale.US, "%.1fs", latencyMs / 1000.0)
}

@Composable
private fun ProviderRow(
    providerId: ProviderId,
    name: String,
    subtitle: String,
    isActive: Boolean,
    isSelected: Boolean,
    isConfigured: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val borderColor = when {
        isActive -> MaterialTheme.colorScheme.primary
        isSelected -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.outline
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.65f)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProviderLogo(providerId = providerId, size = 24.dp)
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(subtitle, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (isActive || isConfigured) BrandGreen.copy(alpha = 0.14f) else Color.Transparent)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = when {
                    isActive -> "ACTIVE"
                    isConfigured -> "SAVED"
                    else -> "SET"
                },
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = if (isActive || isConfigured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
