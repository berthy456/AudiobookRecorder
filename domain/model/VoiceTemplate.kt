package com.lali.audiobookrecorder.domain.model

data class VoiceTemplate(
    val id: String,
    val keyword: String, // "lali"
    val userId: String,
    val audioData: ByteArray, // PCM 16-bit 16kHz
    val sampleRate: Int,
    val durationMs: Int,
    val mfccFeatures: FloatArray, // Features extraites pour matching rapide
    val createdAt: Long,
    val version: Int = 1
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as VoiceTemplate

        if (id != other.id) return false
        if (keyword != other.keyword) return false
        if (userId != other.userId) return false
        if (!audioData.contentEquals(other.audioData)) return false
        if (sampleRate != other.sampleRate) return false
        if (durationMs != other.durationMs) return false
        if (!mfccFeatures.contentEquals(other.mfccFeatures)) return false
        if (createdAt != other.createdAt) return false
        return version == other.version
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + keyword.hashCode()
        result = 31 * result + userId.hashCode()
        result = 31 * result + audioData.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + durationMs
        result = 31 * result + mfccFeatures.contentHashCode()
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + version
        return result
    }
}

data class TemplateRecordingSession(
    val id: String,
    val keyword: String,
    val recordings: List<ByteArray>, // 3-5 enregistrements pour robustesse
    val isComplete: Boolean = false
)