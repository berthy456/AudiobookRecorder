package com.lali.audiobookrecorder.data.audio.recorder

import android.content.Context
import com.lali.audiobookrecorder.data.audio.voice.KeywordDetector
import com.lali.audiobookrecorder.data.audio.voice.matcher.DTWMatcher
import com.lali.audiobookrecorder.data.audio.voice.preprocessor.AudioPreprocessor
import com.lali.audiobookrecorder.data.audio.voice.preprocessor.MFCCExtractor
import com.lali.audiobookrecorder.domain.model.VoiceCommand
import com.lali.audiobookrecorder.domain.model.VoiceCommandType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.*
import kotlin.math.abs

/**
 * Détecteur de mots-clés optimisé pour l'HybridAudioRecorder
 * Utilise le buffer secondaire pour une extraction précise
 */

class HybridKeywordDetector(
    private val context: Context,
    private val hybridRecorder: HybridAudioRecorder,
    private val sampleRate: Int = 16000
) {

    // Template management
    private val templateManager = com.lali.audiobookrecorder.data.audio.voice.TemplateManager()
    private val audioPreprocessor = AudioPreprocessor(sampleRate)
    private val mfccExtractor = MFCCExtractor(sampleRate)
    private val templateMatcher = DTWMatcher(threshold = 0.65f)

    // Processing
    private val processingScope = CoroutineScope(Dispatchers.Default + Job())
    private var processingJob: Job? = null
    private var isActive = false

    // Buffers pour analyse en temps réel
    private val analysisBuffer = RealTimeAnalysisBuffer(sampleRate)
    private val vad = EnhancedVoiceActivityDetector(sampleRate)

    // Events
    private val _detectionEvents = MutableSharedFlow<DetectionEvent>()
    val detectionEvents: SharedFlow<DetectionEvent> = _detectionEvents.asSharedFlow()

    private val _commandEvents = MutableSharedFlow<VoiceCommand>()
    val commandEvents: SharedFlow<VoiceCommand> = _commandEvents.asSharedFlow()

    sealed class DetectionEvent {
        data class KeywordDetected(
            val keyword: String,
            val confidence: Float,
            val timestamp: Long,
            val audioSegment: AudioSegment? = null
        ) : DetectionEvent()

        data class CommandExtracted(
            val command: VoiceCommandType,
            val audioSegment: AudioSegment
        ) : DetectionEvent()

        data class Error(val message: String) : DetectionEvent()
    }

    fun registerKeyword(
        keyword: String,
        templateAudio: ByteArray,
        sampleRate: Int
    ): Boolean {
        val template = templateManager.createTemplate(keyword, "default", templateAudio, sampleRate)

        if (!templateManager.validateTemplateQuality(template)) {
            Timber.w("Template quality too low for keyword: $keyword")
            return false
        }

        templateManager.addTemplate(template)
        Timber.i("Keyword registered: $keyword")
        return true
    }

    fun startDetection() {
        if (isActive) return

        isActive = true
        processingJob = processingScope.launch {
            detectionLoop()
        }

        Timber.i("HybridKeywordDetector started")
    }

    fun stopDetection() {
        isActive = false
        processingJob?.cancel()
        processingJob = null

        Timber.i("HybridKeywordDetector stopped")
    }

    private suspend fun detectionLoop() {
        while (isActive) {
            try {
                // Analyser le buffer d'analyse
                if (analysisBuffer.hasEnoughData()) {
                    val audioChunk = analysisBuffer.getLatestChunk(1000) // Dernière seconde

                    // Vérifier l'activité vocale
                    val isVoiceActive = vad.detect(audioChunk)

                    if (isVoiceActive) {
                        // Vérifier la présence du mot-clé
                        checkForKeyword(audioChunk)
                    }
                }

                delay(50) // Vérifier toutes les 50ms

            } catch (e: Exception) {
                Timber.e(e, "Error in detection loop")
                _detectionEvents.emit(DetectionEvent.Error("Detection error: ${e.message}"))
                delay(1000) // Pause en cas d'erreur
            }
        }
    }

    /**
     * Injecte des données audio pour analyse (appelé par HybridAudioRecorder)
     */
    fun processAudioChunk(data: ShortArray, timestamp: Long) {
        if (!isActive) return

        // Convertir en float pour analyse
        val floatData = FloatArray(data.size)
        for (i in data.indices) {
            floatData[i] = data[i].toFloat() / Short.MAX_VALUE
        }

        // Ajouter au buffer d'analyse
        analysisBuffer.add(floatData, timestamp)
    }


    private suspend fun checkForKeyword(audioChunk: FloatArray) {
        val template = templateManager.getTemplate("lali") ?: return

        // Extraire features et matcher
        val chunkFeatures = extractFeaturesFromAudio(audioChunk)
        val templateFeatures = template.mfccFeatures
        val score = templateMatcher.match(templateFeatures, chunkFeatures)

        if (templateMatcher.isMatch(score)) {
            val detectionTime = System.currentTimeMillis()
            Timber.i("Keyword 'lali' detected with score: $score at $detectionTime")

            // Émettre l'événement
            _detectionEvents.emit(
                DetectionEvent.KeywordDetected(
                    keyword = "lali",
                    confidence = score,
                    timestamp = detectionTime
                )
            )

            // Appeler le recorder pour extraire et traiter le segment
            hybridRecorder.onKeywordDetected(detectionTime)

            // Réinitialiser le buffer d'analyse
            analysisBuffer.clear()
        }
    }

    private suspend fun analyzeCommand(audioSegment: AudioSegment, keywordTime: Long) {
        // Ici, nous analyserions le segment audio pour déterminer la commande
        // Pour l'instant, logique simple basée sur l'énergie

        val commandType = analyzeAudioForCommand(audioSegment, keywordTime)

        val command = VoiceCommand(
            type = commandType,
            confidence = 0.8f, // À améliorer
            timestamp = keywordTime,
            audioSegment = audioSegment.audioData
        )

        _commandEvents.emit(command)
        _detectionEvents.emit(
            DetectionEvent.CommandExtracted(commandType, audioSegment)
        )

        Timber.i("Command analyzed: $commandType")
    }

    private fun analyzeAudioForCommand(segment: AudioSegment, keywordTime: Long): VoiceCommandType {
        // Diviser le segment en parties (avant/après "lali")
        val segmentStart = segment.startTimestamp
        val segmentEnd = segment.endTimestamp
        val keywordPosition = keywordTime - segmentStart

        // Analyser la partie après le keyword
        val audioData = segment.audioData
        val bytesPerMs = segment.sampleRate * segment.channelCount * 2 / 1000

        // Extraire la partie après le keyword (5 secondes)
        val afterKeywordStart = (keywordPosition * bytesPerMs).toInt()
        val afterKeywordEnd = minOf(
            audioData.size,
            afterKeywordStart + (5000 * bytesPerMs).toInt()
        )

        if (afterKeywordStart >= audioData.size) {
            return VoiceCommandType.UNKNOWN
        }

        val afterKeywordAudio = audioData.copyOfRange(
            afterKeywordStart,
            minOf(afterKeywordEnd, audioData.size)
        )

        // Analyser l'énergie
        val energy = calculateEnergy(afterKeywordAudio)

        return when {
            energy < 0.001 -> VoiceCommandType.PAUSE
            energy > 0.1 -> {
                // Ici, nous pourrions utiliser un classifieur pour reconnaître
                // "nouveau chapitre", "reprends", etc.
                // Pour l'instant, retournons NEW_CHAPTER par défaut
                VoiceCommandType.NEW_CHAPTER
            }
            else -> VoiceCommandType.UNKNOWN
        }
    }

    private fun calculateEnergy(audioData: ByteArray): Float {
        val buffer = java.nio.ByteBuffer.wrap(audioData)
        buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN)

        var energy = 0f
        var sampleCount = 0

        while (buffer.hasRemaining() && buffer.remaining() >= 2) {
            val sample = buffer.short.toFloat() / Short.MAX_VALUE
            energy += sample * sample
            sampleCount++
        }

        return if (sampleCount > 0) energy / sampleCount else 0f
    }

    private fun extractFeaturesFromAudio(audio: FloatArray): FloatArray {
        // Convertir en PCM 16-bit pour le préprocesseur
        val pcmData = floatArrayToPcm16(audio)

        // Pré-traiter
        val preprocessed = audioPreprocessor.preprocessForKeywordDetection(
            pcmData,
            sampleRate
        )

        // Extraire MFCCs
        return mfccExtractor.extractMFCC(preprocessed)
    }

    private fun floatArrayToPcm16(floatArray: FloatArray): ByteArray {
        val byteBuffer = java.nio.ByteBuffer.allocate(floatArray.size * 2)
        byteBuffer.order(java.nio.ByteOrder.LITTLE_ENDIAN)

        for (sample in floatArray) {
            val pcmValue = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            byteBuffer.putShort(pcmValue)
        }

        return byteBuffer.array()
    }

    fun release() {
        stopDetection()
        analysisBuffer.clear()
        Timber.i("HybridKeywordDetector released")
    }
}

