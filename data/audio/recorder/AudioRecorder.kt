package com.lali.audiobookrecorder.data.audio.recorder

import com.lali.audiobookrecorder.domain.model.AudioLevel

interface AudioRecorder {
    fun start(filePath: String)
    fun pause()
    fun resume()
    fun stop()
    fun getAudioLevel(): AudioLevel
    val isRecording: Boolean
    val isPaused: Boolean
    val currentFilePath: String?
    val durationMs: Long
}