package com.thorcast.protocol

import java.util.Locale
import kotlin.math.ceil

class LatencyStats(private val label: String) {
    private val lock = Any()
    private var samples = ArrayList<Double>()

    fun record(valueMs: Double) {
        synchronized(lock) { samples.add(valueMs) }
    }

    fun drain(): String? {
        val taken = synchronized(lock) {
            if (samples.isEmpty()) return null
            val current = samples
            samples = ArrayList()
            current
        }
        taken.sort()
        return "$label n=${taken.size} p50=${fmt(rank(taken, 0.50))} p95=${fmt(rank(taken, 0.95))} max=${fmt(taken.last())}"
    }

    private fun rank(sorted: List<Double>, p: Double): Double {
        val index = ceil(p * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[index - 1]
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.1f", v)
}
