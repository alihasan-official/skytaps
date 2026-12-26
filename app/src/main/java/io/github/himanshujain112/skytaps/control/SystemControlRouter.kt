package io.github.himanshujain112.skytaps.control

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Unified control router. Lanes register executors; the router picks the best lane for an action,
 * tracks health, allows at most one automatic fallback hop, and applies a short circuit-breaker
 * cooldown to unhealthy lanes. ActionPolicy is expected to be enforced by callers before routing.
 */
internal class SystemControlRouter(
    private val cooldownMs: Long = 30_000L,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    /** Executor signature: returns a ControlActionResult. */
    typealias Executor = suspend (ControlAction) -> ControlActionResult<Any?>

    private val lanes = ConcurrentHashMap<ControlLane, Executor>()
    private val laneHealth = ConcurrentHashMap<ControlLane, LaneHealth>()
    private val mutex = Mutex()

    data class LaneHealth(
        var healthy: Boolean = true,
        var consecutiveFailures: Int = 0,
        var cooldownUntilMs: Long = 0L,
        var lastFailure: FailureCode? = null,
    )

    fun register(lane: ControlLane, executor: Executor) {
        lanes[lane] = executor
        laneHealth.putIfAbsent(lane, LaneHealth())
    }

    fun isRegistered(lane: ControlLane): Boolean = lanes.containsKey(lane)

    fun health(lane: ControlLane): LaneHealth = laneHealth.getOrPut(lane) { LaneHealth() }

    /** Capability: a lane is usable if registered, healthy, and not in cooldown. */
    fun isUsable(lane: ControlLane): Boolean {
        val h = laneHealth[lane] ?: return lanes.containsKey(lane)
        if (!lanes.containsKey(lane)) return false
        if (!h.healthy) return false
        return nowMs() >= h.cooldownUntilMs
    }

    /** Preferred lane for an action type. */
    fun preferredLane(action: ControlAction): ControlLane = when (action) {
        is ControlAction.CommitText, is ControlAction.ReplaceText,
        is ControlAction.DeleteSurrounding, is ControlAction.KeyEvent -> ControlLane.IME
        is ControlAction.ClipboardRead, is ControlAction.ClipboardWrite -> ControlLane.CLIPBOARD
        is ControlAction.ShellExec -> ControlLane.SHIZUKU
        else -> ControlLane.ACCESSIBILITY
    }

    /** Fallback lane when the preferred lane is unavailable (at most one hop). */
    fun fallbackLane(action: ControlAction, failed: ControlLane): ControlLane? = when (failed) {
        ControlLane.IME -> ControlLane.ACCESSIBILITY
        ControlLane.SHIZUKU -> null  // no silent fallback for privileged ops
        ControlLane.CLIPBOARD -> null
        else -> null
    }

    suspend fun execute(action: ControlAction): ControlActionResult<Any?> {
        val primary = preferredLane(action)
        val result = runLane(primary, action)
        if (result is ControlActionResult.Success) return result
        // bounded fallback: at most one hop
        val fb = fallbackLane(action, primary)
        if (fb != null && isUsable(fb)) {
            return runLane(fb, action)
        }
        return result
    }

    private suspend fun runLane(lane: ControlLane, action: ControlAction): ControlActionResult<Any?> {
        val executor = lanes[lane] ?: return ControlActionResult.Failure(
            ControlFailure(FailureCode.UNAVAILABLE, "Lane $lane not registered.")
        )
        if (!isUsable(lane)) {
            return ControlActionResult.Failure(ControlFailure(FailureCode.UNAVAILABLE, "Lane $lane not usable."))
        }
        val result = try {
            executor(action)
        } catch (e: Exception) {
            ControlActionResult.Failure(ControlFailure(FailureCode.EXECUTION_FAILED, e.message ?: "Execution failed."))
        }
        val health = laneHealth.getOrPut(lane) { LaneHealth() }
        if (result is ControlActionResult.Success) {
            health.healthy = true
            health.consecutiveFailures = 0
            health.lastFailure = null
        } else {
            health.consecutiveFailures++
            health.lastFailure = (result as ControlActionResult.Failure).failure.code
            if (health.consecutiveFailures >= 3) {
                health.healthy = false
                health.cooldownUntilMs = nowMs() + cooldownMs
            }
        }
        return result
    }

    /** Manually mark a lane healthy again (e.g. after user recovery). */
    fun resetLane(lane: ControlLane) {
        laneHealth[lane] = LaneHealth()
    }

    /** Removes a lane executor (e.g. when the IME service is destroyed). */
    fun unregister(lane: ControlLane) {
        lanes.remove(lane)
        laneHealth.remove(lane)
    }

    /** Snapshot of every lane's health for diagnostics/UI. */
    fun snapshotHealth(): Map<ControlLane, LaneHealth> = laneHealth.toMap()
}