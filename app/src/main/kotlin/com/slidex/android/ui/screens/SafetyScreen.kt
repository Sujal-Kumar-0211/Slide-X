package com.slidex.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slidex.android.ui.theme.ShieldCheckIcon
import com.slidex.core.model.SafetySettings

@Composable
fun SafetyScreen(
    safety: SafetySettings,
    serviceRunning: Boolean = false,
    onUpdate: ((SafetySettings) -> SafetySettings) -> Unit
) {
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Clean header (NO Premium badge, NO red Tier-0 card)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            ShieldCheckIcon(tint = MaterialTheme.colorScheme.primary, sizeDp = 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Safety & Privacy",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Choose what Slide-X runs automatically or asks before doing.",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (serviceRunning) {
            ServiceRunningLockBanner("Slide-X is running. Stop Slide-X on Home to change safety settings.")
        }

        // Privacy & Security Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
                .alpha(if (serviceRunning) 0.65f else 1f)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Privacy & Security",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 15.5.sp
                )
                Text(
                    text = "• API keys stay encrypted in Android Keystore (AES-256-GCM).\n• Cloud backup and device transfer are disabled.\n• Public endpoints require HTTPS and temporary paste data is cleared automatically.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(2.dp))
                ToggleRow(
                    label = "Redact passwords, OTPs & keys from AI",
                    checked = safety.protectSensitiveFields,
                    enabled = !serviceRunning
                ) { v ->
                    onUpdate { it.copy(protectSensitiveFields = v) }
                }
                ToggleRow(
                    label = "Block AI screenshots on private screens",
                    checked = safety.blockSensitiveScreenshots,
                    enabled = !serviceRunning
                ) { v ->
                    onUpdate { it.copy(blockSensitiveScreenshots = v) }
                }
            }
        }

        // Allowed Sensitive Actions Card (ON = AI performs automatically; OFF = modal Allow / Deny popup on screen)
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
                .alpha(if (serviceRunning) 0.65f else 1f)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Allowed Sensitive Actions",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp
                )
                Text(
                    text = "Turn ON actions you want Slide-X to perform automatically without asking. Actions left OFF will pause and show an Allow / Deny popup on screen before running. Payments, UPI, banking, password vaults, and emergency calls are always blocked.",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp
                )
                ToggleRow("Allow password, OTP & login actions", !safety.confirmSensitiveAuth, enabled = !serviceRunning) { allow ->
                    onUpdate { it.copy(confirmSensitiveAuth = !allow) }
                }
                ToggleRow("Allow app uninstall / deactivate", !safety.confirmUninstall, enabled = !serviceRunning) { allow ->
                    onUpdate { it.copy(confirmUninstall = !allow) }
                }
                ToggleRow("Allow delete, clear data & factory reset", !safety.confirmDelete, enabled = !serviceRunning) { allow ->
                    onUpdate { it.copy(confirmDelete = !allow) }
                }
                ToggleRow("Allow security, lock, admin & sign out", !safety.confirmSecurityChanges, enabled = !serviceRunning) { allow ->
                    onUpdate { it.copy(confirmSecurityChanges = !allow) }
                }
                ToggleRow("Allow granting app permissions", !safety.confirmPermissions, enabled = !serviceRunning) { allow ->
                    onUpdate { it.copy(confirmPermissions = !allow) }
                }
                ToggleRow("Allow placing phone calls", !safety.confirmCalls, enabled = !serviceRunning) { allow ->
                    onUpdate { it.copy(confirmCalls = !allow) }
                }
                ToggleRow("Allow APK installs, downloads & exports", !safety.confirmDownloadsAndInstalls, enabled = !serviceRunning) { allow ->
                    onUpdate { it.copy(confirmDownloadsAndInstalls = !allow) }
                }
                ToggleRow("Allow pressing Send on messages", !safety.confirmSendMessage, enabled = !serviceRunning) { allow ->
                    onUpdate { it.copy(confirmSendMessage = !allow) }
                }
                ToggleRow("Allow publishing public posts", !safety.confirmPublicPost, enabled = !serviceRunning) { allow ->
                    onUpdate { it.copy(confirmPublicPost = !allow) }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(
                    if (checked) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(13.dp)
            )
        }
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = { if (enabled) onChange(it) }
        )
    }
}
