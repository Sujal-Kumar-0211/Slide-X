@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.slidex.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slidex.android.ui.theme.AppThemeMode
import com.slidex.android.ui.theme.BrandForest
import com.slidex.android.ui.theme.BrandGreen
import com.slidex.android.ui.theme.SafetyAmber
import com.slidex.core.branding.BrandingConfig
import com.slidex.core.model.SafetySettings

@Composable
fun PermissionsSettingsScreen(
    overlayGranted: Boolean,
    accessibilityGranted: Boolean,
    micGranted: Boolean,
    notifGranted: Boolean,
    batteryIgnored: Boolean,
    disclosureAccepted: Boolean,
    safety: SafetySettings,
    themeMode: AppThemeMode,
    serviceRunning: Boolean = false,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onRequestOverlay: () -> Unit,
    onAcceptDisclosureAndOpenA11y: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestNotif: () -> Unit,
    onRequestBattery: () -> Unit,
    onUpdateSafety: ((SafetySettings) -> SafetySettings) -> Unit
) {
    var showDisclosure by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    if (showDisclosure && !serviceRunning) {
        AlertDialog(
            onDismissRequest = { showDisclosure = false },
            title = { Text("Accessibility Service Disclosure", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "${BrandingConfig.APP_NAME} uses Android's AccessibilityService strictly to read visible UI structure and carry out your requested English, Hindi, and Hinglish commands (taps, swipes, and typing).\n\nPayment, banking, and password vault apps are blocked, and sensitive fields are redacted before leaving your phone.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDisclosure = false
                        onAcceptDisclosureAndOpenA11y()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandForest, contentColor = Color.White)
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
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Clean header (NO Premium badge, NO info icon)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Settings",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Permissions and preferences.",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (serviceRunning) {
            ServiceRunningLockBanner("Slide-X is running. Stop Slide-X on Home to change settings or permissions.")
        }

        // Permissions Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
                .alpha(if (serviceRunning) 0.65f else 1f)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Permissions & Controls", fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
                PermissionRow("Display Over Other Apps", "Shows the active pointer cursor on screen", overlayGranted, !serviceRunning, onRequestOverlay)
                PermissionRow(
                    "Accessibility Service",
                    "Read UI tree & execute clicks/typing",
                    accessibilityGranted,
                    !serviceRunning
                ) {
                    if (disclosureAccepted) onAcceptDisclosureAndOpenA11y() else showDisclosure = true
                }
                PermissionRow("Microphone", "Listen for English, Hindi & Hinglish commands", micGranted, !serviceRunning, onRequestMic)
                PermissionRow("Notifications", "Stop control inside notification bar", notifGranted, !serviceRunning, onRequestNotif)
                PermissionRow("Ignore Battery Optimization", "Prevents OS killing agent in background", batteryIgnored, !serviceRunning, onRequestBattery)
            }
        }

        // Clean Preferences Card (Theme selector + Typing ring + Vision fallback)
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
                .alpha(if (serviceRunning) 0.65f else 1f)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Preferences", fontWeight = FontWeight.Bold, fontSize = 15.5.sp)

                Text("App Theme", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AppThemeMode.values().forEach { mode ->
                        val selected = mode == themeMode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .clickable(enabled = !serviceRunning) { onThemeModeChange(mode) }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                SettingSwitch("Typing ring pulse per letter (arrow hidden)", safety.typingRingEnabled, enabled = !serviceRunning) { v ->
                    onUpdateSafety { it.copy(typingRingEnabled = v) }
                }
                SettingSwitch("Live screen vision (API 30+)", safety.visionFallbackEnabled, enabled = !serviceRunning) { v ->
                    onUpdateSafety { it.copy(visionFallbackEnabled = v) }
                }
                SettingSwitch("Hands-free silent voice listener", safety.handsFreeVoiceEnabled, enabled = !serviceRunning) { v ->
                    onUpdateSafety { it.copy(handsFreeVoiceEnabled = v) }
                }
                Text(
                    text = "Supports English, Hindi & Hinglish commands. Gemini, OpenAI & Groq use silent native multilingual audio with zero Google mic sound or phone audio muting. Other providers use bundled offline English voice recognition (Hindi/Hinglish text commands work across all providers).",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }

        // Subtle branding footer card
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("App Info", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(
                    "Name: ${BrandingConfig.APP_NAME} • ID: ${BrandingConfig.PACKAGE_ID} • v${BrandingConfig.VERSION_LABEL}",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun PermissionRow(title: String, desc: String, granted: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
            Text(desc, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val activeGreen = MaterialTheme.colorScheme.primary
        OutlinedButton(
            enabled = if (granted) false else enabled,
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (granted) activeGreen.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (granted) BrandGreen.copy(alpha = 0.16f) else Color.Transparent,
                contentColor = if (granted) activeGreen else SafetyAmber,
                disabledContainerColor = if (granted) BrandGreen.copy(alpha = 0.16f) else Color.Transparent,
                disabledContentColor = if (granted) activeGreen else SafetyAmber.copy(alpha = 0.45f)
            ),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier
                .width(90.dp)
                .height(40.dp)
        ) {
            Text(
                text = if (granted) "Allowed" else "Allow",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = { if (enabled) onChange(it) }
        )
    }
}
