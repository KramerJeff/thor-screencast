package com.thorcast.sender

import android.content.Context
import com.thorcast.protocol.Resolution
import com.thorcast.protocol.StreamSettings
import com.thorcast.protocol.validated

object SenderPrefs {
    private const val FILE = "sender"
    private const val KEY_RESOLUTION = "resolution"
    private const val KEY_BITRATE = "bitrate"
    private const val KEY_AUDIO = "audio"

    fun load(context: Context): StreamSettings {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val defaults = StreamSettings()
        val resolution = Resolution.entries.firstOrNull { it.name == prefs.getString(KEY_RESOLUTION, null) }
            ?: defaults.resolution
        return StreamSettings(
            resolution = resolution,
            bitrateMbps = prefs.getInt(KEY_BITRATE, defaults.bitrateMbps),
            audioEnabled = prefs.getBoolean(KEY_AUDIO, defaults.audioEnabled),
        ).validated()
    }

    fun save(context: Context, settings: StreamSettings) {
        val valid = settings.validated()
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_RESOLUTION, valid.resolution.name)
            .putInt(KEY_BITRATE, valid.bitrateMbps)
            .putBoolean(KEY_AUDIO, valid.audioEnabled)
            .apply()
    }
}
