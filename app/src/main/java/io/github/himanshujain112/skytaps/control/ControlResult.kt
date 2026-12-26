package io.github.himanshujain112.skytaps.control

/** Unified result for optional privileged control operations. */
internal sealed class ControlResult<out T> {
    data class Success<T>(val value: T) : ControlResult<T>()
    data class Failure(val error: ControlError) : ControlResult<Nothing>()
}

/** Every privileged failure mode, mapped without leaking binder/process exceptions. */
internal sealed class ControlError {
    data class Unavailable(val reason: String = "Shizuku is not available.") : ControlError()
    data class PermissionDenied(val permanentlyDenied: Boolean) : ControlError()
    data object PermissionRevoked : ControlError()
    data object BinderDead : ControlError()
    data class NonZeroExit(val exitCode: Int, val stdout: String, val stderr: String) : ControlError()
    data class Timeout(val timeoutMs: Long) : ControlError()
    data object Cancelled : ControlError()
    data class PolicyDenied(val reason: String) : ControlError()
    data class ExecutionFailed(val message: String) : ControlError()
}
