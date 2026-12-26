package io.github.himanshujain112.skytaps.ime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Observable lifecycle of the SkyTaps [SkyTapsIME] service.
 *
 * Every state transition is emitted through a [StateFlow] so the diagnostics UI and
 * PhoneService can react without polling. The service is the single source of truth;
 * callers should read [IMEState] rather than re-check the system.
 */
sealed class IMEState {
    /** No IME service instance is alive. */
    data object Unavailable : IMEState() {
        override fun toString(): String = "Unavailable"
    }

    /** The service is alive but the user has not started an input connection (not selected or not focused). */
    data object Idle : IMEState() {
        override fun toString(): String = "Idle"
    }

    /** A connection to the focused field exists and can accept edits. */
    data object Ready : IMEState() {
        override fun toString(): String = "Ready"
    }

    /** The service is alive but the current connection is stale (generator token mismatch). */
    data object Stale : IMEState() {
        override fun toString(): String = "Stale"
    }

    /** The service is being torn down. */
    data object Destroyed : IMEState() {
        override fun toString(): String = "Destroyed"
    }

    /** Failure details for a failed transition, with an optional recovery hint. */
    data class Failed(val message: String, val hint: String? = null) : IMEState()
}

/**
 * Immutable snapshot of the current input capability, emitted by [IMEStateTracker].
 *
 * @param state lifecycle state
 * @param hasConnection whether a non-stale [InputConnectionHolder] exists
 * @param editorId the current EditorInfo connection id (0 when none)
 * @param lastGeneration the most recent connection generation token
 * @param lastError the last failure message, if any
 */
data class IMESnapshot(
    val state: IMEState,
    val hasConnection: Boolean,
    val editorId: Int,
    val lastGeneration: Long,
    val lastError: String? = null,
)

/**
 * Tracks the lifecycle of the [SkyTapsIME] service and the current input connection.
 *
 * Lives in the main thread (called from IME callbacks). All mutations are guarded by a
 * [java.util.concurrent.locks.ReentrantLock] because [SkyTapsIME] may be paused/resumed
 * from different threads.
 */
class IMEStateTracker {
    private val lock = java.util.concurrent.locks.ReentrantLock()

    /** Runs [block] while holding the lock; the tracker is touched from several threads. */
    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private val _snapshot = MutableStateFlow(
        IMESnapshot(
            state = IMEState.Unavailable,
            hasConnection = false,
            editorId = 0,
            lastGeneration = 0L,
        )
    )
    val snapshot: StateFlow<IMESnapshot> = _snapshot.asStateFlow()

    /** Called from [SkyTapsIME.onCreate] / onServiceConnected-equivalent. */
    fun onServiceCreated() {
        locked {
            val current = _snapshot.value
            if (current.state is IMEState.Unavailable || current.state is IMEState.Destroyed) {
                _snapshot.value = current.copy(state = IMEState.Idle)
            }
        }
    }

    /** Called when the input editor starts on this connection. */
    fun onInputStarted(editorId: Int, generation: Long, hint: String? = null) {
        locked {
            _snapshot.value = _snapshot.value.copy(
                state = IMEState.Ready,
                hasConnection = true,
                editorId = editorId,
                lastGeneration = generation,
                lastError = hint,
            )
        }
    }

    /** Called when the input editor finishes or the connection goes stale. */
    fun onInputFinished(generation: Long) {
        locked {
            val current = _snapshot.value
            if (current.lastGeneration == generation && current.state == IMEState.Ready) {
                _snapshot.value = current.copy(state = IMEState.Idle, hasConnection = false)
            }
        }
    }

    /** Called when a connection is invalidated (e.g. the target app changed or the service was restarted). */
    fun onConnectionStale(generation: Long, reason: String) {
        locked {
            val current = _snapshot.value
            if (current.lastGeneration == generation) {
                _snapshot.value = current.copy(state = IMEState.Stale, hasConnection = false, lastError = reason)
            }
        }
    }

    /** Called from [SkyTapsIME.onDestroy]. */
    fun onServiceDestroyed(reason: String? = null) {
        locked {
            _snapshot.value = IMESnapshot(
                state = IMEState.Destroyed,
                hasConnection = false,
                editorId = 0,
                lastGeneration = 0L,
                lastError = reason,
            )
        }
    }

    fun markError(message: String, hint: String? = null) {
        locked {
            val current = _snapshot.value
            if (current.state !is IMEState.Destroyed) {
                _snapshot.value = current.copy(lastError = message, state = IMEState.Failed(message, hint))
            }
        }
    }
}