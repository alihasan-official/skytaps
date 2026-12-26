package io.github.himanshujain112.skytaps.control

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.himanshujain112.skytaps.ime.IMESnapshot
import io.github.himanshujain112.skytaps.ime.IMEState
import io.github.himanshujain112.skytaps.ime.SkyTapsIME
import io.github.himanshujain112.skytaps.shizuku.ShizukuCapabilities
import io.github.himanshujain112.skytaps.shizuku.ShizukuShellBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.stateIn

/**
 * Coordinates the live status of every control lane for the diagnostics UI.
 *
 * It owns:
 * - the [SystemControlRouter] with lane executors (IME, clipboard, Shizuku),
 * - the IME tracker/snapshot when an IME instance is available,
 * - a [ResilientClipboardManager],
 * - the optional [ShizukuShellBridge],
 * and exposes a single aggregated [ControlStatus] plus per-lane health.
 *
 * Lane executors are registered lazily so the diagnostics screen works even before the
 * user selects the IME. Unavailable lanes report UNAVAILABLE rather than pretending to work.
 */
class ControlDiagnosticsViewModel(app: Application) : AndroidViewModel(app) {

    private val context: Context = app

    /** The unified router. Uses the app's shared router when available so diagnostics reflect live lanes. */
    private val sharedRouter: Boolean = app is io.github.himanshujain112.skytaps.Skytaps
    internal val router: SystemControlRouter = if (sharedRouter) (app as io.github.himanshujain112.skytaps.Skytaps).controlRouter
        else SystemControlRouter()

    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Shared clipboard from the app (single instance); private manager otherwise. */
    private val clipboard: ResilientClipboardManager =
        (app as? io.github.himanshujain112.skytaps.Skytaps)?.clipboard
            ?: ResilientClipboardManager(app)

    /** The live IME service, or null when no SkyTapsIME instance exists. */
    private val ime: SkyTapsIME? get() = SkyTapsIME.instance

    /** The app's Shizuku bridge (never mandatory; null when not owned by Skytaps). */
    private val shizuku: ShizukuShellBridge? =
        (app as? io.github.himanshujain112.skytaps.Skytaps)?.shizukuBridge

    private val _shizukuCapabilities = MutableStateFlow<ShizukuCapabilities?>(null)
    val shizukuCapabilities: StateFlow<ShizukuCapabilities?> = _shizukuCapabilities.asStateFlow()

    private val _lastSelfTest = MutableStateFlow<SelfTestResult?>(null)
    val lastSelfTest: StateFlow<SelfTestResult?> = _lastSelfTest.asStateFlow()

    private val _isRunningSelfTest = MutableStateFlow(false)
    val isRunningSelfTest: StateFlow<Boolean> = _isRunningSelfTest.asStateFlow()

    /** The IME state snapshot (Unavailable when no IME instance is wired). */
    private val _imeSnapshot = MutableStateFlow(
        IMESnapshot(IMEState.Unavailable, false, 0, 0L)
    )
    val imeSnapshot: StateFlow<IMESnapshot> = _imeSnapshot.asStateFlow()

    /** Aggregated status derived from lane health + clipboard + Shizuku + last self-test. */
    val status: StateFlow<ControlStatus> = combine(
        kotlinx.coroutines.flow.flow {
            while (true) {
                emit(router.snapshotHealth())
                kotlinx.coroutines.delay(500)
            }
        },
        clipboard.lastRead,
        clipboard.lastError,
        _shizukuCapabilities,
        _lastSelfTest,
    ) { lanes, clip, clipErr, shizukuCaps, selfTest ->
        ControlStatus(
            lanes = lanes.entries.associate { (lane, h) ->
                lane to ControlLaneStatus(
                    usable = router.isUsable(lane),
                    registered = router.isRegistered(lane),
                    consecutiveFailures = h.consecutiveFailures,
                    lastFailure = h.lastFailure,
                    inCooldown = h.cooldownUntilMs > System.currentTimeMillis(),
                )
            },
            clipboardTextLength = clip?.length ?: 0,
            clipboardError = clipErr,
            shizukuCapabilities = shizukuCaps,
            lastSelfTest = selfTest,
        )
    }.stateIn(scope, SharingStarted.Eagerly, ControlStatus.empty())

    init {
        // When using the shared app router, lanes are already registered (clipboard/Shizuku
        // by the app, IME by the service itself). Only register on a private router.
        if (!sharedRouter) registerLanes()
        clipboard.registerListener()
        refreshCapabilities()
    }

