package com.thorcast.protocol

import kotlin.math.roundToInt

enum class Resolution(val shortSide: Int) {
    P1080(1080),
    P720(720)
}

data class StreamSettings(
    val resolution: Resolution = Resolution.P1080,
    val bitrateMbps: Int = 12,
    val fps: Int = 60,
    val audioEnabled: Boolean = true
)

fun StreamSettings.validated(): StreamSettings = copy(bitrateMbps = bitrateMbps.coerceIn(4, 20))

data class VideoSize(val width: Int, val height: Int)

fun encodeSize(displayWidth: Int, displayHeight: Int, resolution: Resolution): VideoSize {
    val displayShort = minOf(displayWidth, displayHeight)
    val displayLong = maxOf(displayWidth, displayHeight)
    val target = minOf(resolution.shortSide, displayShort)
    val long = (displayLong.toDouble() * target / displayShort).roundToInt()
    val shortEven = target and 1.inv()
    val longEven = long and 1.inv()
    return if (displayWidth >= displayHeight) VideoSize(longEven, shortEven) else VideoSize(shortEven, longEven)
}
