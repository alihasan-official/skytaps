package io.github.himanshujain112.skytaps.shizuku

import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.InputStream
import java.io.OutputStream

/**
 * Android glue for [ShizukuGateway]. Wraps the Shizuku API 13.1.5 lifecycle/permission API and
 * the server AIDL [IShizukuService.newProcess] primitive (Shizuku#newProcess is private in 13.1.5).
 *
 * Android-only; not compiled by the JVM test harness.
 */
internal class AndroidShizukuGateway(
    private val appContext: Context,
) : ShizukuGateway {

    private val receivedListeners = mutableMapOf<() -> Unit, Shizuku.OnBinderReceivedListener>()
    private val deadListeners = mutableMapOf<() -> Unit, Shizuku.OnBinderDeadListener>()
    private val permissionListeners = mutableMapOf<(Int, Boolean) -> Unit, Shizuku.OnRequestPermissionResultListener>()

    override fun pingBinder(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    override fun isPreV11(): Boolean = runCatching { Shizuku.isPreV11() }.getOrDefault(true)

    override fun serverVersion(): Int? = runCatching { Shizuku.getVersion() }.getOrNull()

    override fun isPermissionGranted(): Boolean =
        runCatching { Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED }
            .getOrDefault(false)

    override fun shouldShowRequestPermissionRationale(): Boolean =
        runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)

    override fun requestPermission(requestCode: Int) {
        runCatching { Shizuku.requestPermission(requestCode) }
    }

    override fun addBinderReceivedListener(listener: () -> Unit) {
        val wrapped = Shizuku.OnBinderReceivedListener { listener() }
        receivedListeners[listener] = wrapped
        Shizuku.addBinderReceivedListenerSticky(wrapped)
    }

    override fun removeBinderReceivedListener(listener: () -> Unit) {
        receivedListeners.remove(listener)?.let { Shizuku.removeBinderReceivedListener(it) }
    }

    override fun addBinderDeadListener(listener: () -> Unit) {
        val wrapped = Shizuku.OnBinderDeadListener { listener() }
        deadListeners[listener] = wrapped
        Shizuku.addBinderDeadListener(wrapped)
    }

    override fun removeBinderDeadListener(listener: () -> Unit) {
        deadListeners.remove(listener)?.let { Shizuku.removeBinderDeadListener(it) }
    }

    override fun addPermissionResultListener(listener: (Int, Boolean) -> Unit) {
        val wrapped = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            listener(requestCode, grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED)
        }
        permissionListeners[listener] = wrapped
        Shizuku.addRequestPermissionResultListener(wrapped)
    }

    override fun removePermissionResultListener(listener: (Int, Boolean) -> Unit) {
        permissionListeners.remove(listener)?.let { Shizuku.removeRequestPermissionResultListener(it) }
    }

    override fun openProcess(argv: List<String>, env: Array<String>?, dir: String?): ShellProcess {
        val binder = Shizuku.getBinder()
            ?: throw IllegalStateException("Shizuku binder is not available.")
        val service = IShizukuService.Stub.asInterface(binder)
            ?: throw IllegalStateException("Shizuku service is not available.")
        val remote = service.newProcess(argv.toTypedArray(), env, dir)
        return ShizukuProcessAdapter(remote)
    }
}

/**
 * Wraps [IRemoteProcess] with stream/close semantics. Mirrors Shizuku's internal
 * ShizukuRemoteProcess behavior (linkToDeath, AutoClose streams) but exposes only
 * what the bridge needs.
 */
class ShizukuProcessAdapter(private val remote: IRemoteProcess) : ShellProcess {
    private val remoteBinder = remote.asBinder()

    init {
        runCatching {
            remoteBinder.linkToDeath({ /* binder died; waitFor will throw or return */ }, 0)
        }
    }

    override val stdout: InputStream by lazy {
        ParcelFileDescriptor.AutoCloseInputStream(remote.outputStream)
    }

    override val stderr: InputStream by lazy {
        ParcelFileDescriptor.AutoCloseInputStream(remote.errorStream)
    }

    override fun waitFor(): Int {
        return try {
            remote.waitFor()
        } catch (e: android.os.RemoteException) {
            throw IllegalStateException("Shizuku process binder died.", e)
        }
    }

    override fun destroy() {
        runCatching { remote.destroy() }
    }

    override fun close() {
        runCatching { (stdout as? ParcelFileDescriptor.AutoCloseInputStream)?.close() }
        runCatching { (stderr as? ParcelFileDescriptor.AutoCloseInputStream)?.close() }
        runCatching { remoteBinder.unlinkToDeath({ }, 0) }
    }
}
