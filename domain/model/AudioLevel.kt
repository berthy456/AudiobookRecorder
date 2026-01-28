package com.lali.audiobookrecorder.domain.model

data class AudioLevel(
    val rms: Float,          // Root Mean Square (amplitude moyenne)
    val peak: Float,         // Pic d'amplitude
    val decibels: Float      // Niveau en dB
) {
    companion object {
        const val MIN_DB = -80f
        const val MAX_DB = 0f
    }
}