package io.github.himanshujain112.skytaps.shizuku

import io.github.himanshujain112.skytaps.control.ControlError
import io.github.himanshujain112.skytaps.control.ControlResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ShizukuShellBridgeTest {

    private class FakeProcess(
        private val stdoutBytes: ByteArray = ByteArray(0),
        private val stderrBytes: ByteArray = ByteArray(0),
        private val exitCode: Int = 0,
        private val neverExit: Boolean = false,
        private val binderDiesMidRun: Boolean = false,
    ) : ShellProcess {
        val destroyed = AtomicBoolean(false)
        override val stdout: java.io.InputStream = ByteArrayInputStream(stdoutBytes)
        override val stderr: java.io.InputStream = ByteArrayInputStream(stderrBytes)

        override fun waitFor(): Int {
            if (neverExit) {
                while (!destroyed.get()) Thread.sleep(10)
                return -1
            }
            if (binderDiesMidRun) {
                Thread.sleep(50)
                throw IllegalStateException("binder died")
            }
            return exitCode
        }

        override fun destroy() { destroyed.set(true) }
        override fun close() {}
    }

    private class FakeGateway : ShizukuGateway {
        var pingBinder = true
        var preV11 = false
        var serverVersion: Int? = 13
        var permissionGranted = false
        var permanentlyDenied = false
        var requestPermissionCalls = 0
        var openProcessCalls = 0
        var lastArgv: List<String>? = null
        var processToReturn: ShellProcess? = null
        var openProcessThrows: Exception? = null

        val receivedListeners = mutableListOf<() -> Unit>()
        val deadListeners = mutableListOf<() -> Unit>()
        val permissionListeners = mutableListOf<(Int, Boolean) -> Unit>()

        override fun pingBinder(): Boolean = pingBinder
        override fun isPreV11(): Boolean = preV11
        override fun serverVersion(): Int? = serverVersion
        override fun isPermissionGranted(): Boolean = permissionGranted
        override fun shouldShowRequestPermissionRationale(): Boolean = permanentlyDenied
        override fun requestPermission(requestCode: Int) { requestPermissionCalls++ }
        override fun addBinderReceivedListener(listener: () -> Unit) { receivedListeners.add(listener) }
        override fun removeBinderReceivedListener(listener: () -> Unit) { receivedListeners.remove(listener) }
        override fun addBinderDeadListener(listener: () -> Unit) { deadListeners.add(listener) }
        override fun removeBinderDeadListener(listener: () -> Unit) { deadListeners.remove(listener) }
        override fun addPermissionResultListener(listener: (Int, Boolean) -> Unit) { permissionListeners.add(listener) }
        override fun removePermissionResultListener(listener: (Int, Boolean) -> Unit) { permissionListeners.remove(listener) }

        override fun openProcess(argv: List<String>, env: Array<String>?, dir: String?): ShellProcess {
            openProcessCalls++
            lastArgv = argv
            openProcessThrows?.let { throw it }
            return processToReturn ?: FakeProcess()
        }

        fun fireBinderReceived() { receivedListeners.forEach { it() } }
        fun fireBinderDead() { deadListeners.forEach { it() } }
        fun firePermissionResult(code: Int, granted: Boolean) { permissionListeners.forEach { it(code, granted) } }
    }

    private fun bridge(gw: FakeGateway = FakeGateway()): ShizukuShellBridge = ShizukuShellBridge(gw)

    @Test
    fun unavailableWhenBinderAbsent() = runBlocking {
        val gw = FakeGateway().apply { pingBinder = false }
        val b = bridge(gw)
        val result = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(result is ControlResult.Failure)
        assertEquals(ControlError.Unavailable::class, (result as ControlResult.Failure).error::class)
        assertEquals(0, gw.openProcessCalls)
    }

    @Test
    fun permissionDenied() = runBlocking {
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = false; permanentlyDenied = false }
        val b = bridge(gw)
        b.refreshState()
        val result = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(result is ControlResult.Failure)
        val err = (result as ControlResult.Failure).error
        assertTrue(err is ControlError.PermissionDenied)
        assertFalse((err as ControlError.PermissionDenied).permanentlyDenied)
        assertEquals(0, gw.openProcessCalls)
    }

    @Test
    fun permissionDeniedPermanently() = runBlocking {
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = false; permanentlyDenied = true }
        val b = bridge(gw)
        b.refreshState()
        val result = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(result is ControlResult.Failure)
        val err = (result as ControlResult.Failure).error
        assertTrue(err is ControlError.PermissionDenied)
        assertTrue((err as ControlError.PermissionDenied).permanentlyDenied)
    }

    @Test
    fun requestPermissionDeniedPermanentlyDoesNotCallGateway() = runBlocking {
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = false; permanentlyDenied = true }
        val b = bridge(gw)
        b.refreshState()
        val result = b.requestPermission()
        assertTrue(result is ControlResult.Failure)
        assertEquals(0, gw.requestPermissionCalls)
    }

    @Test
    fun binderDeadBeforeCall() = runBlocking {
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = true }
        val b = bridge(gw)
        b.refreshState()
        gw.pingBinder = false
        gw.fireBinderDead()
        val result = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(result is ControlResult.Failure)
        assertEquals(ControlError.BinderDead::class, (result as ControlResult.Failure).error::class)
    }

    @Test
    fun binderDiesMidRun() = runBlocking {
        val proc = FakeProcess(binderDiesMidRun = true)
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = true; processToReturn = proc }
        val b = bridge(gw)
        b.refreshState()
        gw.pingBinder = false
        val result = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(result is ControlResult.Failure)
        assertTrue((result as ControlResult.Failure).error is ControlError.BinderDead || result.error is ControlError.ExecutionFailed)
    }

    @Test
    fun permissionRevoked() = runBlocking {
        val proc = FakeProcess(exitCode = 0, stdoutBytes = "ok".toByteArray())
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = true; processToReturn = proc }
        val b = bridge(gw)
        b.refreshState()
        // first call succeeds
        val first = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(first is ControlResult.Success)
        // revoke
        gw.permissionGranted = false
        val second = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(second is ControlResult.Failure)
        assertTrue((second as ControlResult.Failure).error is ControlError.PermissionRevoked)
        // process not opened on revoked call
        assertEquals(1, gw.openProcessCalls)
    }

    @Test
    fun successfulCommandCapturesStreams() = runBlocking {
        val proc = FakeProcess(
            stdoutBytes = "Pixel 9\n".toByteArray(),
            stderrBytes = "warning\n".toByteArray(),
            exitCode = 0,
        )
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = true; processToReturn = proc }
        val b = bridge(gw)
        b.refreshState()
        val result = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(result is ControlResult.Success)
        val out = (result as ControlResult.Success).value
        assertEquals(0, out.exitCode)
        assertEquals("Pixel 9\n", out.stdout)
        assertEquals("warning\n", out.stderr)
        assertEquals(ValidatedShellOperation.DEVICE_MODEL.argv, gw.lastArgv)
    }

    @Test
    fun nonzeroExit() = runBlocking {
        val proc = FakeProcess(
            stdoutBytes = "out".toByteArray(),
            stderrBytes = "err".toByteArray(),
            exitCode = 2,
        )
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = true; processToReturn = proc }
        val b = bridge(gw)
        b.refreshState()
        val result = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(result is ControlResult.Failure)
        val err = (result as ControlResult.Failure).error
        assertTrue(err is ControlError.NonZeroExit)
        assertEquals(2, (err as ControlError.NonZeroExit).exitCode)
        assertEquals("out", err.stdout)
        assertEquals("err", err.stderr)
    }

    @Test
    fun timeoutDestroysProcess() = runBlocking {
        val proc = FakeProcess(neverExit = true)
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = true; processToReturn = proc }
        val b = bridge(gw)
        b.refreshState()
        val result = withTimeout(5_000) {
            b.execute(ValidatedShellOperation.DEVICE_MODEL, timeoutMs = 100L)
        }
        assertTrue(result is ControlResult.Failure)
        assertTrue((result as ControlResult.Failure).error is ControlError.Timeout)
        assertTrue(proc.destroyed.get())
    }

    @Test
    fun cancellationDestroysProcess() = runBlocking {
        val proc = FakeProcess(neverExit = true)
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = true; processToReturn = proc }
        val b = bridge(gw)
        b.refreshState()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val deferred = scope.async {
            b.execute(ValidatedShellOperation.DEVICE_MODEL, timeoutMs = 60_000L)
        }
        kotlinx.coroutines.delay(100)
        deferred.cancel()
        val result = try { deferred.await() } catch (e: Exception) { null }
        // cancellation may complete normally with Cancelled or throw; accept either
        if (result != null) {
            assertTrue(result is ControlResult.Failure)
            assertTrue((result as ControlResult.Failure).error is ControlError.Cancelled)
        }
        assertTrue(proc.destroyed.get())
    }

    @Test
    fun deviceServiceRestartRecovery() = runBlocking {
        val proc = FakeProcess(stdoutBytes = "ok".toByteArray(), exitCode = 0)
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = true; processToReturn = proc }
        val b = bridge(gw)
        b.refreshState()
        // death
        gw.pingBinder = false
        gw.fireBinderDead()
        assertEquals(ShizukuState.BinderDead, b.state.value)
        // restart
        gw.pingBinder = true
        gw.permissionGranted = true
        gw.fireBinderReceived()
        assertEquals(ShizukuState.Ready, b.state.value)
        val result = b.execute(ValidatedShellOperation.DEVICE_MODEL)
        assertTrue(result is ControlResult.Success)
    }

    @Test
    fun policyGuardDenied() = runBlocking {
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = true }
        val b = bridge(gw)
        b.refreshState()
        val result = b.execute(ValidatedShellOperation.DEVICE_MODEL) { throw IllegalStateException("policy") }
        assertTrue(result is ControlResult.Failure)
        assertTrue((result as ControlResult.Failure).error is ControlError.PolicyDenied)
        assertEquals(0, gw.openProcessCalls)
    }

    @Test
    fun requestPermissionSuccess() = runBlocking {
        val gw = FakeGateway().apply { pingBinder = true; permissionGranted = false; permanentlyDenied = false }
        val b = bridge(gw)
        b.refreshState()
        val scope2 = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val job = scope2.async {
            b.requestPermission(timeoutMs = 5_000L)
        }
        kotlinx.coroutines.delay(50)
        gw.permissionGranted = true
        gw.firePermissionResult(ShizukuShellBridge.PERMISSION_REQUEST_CODE, true)
        val result = job.await()
        assertTrue(result is ControlResult.Success)
        assertEquals(1, gw.requestPermissionCalls)
    }

    @Test
    fun capabilitiesReflectState() {
        val gw = FakeGateway().apply { pingBinder = true; preV11 = false; serverVersion = 13; permissionGranted = true; permanentlyDenied = false }
        val b = bridge(gw)
        val caps = b.capabilities()
        assertTrue(caps.available)
        assertFalse(caps.preV11)
        assertEquals(13, caps.serverVersion)
        assertTrue(caps.permissionGranted)
        assertFalse(caps.permanentlyDenied)
    }
}
