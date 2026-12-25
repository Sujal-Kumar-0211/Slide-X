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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slidex.android.ui.theme.BrandEmerald
import com.slidex.android.ui.theme.BrandGreen
import com.slidex.android.ui.theme.SafetyAmber
import com.slidex.core.branding.BrandingConfig
import com.slidex.core.model.SafetySettings

@Composable
fun PermissionsSettingsScreen(
    overlayGranted: Boolean,
    accessibilityGranted: Boolean,
    audioGranted: Boolean,
    notifGranted: Boolean,
    batteryIgnored: Boolean,
    disclosureAccepted: Boolean,
    safety: SafetySettings,
    onRequestOverlay: () -> Unit,
    onAcceptDisclosureAndOpenA11y: () -> Unit,
    onRequestAudio: () -> Unit,
    onRequestNotif: () -> Unit,
    onRequestBattery: () -> Unit,
    onUpdateSafety: ((SafetySettings) -> SafetySettings) -> Unit
) {
    var showDisclosure by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    if (showDisclosure) {
        AlertDialog(
            onDismissRequest = { showDisclosure = false },
            title = { Text("Accessibility Service Disclosure", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "${BrandingConfig.APP_NAME} uses Android's AccessibilityService strictly to read visible UI structure and carry out your English voice or text commands (taps, swipes, typing, and visual guidance).\n\nPayment, UPI, banking, and checkout flows are permanently blocked. No screen data leaves your phone except to the API provider or local server you explicitly configure.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDisclosure = false
                        onAcceptDisclosureAndOpenA11y()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = Color(0xFF042111))
                ) {
                    Text("Agree & Open Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisclosure = false }) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Permissions & Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        // Permissions Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Required Permissions", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                PermissionRow("Display Over Other Apps", "Floating bubble & exact cursor overlay", overlayGranted, onRequestOverlay)
                PermissionRow(
                    "Accessibility Service",
                    "Read UI tree & execute clicks/typing",
                    accessibilityGranted
                ) {
                    if (disclosureAccepted) onAcceptDisclosureAndOpenA11y() else showDisclosure = true
                }
                PermissionRow("Microphone", "English voice commands", audioGranted, onRequestAudio)
                PermissionRow("Notifications", "Persistent foreground service control", notifGranted, onRequestNotif)
                PermissionRow("Ignore Battery Optimization", "Prevents OS killing agent in background", batteryIgnored, onRequestBattery)
            }
        }

        // Motion & Agent Preferences Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Cursor & Execution Tuning", fontWeight = FontWeight.Bold, fontSize = 15.sp)

                Text(
                    "Cursor Glide Speed: ${String.format("%.1f", safety.cursorSpeedMultiplier)}x",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Slider(
                    value = safety.cursorSpeedMultiplier,
                    onValueChange = { v -> onUpdateSafety { it.copy(cursorSpeedMultiplier = v) } },
                    valueRange = 0.6f..2.0f
                )

                SettingSwitch("Typing ring pulse per letter (arrow hidden)", safety.typingRingEnabled) { v ->
                    onUpdateSafety { it.copy(typingRingEnabled = v) }
                }
                SettingSwitch("Visual guide highlights (point / circle)", safety.guideOverlayEnabled) { v ->
                    onUpdateSafety { it.copy(guideOverlayEnabled = v) }
                }
                SettingSwitch("Vision screenshot fallback (API 30+)", safety.visionFallbackEnabled) { v ->
                    onUpdateSafety { it.copy(visionFallbackEnabled = v) }
                }
                SettingSwitch("Live continuous voice (hands-free redirect)", safety.continuousVoiceEnabled) { v ->
                    onUpdateSafety { it.copy(continuousVoiceEnabled = v) }
                }

                Spacer(Modifier.height(4.dp))
                Text("English Voice Locale", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("en-US", "en-IN", "en-GB").forEach { locale ->
                        val active = safety.voiceLocale == locale
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) BrandGreen.copy(alpha = 0.24f) else MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.dp, if (active) BrandGreen else MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                                .clickable { onUpdateSafety { it.copy(voiceLocale = locale) } }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(locale, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Branding placeholder note
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Branding Placeholder", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(
                    "Name: ${BrandingConfig.APP_NAME} • ID: ${BrandingConfig.PACKAGE_ID} • v${BrandingConfig.VERSION_LABEL}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun PermissionRow(title: String, desc: String, granted: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(desc, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) {
            Text("ALLOWED", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = BrandEmerald)
        } else {
            OutlinedButton(onClick = onClick, shape = RoundedCornerShape(10.dp)) {
                Text("Allow", fontSize = 12.sp, color = SafetyAmber)
            }
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