/**
 * Buffer d'analyse en temps réel
 */
class RealTimeAnalysisBuffer(private val sampleRate: Int) {
    private val buffer = mutableListOf<Float>()
    private val timestamps = mutableListOf<Long>()
    private val maxSamples = sampleRate * 5 // 5 secondes

    @Synchronized
    fun add(data: FloatArray, timestamp: Long) {
        buffer.addAll(data.toList())
        repeat(data.size) { timestamps.add(timestamp) }

        // Maintenir la taille du buffer
        while (buffer.size > maxSamples) {
            buffer.removeAt(0)
            timestamps.removeAt(0)
        }
    }

    @Synchronized
    fun getLatestChunk(durationMs: Long): FloatArray {
        val samplesNeeded = (durationMs * sampleRate / 1000).toInt()
        val startIndex = maxOf(0, buffer.size - samplesNeeded)

        return buffer.subList(startIndex, buffer.size).toFloatArray()
    }

    @Synchronized
    fun hasEnoughData(): Boolean {
        return buffer.size >= sampleRate / 10 // Au moins 100ms de données
    }

    @Synchronized
    fun clear() {
        buffer.clear()
        timestamps.clear()
    }

    @Synchronized
    fun getSize(): Int = buffer.size
}

/**
 * Détecteur d'activité vocale amélioré
 */
