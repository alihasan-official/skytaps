package io.github.himanshujain112.skytaps.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.himanshujain112.skytaps.control.ControlLane
import io.github.himanshujain112.skytaps.control.ControlLaneStatus
import io.github.himanshujain112.skytaps.control.ControlStatus
import io.github.himanshujain112.skytaps.control.SelfTestCheck
import io.github.himanshujain112.skytaps.control.SelfTestResult

/**
 * Minimal Control & Diagnostics screen (Jetpack Compose).
 *
 * Displays live status for:
 * - AccessibilityService (PhoneService active),
 * - InputMethodService (SkyTapsIME state),
 * - Shizuku availability/permission,
 * - Clipboard (last read, errors),
 * - Unified action engine (per-lane health, active lane, last failure).
 *
 * Actions: Capability refresh, Run Self-Test, open relevant Android settings, clear recovery
 * instructions. Last failure code and current active execution lane are surfaced prominently.
 *
 * @param status aggregated lane/status state from [io.github.himanshujain112.skytaps.control.ControlDiagnosticsViewModel.status]
 * @param imeState current IME lifecycle state string (or "Unavailable")
 * @param accessibilityActive whether the accessibility service is running
 * @param onRefresh refresh all capabilities
 * @param onSelfTest run the self-test (returns a result; the VM updates lastSelfTest)
 * @param onOpenSettings open settings for a lane
 * @param onOpenAccessibility open accessibility settings
 * @param onOpenAppSettings open app settings
 * @param onClearSelfTest clear the last self-test result
 * @param onClearClipboardError clear the clipboard error display
 */
@Composable
fun ControlDiagnosticsScreen(
    status: ControlStatus,
    imeState: String,
    accessibilityActive: Boolean,
    isRunningSelfTest: Boolean,
    onRefresh: () -> Unit,
    onSelfTest: () -> Unit,
    onOpenSettings: (ControlLane) -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onClearSelfTest: () -> Unit,
    onClearClipboardError: () -> Unit,
) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Control & Diagnostics", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Live status of the accessibility service, IME, Shizuku, clipboard and unified action engine.",
            style = MaterialTheme.typography.bodyMedium,
        )

        // Summary banner
        val failing = status.lanes.values.any { it.lastFailure != null && !it.usable }
        val bannerColor = when {
            isRunningSelfTest -> MaterialTheme.colorScheme.primaryContainer
            failing -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.secondaryContainer
        }
        Surface(color = bannerColor, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    if (isRunningSelfTest) "Running self-test…"
                    else if (failing) "Some lanes are failing or cooling down"
                    else "All usable lanes are operational",
                    style = MaterialTheme.typography.titleSmall,
                )
                if (!accessibilityActive) {
                    Text("Accessibility service is off. Control actions that need the screen (tap/scroll) are unavailable.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // Accessibility
        LaneCard(
            title = "AccessibilityService (PhoneService)",
            statusText = if (accessibilityActive) "Active" else "Inactive",
            statusColor = if (accessibilityActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            detail = "Reads controls, taps, scrolls and types in other apps. Required for screen-based actions.",
            onOpen = onOpenAccessibility,
            settingsLabel = "Open Accessibility settings",
        )

        // IME
        LaneCard(
            title = "InputMethodService (SkyTapsIME)",
            statusText = imeState,
            statusColor = when (imeState) {
                "Ready", "Idle" -> MaterialTheme.colorScheme.primary
                "Stale" -> MaterialTheme.colorScheme.tertiary
                "Destroyed", "Unavailable" -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.secondary
            },
            detail = "Real IME for typed input. Select it in Settings → System → Languages & input → Manage keyboards.",
            onOpen = { onOpenSettings(ControlLane.IME) },
            settingsLabel = "Open IME settings",
        )

        // Shizuku
        val shizuku = status.shizukuCapabilities
        LaneCard(
            title = "Shizuku (privileged shell)",
            statusText = when {
                shizuku == null -> "Not installed"
                !shizuku.available -> "Unavailable"
                shizuku.permissionGranted -> "Ready"
                shizuku.permanentlyDenied -> "Permission denied (permanently)"
                else -> "Permission required"
            },
            statusColor = when {
                shizuku == null -> MaterialTheme.colorScheme.error
                shizuku.permissionGranted -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.tertiary
            },
            detail = "Optional privileged shell for read-only getprop. Never mandatory; no root assumed. Server ${shizuku?.serverVersion ?: "-"}.",
            onOpen = { onOpenSettings(ControlLane.SHIZUKU) },
            settingsLabel = "Open Shizuku settings",
        )

        // Clipboard
        LaneCard(
            title = "Clipboard",
            statusText = if (status.clipboardError != null) "Error" else if (status.clipboardTextLength > 0) "Available" else "Empty",
            statusColor = if (status.clipboardError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            detail = if (status.clipboardError != null) status.clipboardError
            else "Last read: ${status.clipboardTextLength} chars. Android 10+ restricts reads to focused apps; the manager reports this honestly.",
            onOpen = { onOpenSettings(ControlLane.CLIPBOARD) },
            onClearError = if (status.clipboardError != null) onClearClipboardError else null,
            settingsLabel = "Open app settings",
        )

        // Unified action engine
        LaneCard(
            title = "Unified action engine (SystemControlRouter)",
            statusText = "Routing active",
            statusColor = MaterialTheme.colorScheme.primary,
            detail = "IME → Accessibility fallback (one hop); Shizuku/Clipboard have no silent fallback. Circuit breaker after 3 failures.",
            onOpen = { onOpenSettings(ControlLane.SYSTEM) },
            settingsLabel = "Open system settings",
        )

        // Per-lane table
        Text("Lane health", style = MaterialTheme.typography.titleMedium)
        status.lanes.forEach { (lane, h) ->
            LaneRow(lane, h)
        }

        // Last failure / active lane
        val failingLaneEntry = status.lanes.entries.firstOrNull { it.value.lastFailure != null }
        Text("Last failure", style = MaterialTheme.typography.titleMedium)
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp)) {
                if (failingLaneEntry != null) {
                    val (lane, h) = failingLaneEntry
                    Text("Lane: $lane", style = MaterialTheme.typography.bodySmall)
                    Text("Code: ${h.lastFailure?.name ?: "none"}", style = MaterialTheme.typography.bodySmall)
                    Text("Failures: ${h.consecutiveFailures}, cooldown: ${if (h.inCooldown) "active" else "idle"}", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("No lane has recorded a failure.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // Self-test
        Text("Self-test", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onSelfTest, enabled = !isRunningSelfTest) {
                Text(if (isRunningSelfTest) "Running…" else "Run Self-Test")
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onClearSelfTest) { Text("Clear") }
        }
        val selfTest = status.lastSelfTest
        if (selfTest != null) {
            SelfTestResultCard(selfTest)
        }

        // Recovery instructions
        Text("Recovery instructions", style = MaterialTheme.typography.titleMedium)
        RecoveryCard(
            onOpenAccessibility = onOpenAccessibility,
            onOpenAppSettings = onOpenAppSettings,
        )
    }
}

@Composable
private fun LaneCard(
    title: String,
    statusText: String,
    statusColor: androidx.compose.ui.graphics.Color,
    detail: String,
    onOpen: () -> Unit,
    settingsLabel: String,
    onClearError: (() -> Unit)? = null,
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(statusText, style = MaterialTheme.typography.labelMedium, color = statusColor)
            }
            Text(detail, style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onOpen) { Text(settingsLabel) }
                if (onClearError != null) {
                    TextButton(onClick = onClearError) { Text("Clear error") }
                }
            }
        }
    }
}

