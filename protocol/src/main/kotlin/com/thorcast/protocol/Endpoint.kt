package com.thorcast.protocol

data class Endpoint(val host: String, val port: Int = ProtocolInfo.PORT)

fun parseEndpoint(text: String): Endpoint? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split(':')
    if (parts.size > 2) return null
    val host = parts[0]
    if (host.isEmpty() || host.any { it.isWhitespace() }) return null
    if (parts.size == 1) return Endpoint(host)
    val port = parts[1].toIntOrNull() ?: return null
    if (port !in 1..65535) return null
    return Endpoint(host, port)
}