class EnhancedVoiceActivityDetector(private val sampleRate: Int) {
    private val energyHistory = ArrayDeque<Float>()
    private val zcrHistory = ArrayDeque<Float>()
    private val historySize = 10

    var isVoiceActive = false
        private set

    fun detect(audioFrame: FloatArray): Boolean {
        // Calculer les caractéristiques
        val energy = calculateEnergy(audioFrame)
        val zcr = calculateZeroCrossingRate(audioFrame)
        val spectralFlux = calculateSpectralFlux(audioFrame)

        // Mettre à jour l'historique
        energyHistory.addLast(energy)
        zcrHistory.addLast(zcr)

        if (energyHistory.size > historySize) {
            energyHistory.removeFirst()
            zcrHistory.removeFirst()
        }

        // Moyennes mobiles
        val avgEnergy = energyHistory.average().toFloat()
        val avgZcr = zcrHistory.average().toFloat()

        // Seuils adaptatifs
        val energyThreshold = maxOf(avgEnergy * 2, 0.001f)
        val zcrThreshold = avgZcr * 1.5f

        // Détection VAD
        val newIsVoiceActive = energy > energyThreshold &&
                zcr < zcrThreshold &&
                spectralFlux > 0.05f

        // Appliquer un filtre pour éviter les bascules rapides
        if (newIsVoiceActive && !isVoiceActive) {
            // Activation immédiate
            isVoiceActive = true
        } else if (!newIsVoiceActive && isVoiceActive) {
            // Désactivation avec délai (évite les coupures brusques)
            // Pour l'instant, désactivation immédiate
            isVoiceActive = false
        }

        return isVoiceActive
    }

    private fun calculateEnergy(frame: FloatArray): Float {
        var sum = 0f
        for (sample in frame) {
            sum += sample * sample
        }
        return sum / frame.size
    }

    private fun calculateZeroCrossingRate(frame: FloatArray): Float {
        var crossings = 0
        for (i in 1 until frame.size) {
            if (frame[i - 1] * frame[i] < 0) {
                crossings++
            }
        }
        return crossings.toFloat() / frame.size
    }

    private fun calculateSpectralFlux(frame: FloatArray): Float {
        // Implémentation simplifiée du flux spectral
        val fft = simpleFFT(frame)
        var flux = 0f

        for (i in 1 until fft.size / 2) {
            val diff = abs(fft[i] - fft[i - 1])
            flux += diff
        }

        return flux / (fft.size / 2)
    }

    private fun simpleFFT(frame: FloatArray): FloatArray {
        // Implémentation très simple - pour production, utiliser une lib optimisée
        return frame.map { abs(it) }.toFloatArray()
    }
}