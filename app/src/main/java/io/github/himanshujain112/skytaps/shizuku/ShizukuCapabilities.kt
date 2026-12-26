package io.github.himanshujain112.skytaps.shizuku

/** Observable state of the optional Shizuku backend. */
internal sealed class ShizukuState {
    data class Unavailable(val reason: String = "Shizuku is not running.") : ShizukuState()
    data object BinderDead : ShizukuState()
    data class PermissionDenied(val permanentlyDenied: Boolean) : ShizukuState()
    data object Ready : ShizukuState()
}

internal data class ShizukuCapabilities(
    val available: Boolean,
    val preV11: Boolean,
    val serverVersion: Int?,
    val permissionGranted: Boolean,
    val permanentlyDenied: Boolean,
)

internal data class ShellOutput(val exitCode: Int, val stdout: String, val stderr: String)
