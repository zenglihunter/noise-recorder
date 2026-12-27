package com.noiserecorder.app.storage

import android.content.Context
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.AudioSourcePreference

class AppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("noise_recorder_prefs", Context.MODE_PRIVATE)

    // Light theme by default for clean consumer experience
    var darkThemeEnabled: Boolean
        get() = prefs.getBoolean("dark_theme_enabled", false)
        set(value) = prefs.edit().putBoolean("dark_theme_enabled", value).apply()

    var audioSourcePreference: AudioSourcePreference
        get() {
            val raw = prefs.getString("audio_source_pref", AudioSourcePreference.VOICE_RECOGNITION.name)
            return runCatching { AudioSourcePreference.valueOf(raw ?: "") }
                .getOrDefault(AudioSourcePreference.VOICE_RECOGNITION)
        }
        set(value) = prefs.edit().putString("audio_source_pref", value.name).apply()

    var calibrationOffsetDb: Float
        get() = prefs.getFloat("calibration_offset_db", 0f)
            .coerceIn(AudioMath.MIN_CALIBRATION, AudioMath.MAX_CALIBRATION)
        set(value) = prefs.edit()
            .putFloat("calibration_offset_db", value.coerceIn(AudioMath.MIN_CALIBRATION, AudioMath.MAX_CALIBRATION))
            .apply()

    var thresholdDbfs: Float
        get() = prefs.getFloat("threshold_dbfs", AudioMath.DEFAULT_THRESHOLD_DBFS)
            .coerceIn(AudioMath.MIN_THRESHOLD_DBFS, AudioMath.MAX_THRESHOLD_DBFS)
        set(value) = prefs.edit()
            .putFloat("threshold_dbfs", value.coerceIn(AudioMath.MIN_THRESHOLD_DBFS, AudioMath.MAX_THRESHOLD_DBFS))
            .apply()

    var monitorGain: Float
        get() = prefs.getFloat("monitor_gain", AudioMath.DEFAULT_PLAYBACK_GAIN)
            .coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN)
        set(value) = prefs.edit()
            .putFloat("monitor_gain", value.coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN))
            .apply()

    var playbackGain: Float
        get() = prefs.getFloat("playback_gain", AudioMath.DEFAULT_PLAYBACK_GAIN)
            .coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN)
        set(value) = prefs.edit()
            .putFloat("playback_gain", value.coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN))
            .apply()

    var curveWindowSeconds: Int
        get() {
            val raw = prefs.getInt("curve_window_seconds", 30)
            return if (raw == 30 || raw == 60 || raw == 120) raw else 30
        }
        set(value) {
            val safe = if (value == 30 || value == 60 || value == 120) value else 30
            prefs.edit().putInt("curve_window_seconds", safe).apply()
        }

    var noiseReductionEnabled: Boolean
        get() = prefs.getBoolean("noise_reduction_enabled", true)
        set(value) = prefs.edit().putBoolean("noise_reduction_enabled", value).apply()

    var onboardingShown: Boolean
        get() = prefs.getBoolean("onboarding_shown", false)
        set(value) = prefs.edit().putBoolean("onboarding_shown", value).apply()
}
