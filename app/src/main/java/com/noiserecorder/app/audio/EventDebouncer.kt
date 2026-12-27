package com.noiserecorder.app.audio

import com.noiserecorder.app.model.NoiseEvent
import java.util.UUID

/**
 * Debounces threshold-crossing noise events so a single footstep cluster inside
 * [debounceWindowMs] merges into one event stamped at its loudest peak.
 * Always compares strictly in dBFS regardless of display mode.
 */
class EventDebouncer(
    private val debounceWindowMs: Long = 2000L
) {
    private val _events = mutableListOf<NoiseEvent>()
    private var lastTriggerStartEpochMs: Long = -1L

    @Synchronized
    fun onSamplePeak(
        offsetMs: Long,
        epochMs: Long,
        peakDbfs: Float,
        thresholdDbfs: Float,
        label: String = "脚步/噪音"
    ): Boolean {
        if (peakDbfs < thresholdDbfs) return false

        val last = _events.lastOrNull()
        if (last != null && lastTriggerStartEpochMs >= 0L && (epochMs - lastTriggerStartEpochMs) < debounceWindowMs) {
            // Merge into existing event cluster, preserving the loudest peak and its timestamp.
            if (peakDbfs > last.peakDbfs) {
                _events[_events.lastIndex] = last.copy(
                    offsetMs = offsetMs,
                    epochMs = epochMs,
                    peakDbfs = peakDbfs
                )
                return true
            }
            return false
        }

        lastTriggerStartEpochMs = epochMs
        _events.add(
            NoiseEvent(
                id = UUID.randomUUID().toString(),
                offsetMs = offsetMs,
                epochMs = epochMs,
                peakDbfs = peakDbfs,
                label = label
            )
        )
        return true
    }

    @Synchronized
    fun snapshot(): List<NoiseEvent> = _events.toList()

    @Synchronized
    fun clear() {
        _events.clear()
        lastTriggerStartEpochMs = -1L
    }
}
