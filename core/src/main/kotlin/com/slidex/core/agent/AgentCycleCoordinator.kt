package com.slidex.core.agent

import com.slidex.core.model.AgentCycleState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deterministic, single-owner command cycle state machine:
 *   IDLE -> LISTENING -> PROCESSING -> EXECUTING -> COOLDOWN -> LISTENING (or IDLE)
 *
 * Guarantees:
 * - Only ONE command executes at any instant (Mutex + cancelAndJoin of any superseded job).
 * - Duplicate/echo transcripts within [duplicateWindowMs] are silently dropped.
 * - Rapid back-to-back barge-in within [minInterruptGuardMs] cannot thrash-cancel active work.
 * - Every command is bounded by [commandTimeoutMs] so no hung provider/overlay stalls the cycle.
 * - Monotonic generation IDs make stale callbacks/finally blocks completely harmless.
 */
class AgentCycleCoordinator(
    private val scope: CoroutineScope,
    private val duplicateWindowMs: Long = 1_200L,
    private val minInterruptGuardMs: Long = 350L,
    private val cooldownMs: Long = 500L,
    private val cancelJoinTimeoutMs: Long = 1_200L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onCancelActive: () -> Unit = {},
    private val onEnterCooldown: (gen: Long) -> Unit = {},
    private val onResumeListening: (gen: Long) -> Unit = {},
    private val onTimeout: (gen: Long) -> Unit = {},
    private val onFailure: (gen: Long, error: Throwable) -> Unit = { _, _ -> }
) {
    enum class SubmitDecision {
        ACCEPTED,
        IGNORED_EMPTY,
        IGNORED_DUPLICATE,
        IGNORED_BUSY_TOO_SOON
    }

    private val lock = Any()
    private val executionMutex = Mutex()

    private val _state = MutableStateFlow(AgentCycleState.IDLE)
    val state: StateFlow<AgentCycleState> = _state.asStateFlow()

    private var generation: Long = 0L
    private var timeoutPausedCount: Int = 0
    private var activeJob: Job? = null
    private var cooldownJob: Job? = null
    private var activeCommandStartedAtMs: Long = 0L
    private var lastTranscriptNorm: String = ""
    private var lastTranscriptAtMs: Long = 0L

    fun submitCommand(
        rawCommand: String,
        commandTimeoutMs: Long = 45_000L,
        allowReplace: Boolean = true,
        isAudioSubmission: Boolean = false,
        block: suspend (gen: Long) -> Unit
    ): SubmitDecision {
        val norm = normalize(rawCommand)
        if (!isAudioSubmission && norm.isEmpty()) return SubmitDecision.IGNORED_EMPTY

        val now = clockMs()
        val oldJob: Job?
        val myGen: Long
        val cancelOld: Boolean
        val launched: Job

        synchronized(lock) {
            if (!isAudioSubmission && isDuplicateLocked(norm, now)) {
                return SubmitDecision.IGNORED_DUPLICATE
            }
            val running = activeJob?.isActive == true
            if (running) {
                if (!allowReplace) return SubmitDecision.IGNORED_BUSY_TOO_SOON
                val elapsed = now - activeCommandStartedAtMs
                if (elapsed in 0L until minInterruptGuardMs) {
                    return SubmitDecision.IGNORED_BUSY_TOO_SOON
                }
            }
            oldJob = activeJob
            cancelOld = running
            myGen = ++generation
            timeoutPausedCount = 0
            cooldownJob?.cancel()
            cooldownJob = null
            if (!isAudioSubmission) {
                lastTranscriptNorm = norm
                lastTranscriptAtMs = now
            }
            activeCommandStartedAtMs = now
            _state.value = AgentCycleState.PROCESSING
            launched = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    if (oldJob != null) {
                        withTimeoutOrNull(cancelJoinTimeoutMs) {
                            oldJob.cancelAndJoin()
                        }
                    }
                    if (!isCurrent(myGen)) return@launch

                    executionMutex.withLock {
                        if (!isCurrent(myGen)) return@withLock
                        val outcome = runWithPauseableTimeout(myGen, commandTimeoutMs) {
                            block(myGen)
                        }
                        when {
                            outcome.timedOut -> if (isCurrent(myGen)) onTimeout(myGen)
                            outcome.cancel != null -> throw outcome.cancel
                            outcome.failure != null -> if (isCurrent(myGen)) onFailure(myGen, outcome.failure)
                        }
                    }
                } finally {
                    val shouldCooldown = synchronized(lock) {
                        if (generation == myGen) {
                            activeJob = null
                            true
                        } else {
                            false
                        }
                    }
                    if (shouldCooldown) {
                        scheduleCooldown(myGen, resumeListening = true)
                    }
                }
            }
            activeJob = launched
        }

        if (cancelOld) {
            try {
                onCancelActive()
            } catch (_: Exception) {
            }
        }
        launched.start()
        return SubmitDecision.ACCEPTED
    }

    /** Returns true if [rawTranscript] matches the most recently accepted transcript inside [duplicateWindowMs]. */
    fun checkAndRecordTranscript(rawTranscript: String): Boolean {
        val norm = normalize(rawTranscript)
        if (norm.isEmpty()) return false
        val now = clockMs()
        synchronized(lock) {
            if (isDuplicateLocked(norm, now)) return false
            lastTranscriptNorm = norm
            lastTranscriptAtMs = now
            return true
        }
    }

    fun markExecuting(gen: Long) {
        synchronized(lock) {
            if (generation == gen) {
                _state.value = AgentCycleState.EXECUTING
            }
        }
    }

    fun markListening() {
        synchronized(lock) {
            if (activeJob?.isActive == true) return
            cooldownJob?.cancel()
            cooldownJob = null
            _state.value = AgentCycleState.LISTENING
        }
    }

    fun cancelCurrentAndCooldown(resumeListening: Boolean = true): Job? {
        val myGen: Long
        val oldJob: Job?
        synchronized(lock) {
            myGen = ++generation
            timeoutPausedCount = 0
            oldJob = activeJob
            activeJob = null
            cooldownJob?.cancel()
            cooldownJob = null
            _state.value = if (resumeListening) AgentCycleState.COOLDOWN else AgentCycleState.IDLE
        }
        try {
            onCancelActive()
        } catch (_: Exception) {
        }
        oldJob?.cancel()
        return if (resumeListening) {
            scheduleCooldown(myGen, resumeListening = true)
        } else {
            null
        }
    }

    fun stopAll() {
        val oldJob: Job?
        synchronized(lock) {
            generation++
            timeoutPausedCount = 0
            oldJob = activeJob
            activeJob = null
            cooldownJob?.cancel()
            cooldownJob = null
            _state.value = AgentCycleState.IDLE
        }
        try {
            onCancelActive()
        } catch (_: Exception) {
        }
        oldJob?.cancel()
    }

    fun currentGeneration(): Long = synchronized(lock) { generation }

    /** Suspends the active command's watchdog countdown while waiting for user input (e.g. Allow/Deny popup). */
    suspend fun <T> withTimeoutPaused(gen: Long, block: suspend () -> T): T {
        val pausedHere = synchronized(lock) {
            if (generation == gen) {
                timeoutPausedCount++
                true
            } else {
                false
            }
        }
        return try {
            block()
        } finally {
            if (pausedHere) {
                synchronized(lock) {
                    if (generation == gen && timeoutPausedCount > 0) {
                        timeoutPausedCount--
                    }
                }
            }
        }
    }

    private data class CommandRunOutcome(
        val timedOut: Boolean = false,
        val failure: Exception? = null,
        val cancel: CancellationException? = null
    )

    private suspend fun runWithPauseableTimeout(
        gen: Long,
        commandTimeoutMs: Long,
        block: suspend () -> Unit
    ): CommandRunOutcome = coroutineScope {
        var remainingMs = commandTimeoutMs.coerceIn(100L, 120_000L)
        val timedOut = AtomicBoolean(false)
        var failure: Exception? = null
        var cancel: CancellationException? = null
        val workJob = launch {
            try {
                block()
            } catch (e: CancellationException) {
                if (!timedOut.get()) {
                    cancel = e
                }
                throw e
            } catch (e: Exception) {
                failure = e
            }
        }
        val timerJob = launch {
            var lastTickNanos = System.nanoTime()
            while (workJob.isActive && remainingMs > 0L) {
                delay(25L)
                val nowNanos = System.nanoTime()
                val paused = synchronized(lock) { generation == gen && timeoutPausedCount > 0 }
                if (!paused) {
                    val elapsedMs = ((nowNanos - lastTickNanos) / 1_000_000L).coerceAtLeast(0L)
                    remainingMs -= elapsedMs
                }
                lastTickNanos = nowNanos
            }
            if (workJob.isActive) {
                timedOut.set(true)
                workJob.cancel()
            }
        }
        try {
            workJob.join()
        } finally {
            timerJob.cancel()
        }
        CommandRunOutcome(
            timedOut = timedOut.get(),
            failure = failure,
            cancel = cancel
        )
    }

    fun isCurrent(gen: Long): Boolean = synchronized(lock) { generation == gen }

    fun isBusy(): Boolean = synchronized(lock) { activeJob?.isActive == true }

    private fun scheduleCooldown(gen: Long, resumeListening: Boolean): Job {
        val job = scope.launch {
            if (!isCurrent(gen)) return@launch
            synchronized(lock) {
                if (generation == gen) {
                    _state.value = AgentCycleState.COOLDOWN
                }
            }
            onEnterCooldown(gen)
            if (cooldownMs > 0L) {
                delay(cooldownMs)
            }
            if (!isCurrent(gen)) return@launch
            synchronized(lock) {
                if (generation != gen) return@launch
                cooldownJob = null
                _state.value = if (resumeListening) AgentCycleState.LISTENING else AgentCycleState.IDLE
            }
            if (resumeListening) {
                onResumeListening(gen)
            }
        }
        synchronized(lock) {
            if (generation == gen) {
                cooldownJob = job
            } else {
                job.cancel()
            }
        }
        return job
    }

    private fun isDuplicateLocked(norm: String, now: Long): Boolean {
        if (lastTranscriptNorm.isEmpty()) return false
        val elapsed = now - lastTranscriptAtMs
        return norm == lastTranscriptNorm && elapsed in 0L until duplicateWindowMs
    }

    private fun normalize(raw: String): String =
        raw.trim().lowercase().replace(Regex("\\s+"), " ")
}
