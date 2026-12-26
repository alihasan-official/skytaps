package io.github.himanshujain112.skytaps.shizuku

import io.github.himanshujain112.skytaps.control.ControlError
import io.github.himanshujain112.skytaps.control.ControlResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Optional Shizuku shell bridge. Pure Kotlin so it can be unit tested with a fake [ShizukuGateway].
 *
 * - Never mandatory: when the binder is absent or permission is missing, calls return
 *   [ControlResult.Failure] instead of throwing or silently falling back.
 * - Only [ValidatedShellOperation] entries (fixed read-only commands) can run; there is no
 *   arbitrary argv entry point.
 * - Binder death is tracked and active processes are destroyed on death/recovery.
 */
internal class ShizukuShellBridge(
    private val gateway: ShizukuGateway,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val maxOutputBytes: Int = MAX_OUTPUT_BYTES,
    private val permissionRequestCode: Int = PERMISSION_REQUEST_CODE,
) {
    private val binderAlive = AtomicBoolean(false)
    private val permissionPreviouslyGranted = AtomicBoolean(false)
    private val hadBinder = AtomicBoolean(false)
    private val activeProcesses = ConcurrentHashMap<Long, ShellProcess>()
    private val processIdCounter = AtomicLong(0)
    private val binderReceivedListeners = mutableSetOf<() -> Unit>()
    private val binderDeadListeners = mutableSetOf<() -> Unit>()
    private val permissionResultListeners = mutableSetOf<(Int, Boolean) -> Unit>()

    private val _state = MutableStateFlow<ShizukuState>(ShizukuState.Unavailable())
    val state: StateFlow<ShizukuState> = _state

    init {
        gateway.addBinderReceivedListener {
            binderAlive.set(true)
            hadBinder.set(true)
            if (gateway.isPermissionGranted()) {
                permissionPreviouslyGranted.set(true)
                _state.value = ShizukuState.Ready
            } else {
                _state.value = ShizukuState.PermissionDenied(gateway.shouldShowRequestPermissionRationale())
            }
            binderReceivedListeners.forEach { it() }
        }
        gateway.addBinderDeadListener {
            binderAlive.set(false)
            permissionPreviouslyGranted.set(false)
            activeProcesses.values.forEach { runCatching { it.destroy() } }
            activeProcesses.clear()
            _state.value = ShizukuState.BinderDead
            binderDeadListeners.forEach { it() }
        }
        gateway.addPermissionResultListener { requestCode, granted ->
            permissionResultListeners.forEach { it(requestCode, granted) }
            if (requestCode == permissionRequestCode) {
                if (granted) {
                    permissionPreviouslyGranted.set(true)
                    _state.value = ShizukuState.Ready
                } else {
                    _state.value = ShizukuState.PermissionDenied(gateway.shouldShowRequestPermissionRationale())
                }
            }
        }
    }

    /** Refreshes and returns the current capability state. */
    fun refreshState(): ShizukuState {
        return try {
            if (!gateway.pingBinder()) {
                val wasAlive = binderAlive.getAndSet(false)
                if (wasAlive || hadBinder.get()) {
                    activeProcesses.values.forEach { runCatching { it.destroy() } }
                    activeProcesses.clear()
                    _state.value = ShizukuState.BinderDead
                    ShizukuState.BinderDead
                } else {
                    _state.value = ShizukuState.Unavailable()
                    ShizukuState.Unavailable()
                }
            } else {
                binderAlive.set(true)
                hadBinder.set(true)
                if (gateway.isPreV11()) {
                    _state.value = ShizukuState.Unavailable("Shizuku server is older than v11.")
                    ShizukuState.Unavailable("Shizuku server is older than v11.")
                } else if (gateway.isPermissionGranted()) {
                    permissionPreviouslyGranted.set(true)
                    _state.value = ShizukuState.Ready
                    ShizukuState.Ready
                } else {
                    _state.value = ShizukuState.PermissionDenied(gateway.shouldShowRequestPermissionRationale())
                    ShizukuState.PermissionDenied(gateway.shouldShowRequestPermissionRationale())
                }
            }
        } catch (e: Exception) {
            binderAlive.set(false)
            _state.value = ShizukuState.Unavailable(e.message ?: "Shizuku unavailable.")
            ShizukuState.Unavailable(e.message ?: "Shizuku unavailable.")
        }
    }

    fun capabilities(): ShizukuCapabilities {
        return try {
            val ping = gateway.pingBinder()
            ShizukuCapabilities(
                available = ping && !gateway.isPreV11(),
                preV11 = gateway.isPreV11(),
                serverVersion = gateway.serverVersion(),
                permissionGranted = ping && gateway.isPermissionGranted(),
                permanentlyDenied = gateway.shouldShowRequestPermissionRationale(),
            )
        } catch (e: Exception) {
            ShizukuCapabilities(
                available = false,
                preV11 = false,
                serverVersion = null,
                permissionGranted = false,
                permanentlyDenied = false,
            )
        }
    }

    suspend fun requestPermission(timeoutMs: Long = 60_000L): ControlResult<Unit> {
        val current = refreshState()
        return when (current) {
            is ShizukuState.Unavailable -> ControlResult.Failure(ControlError.Unavailable(current.reason))
            is ShizukuState.BinderDead -> ControlResult.Failure(ControlError.BinderDead)
            is ShizukuState.PermissionDenied -> {
                if (current.permanentlyDenied) {
                    ControlResult.Failure(ControlError.PermissionDenied(true))
                } else {
                    doRequestPermission(timeoutMs)
                }
            }
            is ShizukuState.Ready -> ControlResult.Success(Unit)
        }
    }

    private suspend fun doRequestPermission(timeoutMs: Long): ControlResult<Unit> {
        val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val listener: (Int, Boolean) -> Unit = { code, granted ->
            if (code == permissionRequestCode) deferred.complete(granted)
        }
        gateway.addPermissionResultListener(listener)
        return try {
            gateway.requestPermission(permissionRequestCode)
            val granted = withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: return ControlResult.Failure(ControlError.Timeout(timeoutMs))
            if (granted) {
                permissionPreviouslyGranted.set(true)
                _state.value = ShizukuState.Ready
                ControlResult.Success(Unit)
            } else {
                val permanent = gateway.shouldShowRequestPermissionRationale()
                _state.value = ShizukuState.PermissionDenied(permanent)
                ControlResult.Failure(ControlError.PermissionDenied(permanent))
            }
        } catch (e: Exception) {
            ControlResult.Failure(ControlError.ExecutionFailed(e.message ?: "Permission request failed."))
        } finally {
            gateway.removePermissionResultListener(listener)
        }
    }

    /**
     * Runs a validated shell operation. Returns a [ControlResult]; never throws.
     * [guard] is invoked before the process is opened and must throw on policy/cancellation
     * (mapped to [ControlError.PolicyDenied]); it is also re-checked before opening.
     */
    suspend fun execute(
        operation: ValidatedShellOperation,
        timeoutMs: Long = defaultTimeoutMs,
        guard: () -> Unit = {},
    ): ControlResult<ShellOutput> {
        try {
            guard()
        } catch (e: Exception) {
            return ControlResult.Failure(ControlError.PolicyDenied(e.message ?: "Policy denied."))
        }

        val state = refreshState()
        // Detect revocation: previously granted but now denied.
        if (permissionPreviouslyGranted.get() && !gateway.isPermissionGranted()) {
            permissionPreviouslyGranted.set(false)
            _state.value = ShizukuState.PermissionDenied(gateway.shouldShowRequestPermissionRationale())
            return ControlResult.Failure(ControlError.PermissionRevoked)
        }
        when (state) {
            is ShizukuState.Unavailable -> return ControlResult.Failure(ControlError.Unavailable(state.reason))
            is ShizukuState.BinderDead -> return ControlResult.Failure(ControlError.BinderDead)
            is ShizukuState.PermissionDenied -> {
                if (state.permanentlyDenied) return ControlResult.Failure(ControlError.PermissionDenied(true))
                return ControlResult.Failure(ControlError.PermissionDenied(false))
            }
            is ShizukuState.Ready -> Unit
        }

        if (!gateway.isPermissionGranted()) {
            return ControlResult.Failure(ControlError.PermissionDenied(gateway.shouldShowRequestPermissionRationale()))
        }

        try {
            guard()
        } catch (e: Exception) {
            return ControlResult.Failure(ControlError.PolicyDenied(e.message ?: "Policy denied."))
        }

        val argv = operation.argv
        val processId = processIdCounter.incrementAndGet()
        val process = try {
            gateway.openProcess(argv, null, null)
        } catch (e: Exception) {
            return mapException(e)
        }
        activeProcesses[processId] = process

        return try {
            runProcess(process, timeoutMs)
        } catch (e: Exception) {
            println("EXECUTE CAUGHT: " + e)
            mapException(e)
        } finally {
            activeProcesses.remove(processId)
            runCatching { process.close() }
        }
    }

    private suspend fun runProcess(process: ShellProcess, timeoutMs: Long): ControlResult<ShellOutput> {
        return coroutineScope {
            val stdoutJob = async(ioDispatcher) { readStream(process.stdout, maxOutputBytes) }
            val stderrJob = async(ioDispatcher) { readStream(process.stderr, maxOutputBytes) }
            val waitJob = async(ioDispatcher) { process.waitFor() }
            try {
                val exitCode = runCatching { withTimeoutOrNull(timeoutMs) { waitJob.await() } }.getOrNull()
                if (exitCode == null) {
                    // Timeout: destroy the process (unblocks waitJob) and drain readers.
                    runCatching { process.destroy() }
                    runCatching { withTimeoutOrNull(1_000) { waitJob.await() } }
                    runCatching { stdoutJob.await() }
                    runCatching { stderrJob.await() }
                    return@coroutineScope ControlResult.Failure(ControlError.Timeout(timeoutMs))
                }
                runCatching { withTimeoutOrNull(1_000) { waitJob.await() } }
                val stdout = stdoutJob.await()
                val stderr = stderrJob.await()
                if (exitCode == 0) {
                    ControlResult.Success(ShellOutput(exitCode, stdout, stderr))
                } else {
                    ControlResult.Failure(ControlError.NonZeroExit(exitCode, stdout, stderr))
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                withContext(NonCancellable) {
                    runCatching { process.destroy() }
                    runCatching { waitJob.cancel() }
                    runCatching { stdoutJob.cancel() }
                    runCatching { stderrJob.cancel() }
                    runCatching { waitJob.await() }
                    runCatching { stdoutJob.await() }
                    runCatching { stderrJob.await() }
                }
                return@coroutineScope ControlResult.Failure(ControlError.Cancelled)
            } catch (e: Exception) {
                if (!gateway.pingBinder()) {
                    runCatching { process.destroy() }
                    ControlResult.Failure(ControlError.BinderDead)
                } else {
                    runCatching { process.destroy() }
                    ControlResult.Failure(ControlError.ExecutionFailed(e.message ?: "Shell execution failed."))
                }
            }
        }
    }

    private fun mapException(e: Exception): ControlResult<ShellOutput> {
        return if (!gateway.pingBinder()) ControlResult.Failure(ControlError.BinderDead)
        else ControlResult.Failure(ControlError.ExecutionFailed(e.message ?: "Shell execution failed."))
    }

    private fun readStream(input: InputStream, cap: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var stored = 0
        try {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (stored < cap) {
                    val take = minOf(n, cap - stored)
                    out.write(buffer, 0, take)
                    stored += take
                }
                // drain remainder to avoid pipe deadlock
            }
        } catch (e: Exception) {
            // stream closed or process dead
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    fun dispose() {
        activeProcesses.values.forEach { runCatching { it.destroy(); it.close() } }
        activeProcesses.clear()
        gateway.removeBinderReceivedListener { }
        gateway.removeBinderDeadListener { }
        gateway.removePermissionResultListener { _, _ -> }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS: Long = 30_000L
        const val MAX_OUTPUT_BYTES: Int = 1_048_576
        const val PERMISSION_REQUEST_CODE: Int = 0x5348
    }
}
