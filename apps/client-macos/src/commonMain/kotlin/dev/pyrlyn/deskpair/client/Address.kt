package dev.pyrlyn.deskpair.client

import dev.pyrlyn.deskpair.transport.DEFAULT_LISTEN_PORT
import dev.pyrlyn.deskpair.transport.ManualTarget

/** "host" or "host:port"; anything else is ignored rather than guessed at. */
internal fun manualTarget(text: String): ManualTarget? {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    val colon = trimmed.lastIndexOf(':')
    if (colon < 0) return ManualTarget(trimmed, DEFAULT_LISTEN_PORT)
    val port = trimmed.substring(colon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    val host = trimmed.substring(0, colon).takeIf { it.isNotEmpty() } ?: return null
    return ManualTarget(host, port)
}
