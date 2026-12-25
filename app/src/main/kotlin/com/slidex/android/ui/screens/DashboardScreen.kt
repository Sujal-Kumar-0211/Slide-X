package com.slidex.android.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.slidex.android.ui.theme.AuroraGlowBackdrop
import com.slidex.android.ui.theme.BrandEmerald
import com.slidex.android.ui.theme.BrandGreen
import com.slidex.android.ui.theme.PulsingStatusDot
import com.slidex.android.ui.theme.SafetyAmber
import com.slidex.android.ui.theme.SafetyRed
import com.slidex.android.ui.theme.rememberPressSource
import com.slidex.android.ui.theme.springPressScale
import com.slidex.core.branding.BrandingConfig
import com.slidex.core.model.AgentEvent
import com.slidex.core.model.AgentMode
import com.slidex.core.model.ProviderSpec

@Composable
fun DashboardScreen(
    serviceRunning: Boolean,
    overlayGranted: Boolean,
    accessibilityGranted: Boolean,
    audioGranted: Boolean,
    providerReady: Boolean,
    activeProvider: ProviderSpec,
    activeModel: String,
    agentMode: AgentMode,
    agentEvent: AgentEvent,
    onModeChange: (AgentMode) -> Unit,
    onToggleService: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenProviders: () -> Unit
) {
    val scroll = rememberScrollState()
    val startBtnInteraction = rememberPressSource()
    val mainBtnColor by animateColorAsState(
        targetValue = if (serviceRunning) SafetyRed else BrandGreen,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Clean Hero Header Card with GPU Ambient Emerald Aurora
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(24.dp))
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                AuroraGlowBackdrop(
                    modifier = Modifier.matchParentSize(),
                    active = serviceRunning || agentEvent is AgentEvent.Listening || agentEvent is AgentEvent.Running
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp)
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_logo_squircle),
                        contentDescription = BrandingConfig.APP_NAME,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = BrandingConfig.APP_NAME,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "English voice control • Payments blocked",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PulsingStatusDot(
                                color = when (agentEvent) {
                                    is AgentEvent.Blocked, is AgentEvent.Failed -> SafetyRed
                                    is AgentEvent.ConfirmNeeded -> SafetyAmber
                                    else -> if (serviceRunning) BrandGreen else Color.Gray
                                },
                                active = serviceRunning,
                                size = 8.dp
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = when (agentEvent) {
                                    is AgentEvent.Listening -> "Cursor active • Listening..."
                                    is AgentEvent.Running -> if (agentEvent.fastPath) "Moving cursor..." else "Running step ${agentEvent.step}..."
                                    is AgentEvent.Blocked -> "Blocked: ${agentEvent.reason}"
                                    is AgentEvent.Ignored -> "Ignored (English only)"
                                    is AgentEvent.Failed -> "Error: ${agentEvent.error.take(44)}"
                                    is AgentEvent.ConfirmNeeded -> "Awaiting approval"
                                    AgentEvent.Idle -> if (serviceRunning) "Cursor active & ready" else "Stopped"
                                },
                                fontSize = 12.sp,
                                color = when (agentEvent) {
                                    is AgentEvent.Blocked, is AgentEvent.Failed -> SafetyRed
                                    is AgentEvent.ConfirmNeeded -> SafetyAmber
                                    else -> if (serviceRunning) BrandEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }

        // Dual-Mode Selector ("Do It For Me" autonomous vs "Guide Me" visual annotations)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AgentMode.values().forEach { mode ->
                val selected = mode == agentMode
                val bg by animateColorAsState(
                    targetValue = if (selected) BrandGreen.copy(alpha = 0.22f) else Color.Transparent,
                    animationSpec = spring(stiffness = Spring.StiffnessMedium)
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bg)
                        .clickable { onModeChange(mode) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (mode == AgentMode.AUTO) "Do It For Me" else "Guide Me (Draw)",
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) BrandEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Primary Start / Stop Button
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = onToggleService,
                interactionSource = startBtnInteraction,
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = mainBtnColor,
                    contentColor = if (serviceRunning) Color.White else Color(0xFF042111)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .springPressScale(startBtnInteraction)
            ) {
                Text(
                    text = if (serviceRunning) "Stop Slide-X" else "Start Slide-X",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
            Text(
                text = if (serviceRunning) {
                    "Cursor is active on screen. Pull down the notification bar to Stop."
                } else {
                    "Shows the pointer cursor on screen and listens automatically. Stop anytime from the notification bar."
                },
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        // Active Provider Summary
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Active Provider", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        text = if (providerReady) "Ready" else "Setup Needed",
                        color = if (providerReady) BrandEmerald else SafetyAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(activeProvider.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "Model: $activeModel • ${activeProvider.latencyTier.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onOpenProviders,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Change Provider or Model")
                }
            }
        }

        // Clean Single-Line Readiness Checklist Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("System Readiness", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                ReadinessRow("Overlay Permission", overlayGranted)
                ReadinessRow("Accessibility Service", accessibilityGranted)
                ReadinessRow("Microphone Access", audioGranted)
                ReadinessRow("AI Provider Configured", providerReady)
                if (!overlayGranted || !accessibilityGranted || !audioGranted) {
                    Spacer(Modifier.height(2.dp))
                    OutlinedButton(
                        onClick = onOpenPermissions,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Open Permissions Setup")
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ReadinessRow(label: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (granted) BrandGreen.copy(alpha = 0.16f) else SafetyAmber.copy(alpha = 0.16f))
                .padding(horizontal = 9.dp, vertical = 3.dp)
        ) {
            Text(
                text = if (granted) "READY" else "SETUP",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = if (granted) BrandEmerald else SafetyAmber
            )
        }
    }
}
