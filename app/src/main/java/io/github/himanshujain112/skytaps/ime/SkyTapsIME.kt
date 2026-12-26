package io.github.himanshujain112.skytaps.ime

import android.content.Intent
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodService
import android.widget.FrameLayout
import android.widget.TextView
import io.github.himanshujain112.skytaps.control.ControlAction
import io.github.himanshujain112.skytaps.control.ControlActionResult
import io.github.himanshujain112.skytaps.control.ControlFailure
import io.github.himanshujain112.skytaps.control.ControlLane
import io.github.himanshujain112.skytaps.control.FailureCode
import io.github.himanshujain112.skytaps.control.SystemControlRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * The SkyTaps InputMethodService.
 *
 * Provides a real IME that the user can select in Android settings. It tracks the current
 * [EditorInfo] and [InputConnection] via [InputConnectionHolder] and [IMEStateTracker], and
 * is registered as a lane executor for the [SystemControlRouter] so text operations issued by
 * any provider can be routed here.
 *
 * The IME is optional and never replaces the existing accessibility-based `PhoneService`
 * text entry path; it is the preferred (fastest) lane for typed input when the user has
 * selected it and it is the active input method.
 */
class SkyTapsIME : InputMethodService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The shared IME state tracker used by diagnostics and PhoneService. */
    private val tracker = IMEStateTracker()
    private val holder = InputConnectionHolder(tracker)

    private val _state = MutableStateFlow(IMEState.Unavailable)
    val state: StateFlow<IMEState> = _state.asStateFlow()

    private val _snapshot = MutableStateFlow(IMESnapshot(IMEState.Unavailable, false, 0, 0L))
    val snapshot: StateFlow<IMESnapshot> = _snapshot.asStateFlow()

    private val _lastFailure = MutableStateFlow<ControlFailure?>(null)
    val lastFailure: StateFlow<ControlFailure?> = _lastFailure.asStateFlow()

    private var currentGenerator = 0L

    override fun onCreate() {
        super.onCreate()
        tracker.onServiceCreated()
        _state.value = IMEState.Idle
        _snapshot.value = IMESnapshot(IMEState.Idle, false, 0, 0L)
        instance = this
        // Register the IME lane with the app's shared router so text operations route here.
        (applicationContext as? io.github.himanshujain112.skytaps.Skytaps)?.let { app ->
            io.github.himanshujain112.skytaps.ime.SkyTapsIME.registerLane(app.controlRouter, this)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
        // Unregister the IME lane so routing falls back to accessibility (one hop).
        (applicationContext as? io.github.himanshujain112.skytaps.Skytaps)?.let { app ->
            app.controlRouter.unregister(io.github.himanshujain112.skytaps.control.ControlLane.IME)
        }
        holder.invalidate("IME destroyed")
        tracker.onServiceDestroyed("IME service destroyed")
        _state.value = IMEState.Destroyed
        _snapshot.value = IMESnapshot(IMEState.Destroyed, false, 0, 0L)
        scope.cancel()
    }

    // ---------------------------------------------------------------- editor tracking

    override fun onStartInput(editorInfo: EditorInfo, restarting: Boolean) {
        super.onStartInput(editorInfo, restarting)
        onEditorStarted(editorInfo)
    }

    override fun onFinishInput() {
        super.onFinishInput()
        // The connection is valid only for the current editor session.
        holder.endSession(currentGenerator)
        currentGenerator = 0L
        _state.value = IMEState.Idle
        _snapshot.value = IMESnapshot(IMEState.Idle, false, 0, 0L)
    }

    override fun onFinishInputView(finishInputView: Boolean) {
        super.onFinishInputView(finishInputView)
        if (finishInputView) {
            holder.endSession(currentGenerator)
            currentGenerator = 0L
            _state.value = IMEState.Idle
            _snapshot.value = IMESnapshot(IMEState.Idle, false, 0, 0L)
        }
    }

    private fun onEditorStarted(editor: EditorInfo) {
        // The framework obtains the connection via getCurrentInputConnection; the generation
        // is bumped here so any in-flight operation from a previous editor becomes stale.
        val connection = getCurrentInputConnection()
        if (connection == null) {
            // No editor to attach to: keep the service idle rather than holding a stale token.
            currentGenerator = 0L
            _state.value = IMEState.Idle
            _snapshot.value = IMESnapshot(IMEState.Idle, false, 0, 0L)
            return
        }
        currentGenerator = holder.beginSession(
            connection = connection,
            editor = editor,
            hint = "input started for ${editor.packageName ?: "?"}",
        )
        _state.value = IMEState.Ready
        _snapshot.value = IMESnapshot(
            state = IMEState.Ready,
            hasConnection = true,
            editorId = editor.editorId,
            lastGeneration = currentGenerator,
        )
    }

    // ---------------------------------------------------------------- operations exposed to the router

    /**
     * Executes a text operation through the current [InputConnection] when available.
     * Returns a [ControlActionResult]; does not throw.
     */
    suspend fun executeText(action: ControlAction): ControlActionResult<Any?> {
        if (action is ControlAction.CommitText) return commit(action.text)
        if (action is ControlAction.ReplaceText) return replace(action.text)
        if (action is ControlAction.DeleteSurrounding) return deleteSurrounding(action.before, action.after)
        if (action is ControlAction.KeyEvent) return key(action.code, action.meta)
        _lastFailure.value = ControlFailure(FailureCode.NOT_SUPPORTED, "IME cannot execute ${action::class.simpleName}")
        return ControlActionResult.Failure(_lastFailure.value!!)
    }

    private fun commit(text: String): ControlActionResult<Any?> {
        val ok = holder.withConnectionOperation { connection ->
            connection.commitText(text, 1, null)
            true
        }
        return if (ok) ControlActionResult.Success(Unit)
        else ControlActionResult.Failure(ControlFailure(FailureCode.STALE_CONNECTION, "No live IME connection"))
    }

    private fun replace(text: String): ControlActionResult<Any?> {
        val ok = holder.withConnectionOperation { connection ->
            // Clear any composing text and commit the replacement.
            connection.setComposingText("", 0)
            connection.commitText(text, 1, null)
            true
        }
        return if (ok) ControlActionResult.Success(Unit)
        else ControlActionResult.Failure(ControlFailure(FailureCode.STALE_CONNECTION, "No live IME connection"))
    }

    private fun deleteSurrounding(before: Int, after: Int): ControlActionResult<Any?> {
        val ok = holder.withConnectionOperation { connection ->
            connection.deleteSurroundingText(before, after)
            true
        }
        return if (ok) ControlActionResult.Success(Unit)
        else ControlActionResult.Failure(ControlFailure(FailureCode.STALE_CONNECTION, "No live IME connection"))
    }

    private fun key(code: Int, meta: Int): ControlActionResult<Any?> {
        val ok = holder.withConnectionOperation { connection ->
            val now = System.currentTimeMillis()
            connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
            connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
            true
        }
        return if (ok) ControlActionResult.Success(Unit)
        else ControlActionResult.Failure(ControlFailure(FailureCode.STALE_CONNECTION, "No live IME connection"))
    }

    /** Reads text before the cursor when supported. */
    suspend fun extractText(): String? = withContext(Dispatchers.Main.immediate) {
        holder.lastEditor() ?: return@withContext null
        val connection = getCurrentInputConnection() ?: return@withContext null
        connection.getTextBeforeCursor(1_000_000, 0)?.toString()
    }

    // ---------------------------------------------------------------- lifecycle helpers

    /** Component name for the SkyTaps IME, stable across processes. */
    val imeId: String get() = "$packageName/.SkyTapsIME"

    /** True when this service is the current input method. */
    fun isCurrentInputMethod(): Boolean {
        val imm = getSystemService(InputMethodManager::class.java) ?: return false
        val current = imm.currentInputMethodInfo ?: return false
        return current.packageName == packageName && current.name == ".SkyTapsIME"
    }

    /** Opens the system input-method settings. */
    fun openSettings() {
        val intent = Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            val fallback = Intent(android.provider.Settings.ACTION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { startActivity(fallback) } catch (_: Exception) { }
        }
    }

    /** Makes this IME the current input method without opening the full settings screen. */
    fun requestActivate() {
        try {
            val imm = getSystemService(InputMethodManager::class.java) ?: return
            imm.enableInputMethod(android.content.ComponentName(packageName, "io.github.himanshujain112.skytaps.ime.SkyTapsIME"))
        } catch (_: Exception) { }
    }

    override fun onCreateInputView(): View {
        // Minimal utility input view: this IME is a programmatic text lane (commit/replace/
        // delete/key events) plus settings access, not a full keyboard UI. Returning a real
        // view keeps the service valid when it is selected as the current input method.
        val root = FrameLayout(this)
        val label = TextView(this).apply {
            text = "SkyTaps IME\nText actions routed here come from the unified control engine. " +
                "Typing inside other apps is handled by the accessibility service."
            textSize = 12f
        }
        root.addView(
            label,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        return root
    }

    override fun onKeyEvent(event: KeyEvent): Boolean = super.onKeyEvent(event)

    companion object {
        /** The live service instance, or null when the IME is not running. */
        @Volatile
        var instance: SkyTapsIME? = null
            private set

        /** Component name for the SkyTaps IME, stable across processes. */
        val COMPONENT_NAME: String = "io.github.himanshujain112.skytaps.ime.SkyTapsIME"

        /** Registers the IME lane with [router]. Returns true if the lane was not already present. */
        fun registerLane(
            router: SystemControlRouter,
            ime: SkyTapsIME,
        ): Boolean {
            if (router.isRegistered(ControlLane.IME)) return false
            router.register(ControlLane.IME) { action ->
                ime.executeText(action)
            }
            return true
        }
    }
}