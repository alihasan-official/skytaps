package io.github.himanshujain112.skytaps.control

/** A single unified control operation requested by any provider. */
internal sealed interface ControlAction {
    data class CommitText(val text: String) : ControlAction
    data class ReplaceText(val text: String) : ControlAction
    data class DeleteSurrounding(val before: Int, val after: Int) : ControlAction
    data class KeyEvent(val code: Int, val meta: Int = 0) : ControlAction
    data class TapNode(val nodeId: String) : ControlAction
    data class ScrollNode(val nodeId: String, val forward: Boolean) : ControlAction
    data class LaunchApp(val packageName: String) : ControlAction
    data object ClipboardRead : ControlAction
    data class ClipboardWrite(val text: String) : ControlAction
    data class ShellExec(val operation: io.github.himanshujain112.skytaps.shizuku.ValidatedShellOperation) : ControlAction
}