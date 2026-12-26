package io.github.himanshujain112.skytaps.shizuku

/**
 * Closed allowlist of privileged shell operations. Only fixed, read-only getprop queries exist;
 * there is no API for arbitrary argv from models, voices or UI.
 */
internal enum class ValidatedShellOperation(internal val argv: List<String>) {
    DEVICE_MODEL(listOf("getprop", "ro.product.model")),
    ANDROID_RELEASE(listOf("getprop", "ro.build.version.release")),
    SDK_INT(listOf("getprop", "ro.build.version.sdk")),
}
