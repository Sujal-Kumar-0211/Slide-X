@file:OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)

package com.slidex.android

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.with
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.slidex.android.service.SlideXForegroundService
import com.slidex.android.ui.PermissionUtils
import com.slidex.android.ui.screens.DashboardScreen
import com.slidex.android.ui.screens.PermissionsSettingsScreen
import com.slidex.android.ui.screens.ProvidersScreen
import com.slidex.android.ui.screens.SafetyScreen
import com.slidex.android.ui.theme.BrandEmerald
import com.slidex.android.ui.theme.BrandGreen
import com.slidex.android.ui.theme.SlideXTheme
import com.slidex.core.providers.ProviderRegistry

private enum class AppTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    PROVIDERS("Providers", Icons.Default.Build),
    SAFETY("Safety", Icons.Default.Lock),
    SETTINGS("Settings", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as SlideXApp).container
        setContent {
            SlideXTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SlideXRootApp(container)
                }
            }
        }
    }
}

@Composable
private fun SlideXRootApp(container: com.slidex.android.di.AppContainer) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val settings = container.settings
    val activeProviderId by settings.activeProviderId.collectAsState()
    val safety by settings.safetySettings.collectAsState()
    val serviceRunning by settings.serviceRunning.collectAsState()
    val disclosureAccepted by settings.accessibilityDisclosureAccepted.collectAsState()
    val agentEvent by SlideXForegroundService.agentEvent.collectAsState()

    var currentTab by remember { mutableStateOf(AppTab.HOME) }
    var refreshTick by remember { mutableStateOf(0) }

    var overlayOk by remember { mutableStateOf(PermissionUtils.hasOverlay(context)) }
    var a11yOk by remember { mutableStateOf(PermissionUtils.hasAccessibility(context)) }
    var audioOk by remember { mutableStateOf(PermissionUtils.hasAudio(context)) }
    var notifOk by remember { mutableStateOf(PermissionUtils.hasNotifications(context)) }
    var batteryOk by remember { mutableStateOf(PermissionUtils.isIgnoringBatteryOptimizations(context)) }

    val refreshPermissions = {
        overlayOk = PermissionUtils.hasOverlay(context)
        a11yOk = PermissionUtils.hasAccessibility(context)
        audioOk = PermissionUtils.hasAudio(context)
        notifOk = PermissionUtils.hasNotifications(context)
        batteryOk = PermissionUtils.isIgnoringBatteryOptimizations(context)
        refreshTick++
    }

    val audioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshPermissions()
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshPermissions()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshPermissions()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeSpec = ProviderRegistry.get(activeProviderId)
    val activeCfg = remember(activeProviderId, refreshTick) { settings.getProviderConfig(activeProviderId) }
    val providerReady = remember(activeProviderId, refreshTick) { settings.hasKeyOrLocalConfigured(activeProviderId) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Box(modifier = Modifier.weight(1f)) {
            AnimatedContent(
                targetState = currentTab,
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val slideIn = slideInHorizontally(
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                    ) { w -> if (forward) w / 5 else -w / 5 } + fadeIn(tween(180))
                    val slideOut = slideOutHorizontally(
                        animationSpec = spring(dampingRatio = 0.90f, stiffness = Spring.StiffnessMedium)
                    ) { w -> if (forward) -w / 6 else w / 6 } + fadeOut(tween(130))
                    slideIn with slideOut
                }
            ) { tab ->
                when (tab) {
                    AppTab.HOME -> DashboardScreen(
                        serviceRunning = serviceRunning,
                        overlayGranted = overlayOk,
                        accessibilityGranted = a11yOk,
                        audioGranted = audioOk,
                        providerReady = providerReady,
                        activeProvider = activeSpec,
                        activeModel = activeCfg.model,
                        agentMode = safety.agentMode,
                        agentEvent = agentEvent,
                        onModeChange = { mode -> settings.updateSafetySettings { it.copy(agentMode = mode) } },
                        onToggleService = {
                            if (serviceRunning) {
                                SlideXForegroundService.stop(context)
                            } else {
                                if (!overlayOk || !a11yOk) {
                                    currentTab = AppTab.SETTINGS
                                } else {
                                    SlideXForegroundService.start(context)
                                }
                            }
                        },
                        onOpenPermissions = { currentTab = AppTab.SETTINGS },
                        onOpenProviders = { currentTab = AppTab.PROVIDERS },
                        onRunCursorDemo = {
                            if (overlayOk) SlideXForegroundService.triggerCursorDemo(context)
                            else currentTab = AppTab.SETTINGS
                        },
                        onRunCommand = { cmd ->
                            if (!overlayOk || !a11yOk) {
                                currentTab = AppTab.SETTINGS
                            } else {
                                SlideXForegroundService.submitTextCommand(context, cmd)
                            }
                        }
                    )

                    AppTab.PROVIDERS -> ProvidersScreen(
                        settings = settings,
                        llmClient = container.llmClient,
                        activeProviderId = activeProviderId,
                        onActiveChanged = { refreshTick++ }
                    )

                    AppTab.SAFETY -> SafetyScreen(
                        safety = safety,
                        onUpdate = { transform -> settings.updateSafetySettings(transform) }
                    )

                    AppTab.SETTINGS -> PermissionsSettingsScreen(
                        overlayGranted = overlayOk,
                        accessibilityGranted = a11yOk,
                        audioGranted = audioOk,
                        notifGranted = notifOk,
                        batteryIgnored = batteryOk,
                        disclosureAccepted = disclosureAccepted,
                        safety = safety,
                        onRequestOverlay = { PermissionUtils.openOverlaySettings(context) },
                        onAcceptDisclosureAndOpenA11y = {
                            settings.setDisclosureAccepted(true)
                            PermissionUtils.openAccessibilitySettings(context)
                        },
                        onRequestAudio = { audioLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        onRequestNotif = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onRequestBattery = { PermissionUtils.openBatterySettings(context) },
                        onUpdateSafety = { transform -> settings.updateSafetySettings(transform) }
                    )
                }
            }
        }

        // Clean Green Bottom Navigation Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            AppTab.values().forEach { tab ->
                val selected = tab == currentTab
                val pillBg by animateColorAsState(
                    targetValue = if (selected) BrandGreen.copy(alpha = 0.18f) else Color.Transparent,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                )
                val tintColor by animateColorAsState(
                    targetValue = if (selected) BrandEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                )
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(pillBg)
                        .clickable { currentTab = tab }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = tintColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = tab.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = tintColor
                    )
                }
            }
        }
    }
}
