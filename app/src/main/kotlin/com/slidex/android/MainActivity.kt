package com.slidex.android

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.forEachGesture
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.slidex.android.service.SlideXForegroundService
import com.slidex.android.ui.LocalTextInputBoundsRegistry
import com.slidex.android.ui.PermissionUtils
import com.slidex.android.ui.TextInputBoundsRegistry
import com.slidex.android.ui.screens.DashboardScreen
import com.slidex.android.ui.screens.PermissionsSettingsScreen
import com.slidex.android.ui.screens.ProvidersScreen
import com.slidex.android.ui.screens.SafetyScreen
import com.slidex.android.ui.theme.AppThemeMode
import com.slidex.android.ui.theme.SlideXTheme
import com.slidex.core.model.AgentEvent
import com.slidex.core.providers.ProviderRegistry
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private enum class AppTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    PROVIDERS("Providers", Icons.Default.Build),
    SAFETY("Safety", Icons.Default.Lock),
    SETTINGS("Settings", Icons.Default.Settings)
}

private val APP_TABS = AppTab.values().toList()
private val MAX_TAB_PAGE = APP_TABS.lastIndex.toFloat()
private val TAB_SETTLE_SPRING = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = 750f
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val activityCreatedUptimeMs = SystemClock.uptimeMillis()
        val coldElapsedMs = activityCreatedUptimeMs - Process.getStartUptimeMillis()
        val splashAnchorUptimeMs = if (coldElapsedMs in 0L..2_500L) {
            Process.getStartUptimeMillis()
        } else {
            activityCreatedUptimeMs
        }
        requestHighRefreshRate()
        val container = (application as SlideXApp).container
        setContent {
            val themeMode by container.settings.themeMode.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val useDark = when (themeMode) {
                AppThemeMode.SYSTEM -> systemDark
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }
            SlideXTheme(darkTheme = useDark) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SlideXRootApp(
                        container = container,
                        themeMode = themeMode,
                        useDark = useDark,
                        splashAnchorUptimeMs = splashAnchorUptimeMs
                    )
                }
            }
        }
    }

    /** Unlocks native 90Hz / 120Hz display refresh rate at current resolution when supported. */
    private fun requestHighRefreshRate() {
        try {
            val disp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val current = disp.mode
            val best = disp.supportedModes
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate }
            if (best != null && best.modeId != current.modeId) {
                val lp = window.attributes
                lp.preferredDisplayModeId = best.modeId
                window.attributes = lp
            }
        } catch (_: Exception) {
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SlideXRootApp(
    container: com.slidex.android.di.AppContainer,
    themeMode: AppThemeMode,
    useDark: Boolean,
    splashAnchorUptimeMs: Long
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    val settings = container.settings
    val activeProviderId by settings.activeProviderId.collectAsState()
    val providerVersion by settings.providerVersion.collectAsState()
    val safety by settings.safetySettings.collectAsState()
    val serviceRunning by settings.serviceRunning.collectAsState()
    val disclosureAccepted by settings.accessibilityDisclosureAccepted.collectAsState()
    // Only recompose root UI on actionable Blocked/Failed alerts (ignore noisy Listening/Running flips)
    val alertEventFlow = remember {
        SlideXForegroundService.agentEvent
            .map { event ->
                when (event) {
                    is AgentEvent.Blocked, is AgentEvent.Failed -> event
                    else -> AgentEvent.Idle
                }
            }
            .distinctUntilChanged()
    }
    val alertEvent by alertEventFlow.collectAsState(initial = AgentEvent.Idle)

    var currentTab by remember { mutableStateOf(AppTab.HOME) }
    var visitedTabs by remember { mutableStateOf(setOf(AppTab.HOME)) }
    var showProviderWarning by remember { mutableStateOf(false) }
    var showSplash by rememberSaveable { mutableStateOf(true) }
    var isDragging by remember { mutableStateOf(false) }

    // Pre-warm remaining lightweight tabs after splash fades so every first tab tap is 0ms GPU slide
    LaunchedEffect(showSplash) {
        if (!showSplash) {
            for (tab in APP_TABS) {
                if (tab !in visitedTabs) {
                    delay(120L)
                    visitedTabs = visitedTabs + tab
                }
            }
        }
    }

    // Phase-deferred horizontal swipe pager state (read only inside graphicsLayer for 0 per-frame recompositions)
    val containerWidthPx = remember {
        mutableStateOf(context.resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(1f))
    }
    val pageOffset = remember { Animatable(0f) }
    var transitionFromTab by remember { mutableStateOf<AppTab?>(null) }
    val transitionProgress = remember { Animatable(1f) }
    var navAnimationJob by remember { mutableStateOf<Job?>(null) }

    val navigateToTab = remember(coroutineScope) {
        { target: AppTab ->
            val from = currentTab
            if (target !in visitedTabs) {
                visitedTabs = visitedTabs + target
            }
            if (!(target == from && transitionFromTab == null && pageOffset.value == target.ordinal.toFloat())) {
                navAnimationJob?.cancel()
                isDragging = false
                currentTab = target
                if (abs(target.ordinal - from.ordinal) > 1) {
                    transitionFromTab = from
                    lateinit var job: Job
                    job = coroutineScope.launch {
                        transitionProgress.snapTo(0f)
                        pageOffset.snapTo(target.ordinal.toFloat())
                        transitionProgress.animateTo(1f, animationSpec = TAB_SETTLE_SPRING)
                        if (navAnimationJob === job) {
                            transitionFromTab = null
                        }
                    }
                    navAnimationJob = job
                } else {
                    transitionFromTab = null
                    navAnimationJob = coroutineScope.launch {
                        transitionProgress.snapTo(1f)
                        pageOffset.animateTo(target.ordinal.toFloat(), animationSpec = TAB_SETTLE_SPRING)
                    }
                }
            }
        }
    }

    val dragState = rememberDraggableState { delta ->
        val width = containerWidthPx.value
        if (width <= 1f) return@rememberDraggableState
        val raw = pageOffset.value
        val resistance = if ((raw <= 0f && delta > 0f) || (raw >= MAX_TAB_PAGE && delta < 0f)) 0.22f else 1f
        val next = (raw - (delta / width) * resistance).coerceIn(-0.18f, MAX_TAB_PAGE + 0.18f)
        coroutineScope.launch {
            pageOffset.snapTo(next)
        }
    }

    val flingThresholdPx = remember(density) { with(density) { 550.dp.toPx() } }

    var overlayOk by remember { mutableStateOf(PermissionUtils.hasOverlay(context)) }
    var a11yOk by remember { mutableStateOf(PermissionUtils.hasAccessibility(context)) }
    var micOk by remember { mutableStateOf(PermissionUtils.hasMicrophone(context)) }
    var notifOk by remember { mutableStateOf(PermissionUtils.hasNotifications(context)) }
    var batteryOk by remember { mutableStateOf(PermissionUtils.isIgnoringBatteryOptimizations(context)) }
    var startAfterMicGrant by remember { mutableStateOf(false) }

    val refreshPermissions = remember(context) {
        {
            val nextOverlay = PermissionUtils.hasOverlay(context)
            val nextA11y = PermissionUtils.hasAccessibility(context)
            val nextMic = PermissionUtils.hasMicrophone(context)
            val nextNotif = PermissionUtils.hasNotifications(context)
            val nextBattery = PermissionUtils.isIgnoringBatteryOptimizations(context)
            if (overlayOk != nextOverlay) overlayOk = nextOverlay
            if (a11yOk != nextA11y) a11yOk = nextA11y
            if (micOk != nextMic) micOk = nextMic
            if (notifOk != nextNotif) notifOk = nextNotif
            if (batteryOk != nextBattery) batteryOk = nextBattery
        }
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val shouldAutoStart = startAfterMicGrant
        startAfterMicGrant = false
        refreshPermissions()
        if (granted && shouldAutoStart) {
            val hasOverlayNow = PermissionUtils.hasOverlay(context)
            val hasA11yNow = PermissionUtils.hasAccessibility(context)
            val isProviderConfigured = settings.hasKeyOrLocalConfiguredFast(activeProviderId)
            if (hasOverlayNow && hasA11yNow && isProviderConfigured) {
                showProviderWarning = false
                SlideXForegroundService.start(context)
            }
        } else if (!granted) {
            val activity = context as? ComponentActivity
            val canAskAgain = activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ?: false
            if (!canAskAgain) {
                PermissionUtils.openAppDetailsSettings(context)
            }
        }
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

    val activeSpec = remember(activeProviderId) { ProviderRegistry.get(activeProviderId) }
    val activeModel = remember(activeProviderId, providerVersion) { settings.getModelFast(activeProviderId) }
    val providerReady = remember(activeProviderId, providerVersion) { settings.hasKeyOrLocalConfiguredFast(activeProviderId) }

    LaunchedEffect(providerReady, serviceRunning) {
        if (providerReady || serviceRunning) {
            showProviderWarning = false
        }
        if (providerReady) {
            SlideXForegroundService.clearStaleConfigError()
        }
    }

    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val inputBoundsRegistry = remember { TextInputBoundsRegistry() }
    val rootLayoutCoords = remember { mutableStateOf<LayoutCoordinates?>(null) }

    val dismissIme = remember(focusManager, keyboardController, view, inputBoundsRegistry) {
        {
            if (inputBoundsRegistry.hasAnyFocus()) {
                focusManager.clearFocus(force = true)
            }
            keyboardController?.hide()
            val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
        }
    }

    LaunchedEffect(currentTab, serviceRunning) {
        if (currentTab != AppTab.PROVIDERS || serviceRunning) {
            dismissIme()
        }
    }

    LaunchedEffect(showSplash, useDark) {
        val window = (view.context as? ComponentActivity)?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        // Always light status icons during pure-black splash screen; adapt cleanly afterwards
        controller.isAppearanceLightStatusBars = !showSplash && !useDark
        controller.isAppearanceLightNavigationBars = !showSplash && !useDark
    }

    CompositionLocalProvider(LocalTextInputBoundsRegistry provides inputBoundsRegistry) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords -> rootLayoutCoords.value = coords }
                .pointerInput(inputBoundsRegistry, dismissIme) {
                    forEachGesture {
                        awaitPointerEventScope {
                            val firstEvent = awaitPointerEvent(PointerEventPass.Initial)
                            val first = firstEvent.changes.firstOrNull() ?: return@awaitPointerEventScope
                            if (firstEvent.changes.size != 1 || !first.pressed || first.previousPressed) {
                                return@awaitPointerEventScope
                            }
                            val startPos = first.position
                            val touchSlop = viewConfiguration.touchSlop
                            var movedBeyondSlop = false
                            var multiTouch = false

                            while (true) {
                                val nextEvent = awaitPointerEvent(PointerEventPass.Initial)
                                if (nextEvent.changes.size > 1) {
                                    multiTouch = true
                                }
                                val tracked = nextEvent.changes.firstOrNull { it.id == first.id }
                                if (tracked != null && (tracked.position - startPos).getDistance() > touchSlop) {
                                    movedBeyondSlop = true
                                }
                                if (nextEvent.changes.all { !it.pressed }) {
                                    if (!movedBeyondSlop && !multiTouch && tracked != null) {
                                        val coords = rootLayoutCoords.value
                                        val winPos = if (coords != null && coords.isAttached) {
                                            coords.localToWindow(tracked.position)
                                        } else {
                                            tracked.position
                                        }
                                        if (!inputBoundsRegistry.containsWindowPoint(winPos)) {
                                            dismissIme()
                                        }
                                    }
                                    break
                                }
                            }
                        }
                    }
                }
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
                    .onSizeChanged { size ->
                        if (size.width > 0) containerWidthPx.value = size.width.toFloat()
                    }
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = dragState,
                        enabled = !showSplash,
                        onDragStarted = {
                            navAnimationJob?.cancel()
                            transitionFromTab = null
                            isDragging = true
                            val idx = currentTab.ordinal
                            val neighbors = buildSet {
                                if (idx > 0) add(APP_TABS[idx - 1])
                                if (idx < APP_TABS.lastIndex) add(APP_TABS[idx + 1])
                            }
                            if (!visitedTabs.containsAll(neighbors)) {
                                visitedTabs = visitedTabs + neighbors
                            }
                            coroutineScope.launch {
                                transitionProgress.snapTo(1f)
                            }
                        },
                        onDragStopped = { velocityPxPerSec ->
                            isDragging = false
                            val raw = pageOffset.value
                            val targetIndex = when {
                                raw < 0f -> 0
                                raw > MAX_TAB_PAGE -> APP_TABS.lastIndex
                                velocityPxPerSec < -flingThresholdPx -> (floor(raw) + 1f).toInt()
                                velocityPxPerSec > flingThresholdPx -> (ceil(raw) - 1f).toInt()
                                else -> raw.roundToInt()
                            }.coerceIn(0, APP_TABS.lastIndex)

                            currentTab = APP_TABS[targetIndex]
                            navAnimationJob?.cancel()
                            navAnimationJob = coroutineScope.launch {
                                pageOffset.animateTo(targetIndex.toFloat(), animationSpec = TAB_SETTLE_SPRING)
                            }
                        }
                    )
            ) {
                APP_TABS.forEach { tab ->
                    if (tab in visitedTabs) {
                        key(tab) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val w = containerWidthPx.value.coerceAtLeast(1f)
                                        val activeJumpFrom = transitionFromTab
                                        val isVisible: Boolean
                                        val tx: Float
                                        if (activeJumpFrom != null && activeJumpFrom != currentTab) {
                                            val progress = transitionProgress.value
                                            val forward = currentTab.ordinal > activeJumpFrom.ordinal
                                            when (tab) {
                                                activeJumpFrom -> {
                                                    isVisible = true
                                                    tx = (if (forward) -progress else progress) * w
                                                }
                                                currentTab -> {
                                                    isVisible = true
                                                    tx = (if (forward) 1f - progress else -(1f - progress)) * w
                                                }
                                                else -> {
                                                    isVisible = false
                                                    tx = w * 2f
                                                }
                                            }
                                        } else {
                                            val offset = pageOffset.value
                                            val delta = tab.ordinal - offset
                                            isVisible = abs(delta) < 1f || tab == currentTab
                                            tx = if (isVisible) delta * w else w * 2f
                                        }
                                        translationX = tx
                                        alpha = if (isVisible) 1f else 0f
                                    }
                            ) {
                                when (tab) {
                                    AppTab.HOME -> DashboardScreen(
                                        serviceRunning = serviceRunning,
                                        overlayGranted = overlayOk,
                                        accessibilityGranted = a11yOk,
                                        micGranted = micOk,
                                        providerReady = providerReady,
                                        showProviderWarning = showProviderWarning,
                                        activeProvider = activeSpec,
                                        activeModel = activeModel,
                                        agentEvent = alertEvent,
                                        onToggleService = {
                                            if (serviceRunning) {
                                                showProviderWarning = false
                                                SlideXForegroundService.stop(context)
                                            } else {
                                                refreshPermissions()
                                                val hasOverlayNow = PermissionUtils.hasOverlay(context)
                                                val hasA11yNow = PermissionUtils.hasAccessibility(context)
                                                val hasMicNow = PermissionUtils.hasMicrophone(context)
                                                val isProviderConfigured = settings.hasKeyOrLocalConfiguredFast(activeProviderId)
                                                when {
                                                    !hasOverlayNow || !hasA11yNow -> navigateToTab(AppTab.SETTINGS)
                                                    !isProviderConfigured -> showProviderWarning = true
                                                    !hasMicNow -> {
                                                        startAfterMicGrant = true
                                                        micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                    }
                                                    else -> {
                                                        showProviderWarning = false
                                                        SlideXForegroundService.start(context)
                                                    }
                                                }
                                            }
                                        },
                                        onOpenPermissions = { navigateToTab(AppTab.SETTINGS) },
                                        onOpenProviders = { navigateToTab(AppTab.PROVIDERS) }
                                    )

                                    AppTab.PROVIDERS -> ProvidersScreen(
                                        settings = settings,
                                        llmClient = container.llmClient,
                                        activeProviderId = activeProviderId,
                                        providerVersion = providerVersion,
                                        isActiveTab = currentTab == AppTab.PROVIDERS && !isDragging,
                                        serviceRunning = serviceRunning,
                                        onBack = { navigateToTab(AppTab.HOME) }
                                    )

                                    AppTab.SAFETY -> SafetyScreen(
                                        safety = safety,
                                        serviceRunning = serviceRunning,
                                        onUpdate = { transform -> settings.updateSafetySettings(transform) }
                                    )

                                    AppTab.SETTINGS -> PermissionsSettingsScreen(
                                        overlayGranted = overlayOk,
                                        accessibilityGranted = a11yOk,
                                        micGranted = micOk,
                                        notifGranted = notifOk,
                                        batteryIgnored = batteryOk,
                                        disclosureAccepted = disclosureAccepted,
                                        safety = safety,
                                        themeMode = themeMode,
                                        serviceRunning = serviceRunning,
                                        onThemeModeChange = { mode -> settings.setThemeMode(mode) },
                                        onRequestOverlay = { PermissionUtils.openOverlaySettings(context) },
                                        onAcceptDisclosureAndOpenA11y = {
                                            settings.setDisclosureAccepted(true)
                                            PermissionUtils.openAccessibilitySettings(context)
                                        },
                                        onRequestMic = {
                                            startAfterMicGrant = false
                                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        },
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
                    }
                }
            }

            BottomNavBar(
                currentTab = currentTab,
                onSelectTab = navigateToTab
            )
        }

            if (showSplash) {
                LaunchSplashOverlay(
                    anchorUptimeMs = splashAnchorUptimeMs,
                    onFinished = { showSplash = false }
                )
            }
        }
    }
}

