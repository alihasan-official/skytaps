package io.github.himanshujain112.skytaps.control

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Reads and writes the system clipboard with debounced change observation and feedback-loop
 * prevention.
 *
 * Android 10+ (API 29) restricts clipboard reads to the app that currently has input focus
 * (with a few system exceptions). This manager never claims that privileged access is
 * automatic: when the OS blocks a read it returns null and records the reason in [lastError],
 * and the diagnostics screen reports that honestly.
 *
 * Design:
 * - Writes always attempt to set the primary clip (normally permitted for the app itself).
 * - Reads are attempted only when [AccessPolicy] allows them; the OS remains the final arbiter.
 * - [PrimaryClipChangedListener] events are debounced by [debounceMs] so bursts of changes
 *   produce a single observation instead of a feedback loop.
 * - Our own writes set [ignoreNextChange] and are dropped, so a write cannot re-trigger a
 *   read that would write again.
 * - Multiline and Unicode payloads are preserved verbatim.
 */
class ResilientClipboardManager(
    private val context: Context,
    private val debounceMs: Long = 150L,
) {
    /** Explicit read policy. The OS still enforces Android 10+ focus restrictions. */
    enum class AccessPolicy {
        /** Attempt reads; the OS may reject them when the app lacks focus (default). */
        FOCUSED_ONLY,
        /** Attempt reads whenever the OS permits them. */
        ALLOWED_WHEN_OS_ALLOWS,
        /** Never read; writes only. */
        READ_ONLY_WRITE,
    }

    private val clipboard: ClipboardManager? =
        context.getSystemService(ClipboardManager::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Latest successfully observed clipboard text (null when empty/unavailable). */
    private val _lastRead = MutableStateFlow<String?>(null)
    val lastRead: StateFlow<String?> = _lastRead.asStateFlow()

    /** Last failure reason for reads/writes, or null when the last operation succeeded. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var policy: AccessPolicy = AccessPolicy.FOCUSED_ONLY

    /** Coalesces rapid clip-change events into a single re-read. */
    private var debounceJob: Job? = null

    /** Set after our own write so the resulting system event is ignored. */
    private var ignoreNextChange = false

    fun setPolicy(newPolicy: AccessPolicy) {
        policy = newPolicy
    }

    private val listener = object : ClipboardManager.OnPrimaryClipChangedListener {
        override fun onPrimaryClipChanged() {
            if (ignoreNextChange) {
                // This is our own write; drop it instead of re-reading and looping.
                ignoreNextChange = false
                return
            }
            debounceJob?.cancel()
            debounceJob = scope.launch {
                delay(debounceMs)
                _lastRead.value = read()
            }
        }
    }

    /**
     * Writes [text] to the primary clipboard. Returns true on success.
     *
     * @param label optional human-readable label shown in the clipboard preview
     */
    fun write(text: String, label: String? = null): Boolean {
        val cm = clipboard ?: return failWrite("ClipboardManager unavailable.")
        return try {
            cm.setPrimaryClip(ClipData.newPlainText(label ?: "SkyTaps", text))
            // The OS posts a change event for our own write; swallow exactly one.
            ignoreNextChange = true
            _lastError.value = null
            _lastRead.value = null
            true
        } catch (e: Exception) {
            failWrite(e.message ?: "Clipboard write failed.")
            false
        }
    }

    /**
     * Reads the primary clipboard text when permitted by [policy] and the OS.
     *
     * @return the clipboard text, or null when empty or not permitted (with [lastError] set)
     */
    fun read(): String? {
        val cm = clipboard ?: return fail("ClipboardManager unavailable.")
        if (policy == AccessPolicy.READ_ONLY_WRITE) return fail("Read is disabled by policy.")
        return try {
            val text = cm.primaryClip?.getItemAt(0)?.text?.toString()
            if (text == null) {
                _lastError.value = "Clipboard is empty."
                null
            } else {
                _lastError.value = null
                _lastRead.value = text
                text
            }
        } catch (e: Exception) {
            // Android 10+ returns null or throws when the app lacks focus and the clip was
            // set by another app. Report this instead of guessing or retrying blindly.
            fail("Clipboard read blocked by the OS (likely no focus): ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Reads the clipboard and returns a typed outcome for UI/self-test reporting. */
    fun readWithReason(): ClipboardRead {
        val text = read()
        return if (text != null) ClipboardRead.Success(text)
        else ClipboardRead.Failure(_lastError.value ?: "Clipboard unavailable.")
    }

    /** Registers the primary-clip listener. Call from a lifecycle owner that outlives use. */
    fun registerListener() {
        clipboard?.addPrimaryClipChangedListener(listener)
    }

    /** Removes the listener and cancels any pending debounced read. */
    fun unregisterListener() {
        debounceJob?.cancel()
        debounceJob = null
        clipboard?.removePrimaryClipChangedListener(listener)
    }

    /** Clears the clipboard by writing an empty string. */
    fun clear(): Boolean = write("")

    /** Releases the listener and the observation scope. Call from onCleared/onDestroy. */
    fun dispose() {
        unregisterListener()
        scope.cancel()
    }

    /** Clears the last clipboard error (used by the diagnostics UI). */
    fun clearError() {
        _lastError.value = null
    }

    private fun fail(message: String): String? {
        _lastError.value = message
        return null
    }

    private fun failWrite(message: String): Boolean {
        _lastError.value = message
        return false
    }
}

/** Outcome of a clipboard read attempt. */
sealed interface ClipboardRead {
    data class Success(val text: String) : ClipboardRead
    data class Failure(val reason: String) : ClipboardRead
}