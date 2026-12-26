package io.github.himanshujain112.skytaps.shizuku

import java.io.InputStream

/**
 * Abstraction over the Shizuku binder, permission API and process primitive.
 * The Android implementation lives in AndroidShizukuGateway; JVM tests use a fake.
 */
internal interface ShizukuGateway {
    fun pingBinder(): Boolean
    fun isPreV11(): Boolean
    fun serverVersion(): Int?
    fun isPermissionGranted(): Boolean
    fun shouldShowRequestPermissionRationale(): Boolean
    fun requestPermission(requestCode: Int)
    fun addBinderReceivedListener(listener: () -> Unit)
    fun removeBinderReceivedListener(listener: () -> Unit)
    fun addBinderDeadListener(listener: () -> Unit)
    fun removeBinderDeadListener(listener: () -> Unit)
    fun addPermissionResultListener(listener: (requestCode: Int, granted: Boolean) -> Unit)
    fun removePermissionResultListener(listener: (requestCode: Int, granted: Boolean) -> Unit)

    /** Opens a process using an already validated command. Never pass model-supplied argv here. */
    fun openProcess(argv: List<String>, env: Array<String>?, dir: String?): ShellProcess
}

/** Minimal process abstraction over Shizuku's IRemoteProcess. */
internal interface ShellProcess {
    val stdout: InputStream
    val stderr: InputStream
    fun waitFor(): Int
    fun destroy()
    fun close()
}
