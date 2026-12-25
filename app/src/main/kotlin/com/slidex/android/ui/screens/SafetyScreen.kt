package com.slidex.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slidex.android.ui.theme.BrandEmerald
import com.slidex.android.ui.theme.BrandGreen
import com.slidex.android.ui.theme.SafetyRed
import com.slidex.core.model.SafetySettings

@Composable
fun SafetyScreen(
    safety: SafetySettings,
    onUpdate: ((SafetySettings) -> SafetySettings) -> Unit
) {
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Two-Tier Safety Shield", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        // Non-bypassable Tier 0 Payments Block
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SafetyRed.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Tier 0 — Payments Permanently Blocked", fontWeight = FontWeight.Bold, color = SafetyRed, fontSize = 15.sp)
                Text(
                    "UPI, Google Pay, PhonePe, Paytm, BHIM, PayPal, banking apps, crypto wallets, CVV, OTP, UPI PIN, and checkout buttons can never be clicked or automated. This lock cannot be disabled.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Strict Policy Cards
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, BrandGreen.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("English-Only & Non-Chinese Policy", fontWeight = FontWeight.Bold, color = BrandEmerald, fontSize = 14.sp)
                Text(
                    "• Non-English voice or text commands are silently ignored before hitting the screen or AI model.\n• Chinese AI providers, endpoints, and model families are blocked locally across all cloud hubs and local servers.\n• OpenRouter requests automatically include provider.ignore rules.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Configurable Tier 2 Confirmation Toggles
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Tier 2 — Confirm Before Sensitive Actions", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "Regular navigation, clicks, scrolling, and typing execute automatically (Tier 1, zero reply). Toggle confirmation checks below:",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                ToggleRow("Confirm app uninstall / deactivate", safety.confirmUninstall) { v ->
                    onUpdate { it.copy(confirmUninstall = v) }
                }
                ToggleRow("Confirm delete all / factory reset", safety.confirmDelete) { v ->
                    onUpdate { it.copy(confirmDelete = v) }
                }
                ToggleRow("Confirm security & lock changes", safety.confirmSecurityChanges) { v ->
                    onUpdate { it.copy(confirmSecurityChanges = v) }
                }
                ToggleRow("Confirm pressing Send on messages", safety.confirmSendMessage) { v ->
                    onUpdate { it.copy(confirmSendMessage = v) }
                }
                ToggleRow("Confirm publishing public posts", safety.confirmPublicPost) { v ->
                    onUpdate { it.copy(confirmPublicPost = v) }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
