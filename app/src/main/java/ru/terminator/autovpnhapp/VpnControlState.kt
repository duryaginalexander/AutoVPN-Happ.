package ru.terminator.autovpnhapp

/**
 * Commands sent to Happ are toggles, not idempotent ON/OFF operations.
 * A command is considered complete only after Android reports the expected VPN state.
 */
internal enum class VpnCommand(val expectedConnected: Boolean) {
    CONNECT(expectedConnected = true),
    DISCONNECT(expectedConnected = false)
}

internal data class PendingVpnCommand(
    val command: VpnCommand,
    val requestedAtMillis: Long
)
