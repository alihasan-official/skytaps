package io.github.himanshujain112.skytaps.control

/** Execution lane for a unified control action. */
enum class ControlLane { IME, ACCESSIBILITY, SHIZUKU, CLIPBOARD, SYSTEM }

/** Failure codes shared across all control lanes. */
enum class FailureCode {
    UNAVAILABLE, PERMISSION_DENIED, STALE_CONNECTION, TIMEOUT, CANCELLED,
    POLICY_DENIED, EXECUTION_FAILED, NOT_SUPPORTED,
}

/** Unified failure result carrying a code and optional detail. */
data class ControlFailure(val code: FailureCode, val detail: String = "")

/** Unified result for any control action. */
sealed class ControlActionResult<out T> {
    data class Success<T>(val value: T) : ControlActionResult<T>()
    data class Failure(val failure: ControlFailure) : ControlActionResult<Nothing>()
}