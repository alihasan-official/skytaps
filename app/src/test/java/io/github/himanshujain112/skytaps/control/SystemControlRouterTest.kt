package io.github.himanshujain112.skytaps.control

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SystemControlRouterTest {
    @Test
    fun routingPriorityAndFallback() = runBlocking {
        val router = SystemControlRouter()
        router.register(ControlLane.IME) { ControlActionResult.Failure(ControlFailure(FailureCode.UNAVAILABLE, "no ime")) }
        router.register(ControlLane.ACCESSIBILITY) { ControlActionResult.Success("ok") }
        val r = router.execute(ControlAction.CommitText("hi"))
        assertTrue(r is ControlActionResult.Success)
    }

    @Test
    fun shizukuNoFallback() = runBlocking {
        val router = SystemControlRouter()
        router.register(ControlLane.SHIZUKU) { ControlActionResult.Failure(ControlFailure(FailureCode.PERMISSION_DENIED, "denied")) }
        val r = router.execute(ControlAction.ShellExec(io.github.himanshujain112.skytaps.shizuku.ValidatedShellOperation.DEVICE_MODEL))
        assertTrue(r is ControlActionResult.Failure)
        assertEquals(FailureCode.PERMISSION_DENIED, (r as ControlActionResult.Failure).failure.code)
    }

    @Test
    fun circuitBreaker() = runBlocking {
        val router = SystemControlRouter(cooldownMs = 10_000L)
        router.register(ControlLane.ACCESSIBILITY) { ControlActionResult.Failure(ControlFailure(FailureCode.EXECUTION_FAILED, "boom")) }
        repeat(3) { router.execute(ControlAction.TapNode("x")) }
        assertFalse(router.isUsable(ControlLane.ACCESSIBILITY))
    }
}