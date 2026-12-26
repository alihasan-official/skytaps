package io.github.himanshujain112.skytaps.ime

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Thread-safe holder for the current [InputConnection] with generation tokens and stale detection.
 *
 * An [InputConnection] is only valid between the [onStartInput] / onFinishInput cycle of the
 * IME. If the target app (or the IME itself) is destroyed while a request is in flight, the
 * connection becomes stale and must not be used again. Every operation checks the generation
 * token before touching the connection.
 *
 * The holder is the single place that knows about the current editor and connection. It
 * exposes [withConnection] which runs a block under a [Mutex] so concurrent text operations
 * never interleave on the same connection.
 */
class InputConnectionHolder(
    private val tracker: IMEStateTracker,
    private val ioMutex: Mutex = Mutex(),
) {
    private class Active(val connection: InputConnection, val editor: EditorInfo, val generation: Long) {
        val isStale = java.util.concurrent.atomic.AtomicBoolean(false)
    }

    private val lock = java.util.concurrent.locks.ReentrantLock()
    private var active: Active? = null
    private var generation = 0L

    /** Runs [block] while holding the lock; holders are shared with the IME main thread. */
    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    /** The current generation token, used by callers to invalidate stale operations. */
    fun currentGeneration(): Long = locked { generation }

    /** The current editor info, or null when no input session is active. */
    fun currentEditor(): EditorInfo? = locked { active?.editor }

    /** Whether the holder currently owns a live connection. */
    fun hasLiveConnection(): Boolean = locked { active != null && !active!!.isStale.get() }

    /** Creates a new session, replacing any previous one. The old connection is marked stale. */
    fun beginSession(connection: InputConnection, editor: EditorInfo, hint: String? = null): Long {
        locked {
            active?.isStale?.set(true)
            generation += 1
            active = Active(connection, editor, generation)
            tracker.onInputStarted(editor.editorId, generation, hint)
        }
        return generation
    }

    /** Ends the current session and marks its connection stale. */
    fun endSession(generationToEnd: Long? = null) {
        locked {
            val current = active
            if (current != null && (generationToEnd == null || current.generation == generationToEnd)) {
                current.isStale.set(true)
                active = null
                tracker.onInputFinished(generationToEnd ?: current.generation)
            }
        }
    }

    /**
     * Marks the active connection stale (e.g. the target app changed or the IME was recreated).
     * The holder still reports [hasLiveConnection] false but keeps the last editor for diagnostics.
     */
    fun invalidate(reason: String) {
        locked {
            active?.isStale?.set(true)
            active = null
        }
        tracker.onConnectionStale(generation, reason)
    }

    /**
     * Runs [block] on a fresh, non-stale connection. Returns null when there is no live
     * connection or the block invalidated it. Never throws for stale inputs; callers should
     * inspect the nullable result and re-request a connection if appropriate.
     */
    suspend fun <T> withConnection(block: suspend (Active) -> T): T? = ioMutex.withLock {
        val current = locked {
            active?.takeIf { !it.isStale.get() }
        }
        if (current == null) return@withLock null
        block(current)
    }

    /** Executes an [InputConnection] operation with stale guard and timeout. */
    suspend fun withConnectionOperation(
        timeoutMs: Long = 2_000L,
        block: suspend (InputConnection) -> Boolean,
    ): Boolean {
        val current = locked { active?.takeIf { !it.isStale.get() } }
            ?: return false
        val connection = current.connection
        return try {
            kotlinx.coroutines.withTimeout(timeoutMs) { block(connection) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            invalidate("Timed out after $timeoutMs ms")
            false
        } catch (e: Exception) {
            invalidate("Input operation failed: ${e.message ?: e.javaClass.simpleName}")
            false
        }
    }

    /** The most recent editor info (may be stale) for diagnostics/UI. */
    fun lastEditor(): EditorInfo? = locked { active?.editor }

    /** Whether the current editor is password-like. */
    fun isSensitive(): Boolean {
        val editor = locked { active?.editor } ?: return false
        return inputTypeSensitive(editor.inputType)
    }

    companion object {
        /** Sensitive input variations that must never be read by the AI/control layer. */
        fun inputTypeSensitive(inputType: Int): Boolean {
            val variation = inputType and android.text.InputType.TYPE_MASK_VARIATION
            return when (inputType and android.text.InputType.TYPE_MASK_CLASS) {
                android.text.InputType.TYPE_CLASS_TEXT -> variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                android.text.InputType.TYPE_CLASS_NUMBER -> variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else -> false
            }
        }
    }
}