package com.lali.audiobookrecorder.features.voice

import android.content.Context
import com.lali.audiobookrecorder.data.audio.voice.KeywordDetector
import com.lali.audiobookrecorder.domain.model.VoiceCommand
import com.lali.audiobookrecorder.domain.model.VoiceCommandType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VoiceCommandListener @Inject constructor(
    private val context: Context
) {

    private val detector = KeywordDetector(context)
    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private var isActive = false

    // Callbacks
    var onKeywordDetected: ((String, Float) -> Unit)? = null
    var onVoiceCommand: ((VoiceCommand) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    fun initialize() {
        detector.initialize()

        scope.launch {
            detector.detectionEvents.collectLatest { event ->
                when (event) {
                    is KeywordDetector.DetectionEvent.KeywordDetected -> {
                        Timber.i("Keyword detected: ${event.keyword} (${event.confidence})")
                        onKeywordDetected?.invoke(event.keyword, event.confidence)
                        // Ici, nous pourrions déclencher une reconnaissance de commande
                        // ou un mode d'écoute spécial pour les commandes
                    }
                    is KeywordDetector.DetectionEvent.VoiceActivity -> {
                        // Gérer l'activité vocale si nécessaire
                    }
                    is KeywordDetector.DetectionEvent.Error -> {
                        Timber.e("Detection error: ${event.message}")
                        onError?.invoke(event.message)
                    }
                }
            }
        }

        scope.launch {
            detector.commandEvents.collectLatest { command ->
                Timber.i("Voice command received: ${command.type}")
                onVoiceCommand?.invoke(command)
                processCommand(command)
            }
        }
    }

    fun registerKeywordTemplate(
        keyword: String,
        audioData: ByteArray,
        sampleRate: Int
    ): Boolean {
        return detector.registerKeyword(keyword, audioData, sampleRate)
    }

    fun startListening() {
        if (!isActive) {
            detector.startListening()
            isActive = true
            Timber.i("Voice command listener started")
        }
    }

    fun stopListening() {
        if (isActive) {
            detector.stopListening()
            isActive = false
            Timber.i("Voice command listener stopped")
        }
    }

    private fun processCommand(command: VoiceCommand) {
        when (command.type) {
            VoiceCommandType.PAUSE -> {
                // Envoyer commande de pause au RecordingService
                Timber.i("Processing PAUSE command")
            }
            VoiceCommandType.NEW_CHAPTER -> {
                // Créer un nouveau chapitre
                Timber.i("Processing NEW_CHAPTER command")
            }
            VoiceCommandType.RESUME -> {
                // Reprendre l'enregistrement
                Timber.i("Processing RESUME command")
            }
            VoiceCommandType.CUT_LAST_PHRASE -> {
                // Couper la dernière phrase
                Timber.i("Processing CUT_LAST_PHRASE command")
            }
            else -> {
                Timber.w("Unknown command type: ${command.type}")
            }
        }
    }

    fun release() {
        stopListening()
        detector.release()
        Timber.i("VoiceCommandListener released")
    }
}