package com.noiserecorder.app.storage

import android.content.Context
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.DbDisplayMode

class AppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("noise_recorder_prefs", Context.MODE_PRIVATE)

    var dbDisplayMode: DbDisplayMode
        get() {
            val raw = prefs.getString("db_display_mode", DbDisplayMode.NEGATIVE_DBFS.name)
            return runCatching { DbDisplayMode.valueOf(raw ?: "") }.getOrDefault(DbDisplayMode.NEGATIVE_DBFS)
        }
        set(value) = prefs.edit().putString("db_display_mode", value.name).apply()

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
        get() = prefs.getFloat("monitor_gain", 1f)
            .coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN)
        set(value) = prefs.edit()
            .putFloat("monitor_gain", value.coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN))
            .apply()

    var playbackGain: Float
        get() = prefs.getFloat("playback_gain", 1f)
            .coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN)
        set(value) = prefs.edit()
            .putFloat("playback_gain", value.coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN))
            .apply()

    var onboardingShown: Boolean
        get() = prefs.getBoolean("onboarding_shown", false)
        set(value) = prefs.edit().putBoolean("onboarding_shown", value).apply()
}