    /** Registers the IME, clipboard and Shizuku lane executors. Safe to call repeatedly. */
    private fun registerLanes() {
        // IME lane: only functional when a SkyTapsIME instance is reachable.
        router.register(ControlLane.IME) { action ->
            val imeRef = ime
            if (imeRef == null) {
                ControlActionResult.Failure(
                    ControlFailure(FailureCode.UNAVAILABLE, "SkyTaps IME service is not running.")
                )
            } else {
                imeRef.executeText(action)
            }
        }
        // Clipboard lane: read/write through ResilientClipboardManager.
        router.register(ControlLane.CLIPBOARD) { action ->
            when (action) {
                is ControlAction.ClipboardWrite -> if (clipboard.write(action.text))
                    ControlActionResult.Success(Unit)
                else ControlActionResult.Failure(
                    ControlFailure(FailureCode.EXECUTION_FAILED, clipboard.lastError.value ?: "write failed")
                )
                is ControlAction.ClipboardRead -> clipboard.readWithReason().let { result ->
                    when (result) {
                        is ClipboardRead.Success -> ControlActionResult.Success(result.text)
                        is ClipboardRead.Failure -> ControlActionResult.Failure(
                            ControlFailure(FailureCode.PERMISSION_DENIED, result.reason)
                        )
                    }
                }
                else -> ControlActionResult.Failure(
                    ControlFailure(FailureCode.NOT_SUPPORTED, "Clipboard lane cannot execute ${action::class.simpleName}")
                )
            }
        }
        // Shizuku lane: only when a bridge exists; privileged ops never fall back silently.
        router.register(ControlLane.SHIZUKU) { action ->
            val bridge = shizuku
            if (bridge == null) {
                ControlActionResult.Failure(
                    ControlFailure(FailureCode.UNAVAILABLE, "Shizuku is not available.")
                )
            } else if (action is ControlAction.ShellExec) {
                bridge.execute(action.operation).let { result ->
                    when (result) {
                        is io.github.himanshujain112.skytaps.control.ControlResult.Success ->
                            ControlActionResult.Success(result.value)
                        is io.github.himanshujain112.skytaps.control.ControlResult.Failure ->
                            ControlActionResult.Failure(
                                ControlFailure(mapFailure(result.error))
                            )
                    }
                }
            } else {
                ControlActionResult.Failure(
                    ControlFailure(FailureCode.NOT_SUPPORTED, "Shizuku lane handles ShellExec only.")
                )
            }
        }
    }

    /**
     * Refreshes all capability state (IME, Shizuku, clipboard). Safe to call from the UI.
     */
    fun refreshCapabilities() {
        _shizukuCapabilities.value = shizuku?.capabilities()
        val imeRef = ime
        _imeSnapshot.value = imeRef?.snapshot?.value
            ?: IMESnapshot(IMEState.Unavailable, false, 0, 0L)
    }

    /**
     * Runs a lightweight self-test: verifies routing priority, clipboard write/read, and
     * (when wired) IME lane responsiveness. Returns a [SelfTestResult].
     */
    suspend fun runSelfTest(): SelfTestResult {
        _isRunningSelfTest.value = true
        val checks = mutableListOf<SelfTestCheck>()
        try {
            // 1. Routing priority: text actions must prefer the IME lane.
            checks += runCheck("routing") {
                check(router.preferredLane(ControlAction.CommitText("x")) == ControlLane.IME)
                check(router.preferredLane(ControlAction.ClipboardRead) == ControlLane.CLIPBOARD)
                check(router.preferredLane(ControlAction.TapNode("1")) == ControlLane.ACCESSIBILITY)
                if (ime != null) {
                    check(router.isRegistered(ControlLane.IME))
                    check(router.isUsable(ControlLane.IME))
                }
            }

            // 2. Clipboard write/read round-trip, restoring the previous contents.
            checks += runCheck("clipboard") {
                val before = clipboard.readWithReason()
                val previous = (before as? ClipboardRead.Success)?.text
                check(clipboard.write("skytaps-self-test")) { "clipboard write returned false" }
                val read = clipboard.read()
                check(read == "skytaps-self-test") { "clipboard read mismatch: $read" }
                // Restore what the user had (or clear it if it was empty).
                clipboard.write(previous ?: "")
            }

            // 3. Shizuku availability (informational; absent is a skip, not a failure).
            checks += runCheckOptional("shizuku", prerequisite = shizuku != null) {
                val caps = shizuku!!.capabilities()
                check(caps.available) { "Shizuku not available: ${caps.serverVersion ?: "?"}" }
            }

            // 4. IME lifecycle (informational).
            checks += runCheckOptional("ime", prerequisite = ime != null) {
                val state = ime!!.state.value
                check(state == IMEState.Idle || state == IMEState.Ready) { "IME in unexpected state $state" }
            }
        } finally {
            _isRunningSelfTest.value = false
        }
        val result = SelfTestResult(checks)
        _lastSelfTest.value = result
        return result
    }

    /** Builds a self-test check, converting a thrown failure into a Fail. */
    private suspend fun runCheck(name: String, block: suspend () -> Unit): SelfTestCheck {
        return try {
            block()
            SelfTestCheck.Pass(name)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            SelfTestCheck.Fail(name, t.message ?: t.javaClass.simpleName)
        }
    }

