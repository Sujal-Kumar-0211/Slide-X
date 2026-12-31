package com.slidex.android.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slidex.android.R
import com.slidex.android.ui.theme.BrandForest
import com.slidex.android.ui.theme.BrandGreen
import com.slidex.android.ui.theme.ProviderLogo
import com.slidex.android.ui.theme.SafetyAmber
import com.slidex.android.ui.theme.SafetyRed
import com.slidex.android.ui.theme.ShieldCheckIcon
import com.slidex.android.ui.theme.StopSquareIcon
import com.slidex.android.ui.theme.rememberPressSource
import com.slidex.android.ui.theme.springPressScale
import com.slidex.core.branding.BrandingConfig
import com.slidex.core.model.AgentEvent
import com.slidex.core.model.ProviderSpec

@Composable
fun DashboardScreen(
    serviceRunning: Boolean,
    overlayGranted: Boolean,
    accessibilityGranted: Boolean,
    micGranted: Boolean,
    providerReady: Boolean,
    showProviderWarning: Boolean,
    activeProvider: ProviderSpec,
    activeModel: String,
    agentEvent: AgentEvent,
    onToggleService: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenProviders: () -> Unit
) {
    val scroll = rememberScrollState()
    val startBtnInteraction = rememberPressSource()
    var readinessExpanded by remember { mutableStateOf(true) }

    val mainBtnColor by animateColorAsState(
        targetValue = if (serviceRunning) SafetyRed else BrandForest,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Clean Brand Header: Original curvy Slide-X logo + Title + "Voice Control AI Agent"
        // (No Premium badge, no top-right gear icon)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.ic_logo_squircle),
                contentDescription = BrandingConfig.APP_NAME,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = BrandingConfig.APP_NAME,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "This AI agent can listen your voice and control your screen.",
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Transient Error / Blocked Pill (only shown when actually blocked or failed)
        if (agentEvent is AgentEvent.Blocked || agentEvent is AgentEvent.Failed) {
            val isBlocked = agentEvent is AgentEvent.Blocked
            val message = if (agentEvent is AgentEvent.Blocked) {
                "Blocked: ${agentEvent.reason}"
            } else {
                "Error: ${(agentEvent as AgentEvent.Failed).error.take(120)}"
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SafetyRed.copy(alpha = 0.12f))
                    .border(1.dp, SafetyRed.copy(alpha = 0.30f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = SafetyRed,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = message,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = SafetyRed,
                    modifier = Modifier.weight(1f)
                )
                if (isBlocked) {
                    Spacer(Modifier.width(4.dp))
                }
            }
        }

        // Clean Solid Start / Stop Pill Button (requires a configured provider to start)
        Button(
            onClick = onToggleService,
            interactionSource = startBtnInteraction,
            shape = RoundedCornerShape(28.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = mainBtnColor,
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .springPressScale(startBtnInteraction)
        ) {
            if (serviceRunning) {
                StopSquareIcon(tint = Color.White, modifier = Modifier.size(18.dp))
            } else {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (serviceRunning) "Stop Slide-X" else "Start Slide-X",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        }
        AnimatedVisibility(visible = showProviderWarning && !serviceRunning && !providerReady) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SafetyAmber.copy(alpha = 0.12f))
                    .border(1.dp, SafetyAmber.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    .clickable { onOpenProviders() }
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = SafetyAmber,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Set up an AI provider first to enable Start Slide-X.",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = SafetyAmber,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Active Provider Card (No lightning-bolt circle icon on the left)
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !serviceRunning) { onOpenProviders() },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Active Provider",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ProviderLogo(providerId = activeProvider.id, size = 24.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = activeProvider.displayName,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "Model: $activeModel • ${activeProvider.latencyTier.label}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (providerReady) BrandGreen.copy(alpha = 0.16f) else SafetyAmber.copy(alpha = 0.16f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (providerReady) "Ready" else "Setup",
                            color = if (providerReady) MaterialTheme.colorScheme.primary else SafetyAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                OutlinedButton(
                    enabled = !serviceRunning,
                    onClick = onOpenProviders,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (serviceRunning) "Stop Slide-X to Change Provider" else "Change Provider or Model",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // System Readiness Card (ShieldCheck + expandable chevron + check-circle rows)
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { readinessExpanded = !readinessExpanded },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ShieldCheckIcon(tint = MaterialTheme.colorScheme.primary, sizeDp = 24.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "System Readiness",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (readinessExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                AnimatedVisibility(visible = readinessExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        ReadinessRow("Overlay Permission", overlayGranted)
                        ReadinessRow("Accessibility Service", accessibilityGranted)
                        ReadinessRow("Microphone Permission", micGranted)
                        ReadinessRow("AI Provider Configured", providerReady)
                        if (!overlayGranted || !accessibilityGranted || !micGranted) {
                            Spacer(Modifier.height(2.dp))
                            OutlinedButton(
                                enabled = !serviceRunning,
                                onClick = onOpenPermissions,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Open Permissions Setup", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // Key Features / Introduction Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text(
                    text = "Key Features",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FeatureIntroRow(
                    title = "Free Autonomous Cursor",
                    desc = "Glides naturally across apps to open icons, tap, scroll, and navigate without floating logo clutter."
                )
                FeatureIntroRow(
                    title = "Direct Typing & Paste Fallback",
                    desc = "Hides the arrow while typing with subtle ring pulses and handles stubborn fields reliably."
                )
                FeatureIntroRow(
                    title = "BYOK & Local AI Models",
                    desc = "Connect 16 cloud providers or your own local Ollama / OpenAI-compatible server with live model search."
                )
                FeatureIntroRow(
                    title = "Built-In Safety & Privacy",
                    desc = "Keys stay encrypted in Android Keystore, sensitive fields are redacted, and payments/vaults stay blocked."
                )
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun FeatureIntroRow(title: String, desc: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(top = 5.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = desc,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ReadinessRow(label: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (granted) MaterialTheme.colorScheme.primary else SafetyAmber.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (granted) Icons.Default.Check else Icons.Default.Warning,
                contentDescription = null,
                tint = if (granted) MaterialTheme.colorScheme.onPrimary else SafetyAmber,
                modifier = Modifier.size(14.dp)
            )
        }
        Text(label, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (granted) BrandGreen.copy(alpha = 0.16f) else SafetyAmber.copy(alpha = 0.16f))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = if (granted) "Ready" else "Setup",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (granted) MaterialTheme.colorScheme.primary else SafetyAmber
            )
        }
    }
}
