package com.slidex.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.slidex.android.MainActivity
import com.slidex.android.R
import com.slidex.android.SlideXApp
import com.slidex.android.engine.AndroidActionExecutor
import com.slidex.android.overlay.FloatingOverlayController
import com.slidex.core.agent.AgentLoopController
import com.slidex.core.agent.ScreenEnvironment
import com.slidex.core.model.AgentAction
import com.slidex.core.model.AgentEvent
import com.slidex.core.model.SafetyDecision
import com.slidex.core.model.SafetySettings
import com.slidex.core.model.ScreenSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground Service keeping the floating bubble, cursor overlay, and agent loop alive reliably.
 */
class SlideXForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null

    private lateinit var overlay: FloatingOverlayController
    private lateinit var voice: VoiceCommandController
    private lateinit var executor: AndroidActionExecutor
    private lateinit var loopController: AgentLoopController

    override fun onCreate() {
        super.onCreate()
        val app = application as SlideXApp
        val settings = app.container.settings
        val appsIndex = app.container.appsIndex

        overlay = FloatingOverlayController(
            context = this,
            onVoiceTap = { startVoiceCommand() },
            onTextSubmit = { cmd -> runCommand(cmd) },
            onStopTap = { cancelActiveCommand() }
        )

        voice = VoiceCommandController(
            context = this,
            onResult = { transcript -> runCommand(transcript) },
            onStateChange = { listening ->
                overlay.setBubbleState(listening = listening, running = activeJob?.isActive == true)
                _agentEvent.value = if (listening) AgentEvent.Listening else AgentEvent.Idle
            }
        )

        executor = AndroidActionExecutor(packageName, appsIndex, overlay)

        loopController = AgentLoopController(
            llmClient = app.container.llmClient,
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot? {
                    val a11y = SlideXAccessibilityService.instance ?: return null
                    val base = a11y.captureUiSnapshot(packageName) ?: return null
                    return if (includeScreenshot) {
                        val jpg = a11y.captureScreenshotBase64()
                        base.copy(screenshotJpegBase64 = jpg)
                    } else {
                        base
                    }
                }

                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean {
                    return executor.execute(action, settings)
                }

                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean {
                    return overlay.showConfirmOverlay(decision)
                }

                override fun emitEvent(event: AgentEvent) {
                    _agentEvent.value = event
                    when (event) {
                        is AgentEvent.Running -> overlay.setBubbleState(listening = false, running = true)
                        is AgentEvent.Blocked -> overlay.flashBlocked(event.reason)
                        is AgentEvent.Idle, is AgentEvent.Ignored, is AgentEvent.Failed -> {
                            overlay.setBubbleState(listening = false, running = false)
                        }
                        else -> Unit
                    }
                }
            }
        )

        createNotificationChannel()
        startForegroundSafely()
        overlay.attachOverlays()
        settings.setServiceRunning(true)
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                cancelActiveCommand()
                stopSelf()
            }
            ACTION_DEMO_CURSOR -> {
                val app = application as SlideXApp
                overlay.attachOverlays()
                overlay.runCursorDemo(app.container.settings.safetySettings.value.cursorSpeedMultiplier)
            }
            ACTION_RUN_TEXT -> {
                val cmd = intent.getStringExtra(EXTRA_COMMAND).orEmpty()
                if (cmd.isNotBlank()) runCommand(cmd)
            }
            else -> overlay.attachOverlays()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        cancelActiveCommand()
        voice.stop()
        overlay.detachAll()
        (application as SlideXApp).container.settings.setServiceRunning(false)
        if (instance === this) instance = null
        scope.cancel()
        super.onDestroy()
    }

    fun startVoiceCommand() {
        val app = application as SlideXApp
        val locale = app.container.settings.safetySettings.value.voiceLocale
        voice.startListening(locale)
    }

    fun runCommand(rawCommand: String) {
        cancelActiveCommand()
        val app = application as SlideXApp
        val config = app.container.settings.getActiveProviderConfig()
        val safety = app.container.settings.safetySettings.value
        val lowerCmd = rawCommand.trim().lowercase()
        val isStopCmd = lowerCmd in setOf("stop", "cancel", "halt", "abort", "never mind")
        if (isStopCmd) return
        activeJob = scope.launch {
            loopController.runCommand(rawCommand, config, safety)
            // Skydive Live continuous voice re-arm when enabled and job wasn't cancelled
            if (isActive && app.container.settings.safetySettings.value.continuousVoiceEnabled) {
                voice.startListening(app.container.settings.safetySettings.value.voiceLocale)
            }
        }
    }

    fun cancelActiveCommand() {
        activeJob?.cancel()
        activeJob = null
        voice.stop()
        overlay.dismissPendingConfirmation()
        overlay.setBubbleState(listening = false, running = false)
        _agentEvent.value = AgentEvent.Idle
    }

    private fun startForegroundSafely() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SlideXForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_logo_squircle)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Floating agent ready (English commands only, payments blocked)")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "slidex_agent_channel"
        const val NOTIFICATION_ID = 4102
        const val ACTION_START = "com.slidex.android.action.START"
        const val ACTION_STOP = "com.slidex.android.action.STOP"
        const val ACTION_DEMO_CURSOR = "com.slidex.android.action.DEMO_CURSOR"
        const val ACTION_RUN_TEXT = "com.slidex.android.action.RUN_TEXT"
        const val EXTRA_COMMAND = "extra_command"

        @Volatile
        var instance: SlideXForegroundService? = null
            private set

        private val _agentEvent = MutableStateFlow<AgentEvent>(AgentEvent.Idle)
        val agentEvent: StateFlow<AgentEvent> = _agentEvent.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, SlideXForegroundService::class.java).apply { action = ACTION_START }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SlideXForegroundService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }

        fun triggerCursorDemo(context: Context) {
            val intent = Intent(context, SlideXForegroundService::class.java).apply { action = ACTION_DEMO_CURSOR }
            context.startForegroundService(intent)
        }

        fun submitTextCommand(context: Context, command: String) {
            val intent = Intent(context, SlideXForegroundService::class.java).apply {
                action = ACTION_RUN_TEXT
                putExtra(EXTRA_COMMAND, command)
            }
            context.startForegroundService(intent)
        }
    }
}
