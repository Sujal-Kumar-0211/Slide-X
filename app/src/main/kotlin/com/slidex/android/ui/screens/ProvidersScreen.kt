@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.slidex.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slidex.android.data.SettingsRepository
import com.slidex.android.ui.theme.BrandEmerald
import com.slidex.android.ui.theme.BrandGreen
import com.slidex.android.ui.theme.SafetyRed
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderId
import com.slidex.core.providers.AgentLlmClient
import com.slidex.core.providers.ProviderRegistry
import kotlinx.coroutines.launch

@Composable
fun ProvidersScreen(
    settings: SettingsRepository,
    llmClient: AgentLlmClient,
    activeProviderId: ProviderId,
    onActiveChanged: () -> Unit
) {
    var selectedId by remember { mutableStateOf(activeProviderId) }
    val selectedSpec = ProviderRegistry.get(selectedId)
    val initialCfg = remember(selectedId) { settings.getProviderConfig(selectedId) }

    var apiKey by remember(selectedId) { mutableStateOf(initialCfg.apiKey) }
    var baseUrl by remember(selectedId) { mutableStateOf(initialCfg.baseUrl) }
    var model by remember(selectedId) { mutableStateOf(initialCfg.model) }
    var region by remember(selectedId) { mutableStateOf(initialCfg.region) }
    var azureApiVer by remember(selectedId) { mutableStateOf(initialCfg.azureApiVersion) }
    var statusMsg by remember(selectedId) { mutableStateOf("") }
    var statusOk by remember(selectedId) { mutableStateOf(true) }
    var testing by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("AI Providers (BYOK & Local)", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "16 Cloud + Local Ollama / OpenAI-compat. Strictly NO Chinese AI providers or models allowed.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Editor Card for Selected Provider
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, BrandGreen.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(selectedSpec.displayName, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(BrandGreen.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = if (selectedSpec.isLocal) "LOCAL" else selectedSpec.latencyTier.label.uppercase(),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = BrandEmerald
                        )
                    }
                }
                Text(selectedSpec.notes, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = {
                        Text(if (selectedSpec.isLocal) "Optional Bearer Auth Token" else "API Key (Encrypted in Keystore)")
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )

                if (selectedSpec.supportsCustomBaseUrl) {
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Base URL (LAN http:// or https://)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text(if (selectedId == ProviderId.AZURE_FOUNDRY) "Deployment Name" else "Model ID (Non-Chinese)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Quick non-Chinese suggested model chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    selectedSpec.suggestedModels.forEach { suggestion ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (model == suggestion) BrandGreen.copy(alpha = 0.25f)
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .clickable { model = suggestion }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(suggestion, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                if (selectedId == ProviderId.AWS_BEDROCK) {
                    OutlinedTextField(
                        value = region,
                        onValueChange = { region = it },
                        label = { Text("AWS Region (e.g. us-east-1)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (selectedId == ProviderId.AZURE_FOUNDRY) {
                    OutlinedTextField(
                        value = azureApiVer,
                        onValueChange = { azureApiVer = it },
                        label = { Text("Azure API Version") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (statusMsg.isNotEmpty()) {
                    Text(
                        text = statusMsg,
                        fontSize = 12.sp,
                        color = if (statusOk) BrandEmerald else SafetyRed,
                        fontWeight = FontWeight.Medium
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        enabled = !testing,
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
                            testing = true
                            statusMsg = "Testing connection..."
                            scope.launch {
                                val res = llmClient.testConnection(cfg)
                                statusOk = res.ok
                                statusMsg = res.message
                                testing = false
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (testing) "Testing..." else "Test")
                    }

                    Button(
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
                            statusOk = true
                            statusMsg = "Saved & set as active provider."
                            onActiveChanged()
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = Color(0xFF042111)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save & Use", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        Text("Cloud Providers (16)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        ProviderRegistry.all.filter { !it.isLocal }.forEach { spec ->
            ProviderRow(
                name = spec.displayName,
                subtitle = "${spec.defaultModel} • ${if (spec.supportsVision) "Vision+Tree" else "Tree only"}",
                isActive = spec.id == activeProviderId,
                isSelected = spec.id == selectedId,
                isConfigured = settings.hasKeyOrLocalConfigured(spec.id),
                onClick = { selectedId = spec.id }
            )
        }

        Spacer(Modifier.height(4.dp))
        Text("Local / Self-Hosted Providers", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        ProviderRegistry.all.filter { it.isLocal }.forEach { spec ->
            ProviderRow(
                name = spec.displayName,
                subtitle = spec.defaultBaseUrl,
                isActive = spec.id == activeProviderId,
                isSelected = spec.id == selectedId,
                isConfigured = settings.hasKeyOrLocalConfigured(spec.id),
                onClick = { selectedId = spec.id }
            )
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ProviderRow(
    name: String,
    subtitle: String,
    isActive: Boolean,
    isSelected: Boolean,
    isConfigured: Boolean,
    onClick: () -> Unit
) {
    val borderColor = when {
        isActive -> BrandGreen
        isSelected -> BrandEmerald.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.outline
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                isActive -> "ACTIVE"
                isConfigured -> "SAVED"
                else -> "SET"
            },
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = if (isActive || isConfigured) BrandEmerald else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
