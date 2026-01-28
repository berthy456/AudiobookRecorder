package com.lali.audiobookrecorder.domain.model

import java.util.*

enum class VoiceCommandType {
    NEW_CHAPTER,        // "nouveau chapitre [titre]"
    RESUME_PHRASE,      // "on reprends à la phrase" (post-traitement)
    PAUSE,              // "pause"
    START_RECORDING,    // "démarrer l'enregistrement"
    ADD_NOTE,           // "note"
    LONG_SILENCE,       // "gros blanc"
    UNKNOWN             // Commande non reconnue
}

data class VoiceCommand(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val type: VoiceCommandType,
    val audioSegment: AudioSegment? = null,  // Segment extrait [-5s, +5s]
    val parameters: Map<String, String> = emptyMap(), // "title" → "Introduction 1"
    val confidence: Float = 1.0f,
    val processed: Boolean = false,
    val rawText: String? = null,            // Texte STT brut
    val keywordTimestamp: Long = 0L         // Moment où "lali" a été détecté
) {
    companion object {
        fun unknown(audioSegment: AudioSegment? = null): VoiceCommand {
            return VoiceCommand(
                type = VoiceCommandType.UNKNOWN,
                audioSegment = audioSegment,
                confidence = 0.0f
            )
        }
    }
}

data class CommandMetadata(
    val chapterId: String? = null,
    val markerId: String? = null,
    val actionPerformed: Boolean = false,
    val errorMessage: String? = null,
    val processingTimeMs: Long = 0
)