    /** Like [runCheck] but skips when a prerequisite is absent (e.g. Shizuku/IME not installed). */
    private suspend fun runCheckOptional(name: String, prerequisite: Boolean, block: suspend () -> Unit): SelfTestCheck {
        if (!prerequisite) return SelfTestCheck.Skip(name, "prerequisite not available")
        return runCheck(name, block)
    }

    /** Opens the relevant Android settings for a lane. */
    fun openSettingsFor(lane: ControlLane) {
        val intent = when (lane) {
            ControlLane.IME -> Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
            ControlLane.CLIPBOARD -> Intent(Settings.ACTION_SETTINGS)
            ControlLane.SHIZUKU -> Intent(Settings.ACTION_SETTINGS)
            ControlLane.ACCESSIBILITY -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            ControlLane.SYSTEM -> Intent(Settings.ACTION_SETTINGS)
        }
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { }
    }

    /** Opens this app's accessibility settings. */
    fun openAccessibilitySettings() {
        try {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) { }
    }

    /** Opens this app's settings. */
    fun openAppSettings() {
        try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$context.packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) { }
    }

    /** Clears the last self-test result. */
    fun clearSelfTest() {
        _lastSelfTest.value = null
    }

    /** Clears the clipboard error display. */
    fun clearClipboardError() {
        clipboard.clearError()
    }

    /** Maps a Shizuku error onto the unified [FailureCode]. */
    private fun mapFailure(error: io.github.himanshujain112.skytaps.control.ControlError): FailureCode = when (error) {
        is io.github.himanshujain112.skytaps.control.ControlError.Unavailable -> FailureCode.UNAVAILABLE
        is io.github.himanshujain112.skytaps.control.ControlError.PermissionDenied -> FailureCode.PERMISSION_DENIED
        io.github.himanshujain112.skytaps.control.ControlError.PermissionRevoked -> FailureCode.PERMISSION_DENIED
        io.github.himanshujain112.skytaps.control.ControlError.BinderDead -> FailureCode.UNAVAILABLE
        is io.github.himanshujain112.skytaps.control.ControlError.NonZeroExit -> FailureCode.EXECUTION_FAILED
        is io.github.himanshujain112.skytaps.control.ControlError.Timeout -> FailureCode.TIMEOUT
        io.github.himanshujain112.skytaps.control.ControlError.Cancelled -> FailureCode.CANCELLED
        is io.github.himanshujain112.skytaps.control.ControlError.PolicyDenied -> FailureCode.POLICY_DENIED
        is io.github.himanshujain112.skytaps.control.ControlError.ExecutionFailed -> FailureCode.EXECUTION_FAILED
    }

    /** Runs the self-test on the ViewModel scope (called from the UI button). */
    fun runSelfTestAsync() {
        viewModelScope.launch { runSelfTest() }
    }

    override fun onCleared() {
        super.onCleared()
        clipboard.dispose()
        scope.cancel()
    }
}

/** Aggregated status shown on the diagnostics screen. */
data class ControlStatus(
    val lanes: Map<ControlLane, ControlLaneStatus>,
    val clipboardTextLength: Int,
    val clipboardError: String?,
    val shizukuCapabilities: ShizukuCapabilities?,
    val lastSelfTest: SelfTestResult?,
) {
    companion object {
        fun empty() = ControlStatus(
            lanes = ControlLane.entries.associateWith { ControlLaneStatus.UNKNOWN },
            clipboardTextLength = 0,
            clipboardError = null,
            shizukuCapabilities = null,
            lastSelfTest = null,
        )
    }
}

/** Health of one control lane. */
data class ControlLaneStatus(
    val usable: Boolean,
    val registered: Boolean,
    val consecutiveFailures: Int,
    val lastFailure: FailureCode?,
    val inCooldown: Boolean,
) {
    companion object {
        val UNKNOWN = ControlLaneStatus(
            usable = false, registered = false, consecutiveFailures = 0, lastFailure = null, inCooldown = false
        )
    }
}

/** Result of a diagnostics self-test. */
data class SelfTestResult(val checks: List<SelfTestCheck>) {
    val passed: Int get() = checks.count { it is SelfTestCheck.Pass }
    val failed: Int get() = checks.count { it is SelfTestCheck.Fail }
    val skipped: Int get() = checks.count { it is SelfTestCheck.Skip }
    val allPassed: Boolean get() = failed == 0
}

/** A single self-test check. */
sealed interface SelfTestCheck {
    val name: String
    data class Pass(override val name: String) : SelfTestCheck
    data class Fail(override val name: String, val reason: String) : SelfTestCheck
    data class Skip(override val name: String, val reason: String) : SelfTestCheck
}