@Composable
private fun BottomNavBar(
    currentTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            APP_TABS.forEach { tab ->
                BottomNavItem(
                    tab = tab,
                    selected = tab == currentTab,
                    onClick = { onSelectTab(tab) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    tab: AppTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val tintColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    val pillAlpha = remember { Animatable(if (selected) 1f else 0f) }
    LaunchedEffect(selected) {
        pillAlpha.animateTo(
            targetValue = if (selected) 1f else 0f,
            animationSpec = tween(durationMillis = 110)
        )
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .drawBehind {
                val a = pillAlpha.value
                if (a > 0.01f) {
                    drawRect(color = primaryColor, alpha = a)
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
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
            maxLines = 1,
            softWrap = false,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = tintColor
        )
    }
}

@Composable
private fun LaunchSplashOverlay(
    anchorUptimeMs: Long,
    onFinished: () -> Unit
) {
    val overlayAlpha = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        val fadeMs = 240L
        val elapsedMs = (SystemClock.uptimeMillis() - anchorUptimeMs).coerceAtLeast(0L)
        val holdRemainingMs = (1_500L - fadeMs - elapsedMs).coerceIn(80L, 1_500L - fadeMs)
        delay(holdRemainingMs)
        overlayAlpha.animateTo(0f, animationSpec = tween(durationMillis = fadeMs.toInt()))
        onFinished()
    }

    // Pure black background with static original curvy logo (no zoom animation), fading smoothly into the app
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha.value }
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(R.drawable.ic_logo_squircle),
            contentDescription = "Slide-X",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(156.dp)
                .clip(RoundedCornerShape(34.dp))
        )
    }
}