@Composable
private fun LaneRow(lane: ControlLane, status: ControlLaneStatus) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(lane.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Text(
            when {
                !status.registered -> "unregistered"
                status.inCooldown -> "cooldown"
                status.usable -> "ok"
                else -> "failing"
            },
            style = MaterialTheme.typography.bodySmall,
            color = when {
                status.usable -> MaterialTheme.colorScheme.primary
                status.inCooldown -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.error
            },
        )
        if (status.lastFailure != null) {
            Text(" · ${status.lastFailure.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun SelfTestResultCard(result: SelfTestResult) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Passed ${result.passed} · Failed ${result.failed} · Skipped ${result.skipped}",
                style = MaterialTheme.typography.titleSmall,
            )
            result.checks.forEach { check ->
                val (label, color) = when (check) {
                    is SelfTestCheck.Pass -> "PASS" to MaterialTheme.colorScheme.primary
                    is SelfTestCheck.Fail -> "FAIL" to MaterialTheme.colorScheme.error
                    is SelfTestCheck.Skip -> "SKIP" to MaterialTheme.colorScheme.tertiary
                }
                val reason = if (check is SelfTestCheck.Fail) " — ${check.reason}"
                else if (check is SelfTestCheck.Skip) " — ${check.reason}" else ""
                Text("$label ${check.name}$reason", style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
    }
}

@Composable
private fun RecoveryCard(onOpenAccessibility: () -> Unit, onOpenAppSettings: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("If something is not working", style = MaterialTheme.typography.titleSmall)
            Text("• Accessibility off: enable Skytaps in Settings → Accessibility → Downloaded/Installed services.", style = MaterialTheme.typography.bodySmall)
            Text("• IME not selected: Settings → System → Languages & input → Manage keyboards → SkyTaps → Enable.", style = MaterialTheme.typography.bodySmall)
            Text("• Shizuku denied: open Shizuku app, grant permission, then retry. If permanently denied, re-add Shizuku or revoke/re-grant.", style = MaterialTheme.typography.bodySmall)
            Text("• Clipboard read blocked by OS: the app must have focus to read on Android 10+. Tap into a field first.", style = MaterialTheme.typography.bodySmall)
            Row {
                TextButton(onClick = onOpenAccessibility) { Text("Open Accessibility settings") }
                TextButton(onClick = onOpenAppSettings) { Text("Open app settings") }
            }
        }
    }
}