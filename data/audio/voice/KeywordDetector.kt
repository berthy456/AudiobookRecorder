package com.lali.audiobookrecorder.data.audio.voice

import android.content.Context
import com.google.oboe.AudioStream
import com.google.oboe.AudioStreamBuilder
import com.lali.audiobookrecorder.core.utils.MathUtils
import com.lali.audiobookrecorder.data.audio.voice.matcher.DTWMatcher
import com.lali.audiobookrecorder.data.audio.voice.matcher.TemplateMatcher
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.*
import kotlin.math.abs

class KeywordDetector(
    private val context: Context,
    private val sampleRate: Int = 16000,
    private val bufferSizeMs: Int = 2000 // Buffer de 2 secondes
) {

    // Audio processing
    private var audioStream: AudioStream? = null
    private val audioBuffer = mutableListOf<Float>()
    private var isListening = false
    private var isInitialized = false

    // Template matching
    private val templateManager = TemplateManager()
    private val audioPreprocessor = AudioPreprocessor(sampleRate)
    private val mfccExtractor = MFCCExtractor(sampleRate)
    private val templateMatcher: TemplateMatcher = DTWMatcher(threshold = 0.6f)

    // Buffers pour détection en temps réel
    private val detectionBuffer = CircularBuffer(bufferSizeMs * sampleRate / 1000)
    private val vad = VoiceActivityDetector(sampleRate)

    // Coroutines
    private val scope = CoroutineScope(Dispatchers.Default + Job())
    private var detectionJob: Job? = null

    // Events
    private val _detectionEvents = MutableSharedFlow<DetectionEvent>()
    val detectionEvents: SharedFlow<DetectionEvent> = _detectionEvents.asSharedFlow()

    private val _commandEvents = MutableSharedFlow<VoiceCommand>()
    val commandEvents: SharedFlow<VoiceCommand> = _commandEvents.asSharedFlow()

    sealed class DetectionEvent {
        data class KeywordDetected(val keyword: String, val confidence: Float) : DetectionEvent()
        data class VoiceActivity(val isActive: Boolean) : DetectionEvent()
        data class Error(val message: String) : DetectionEvent()
    }

    // Initialisation
    fun initialize() {
        if (isInitialized) return

        try {
            setupAudioStream()
            isInitialized = true
            Timber.i("KeywordDetector initialized")
        } catch (e: Exception) {
            Timber.e(e, "Failed to initialize KeywordDetector")
            scope.launch {
                _detectionEvents.emit(DetectionEvent.Error("Initialization failed: ${e.message}"))
            }
        }
    }

    private fun setupAudioStream() {
        val streamBuilder = AudioStreamBuilder()
            .setDirection(AudioStreamBuilder.Direction.INPUT)
            .setPerformanceMode(AudioStreamBuilder.PerformanceMode.LOW_LATENCY)
            .setSharingMode(AudioStreamBuilder.SharingMode.SHARED)
            .setFormat(com.google.oboe.AudioFormat.I16)
            .setChannelCount(1)
            .setSampleRate(sampleRate)
            .setCallback(object : com.google.oboe.AudioStreamCallback() {
                override fun onAudioReady(
                    stream: AudioStream,
                    audioData: Any?,
                    numFrames: Int
                ): com.google.oboe.AudioStreamCallback.DataCallbackResult {
                    if (isListening && audioData is ShortArray) {
                        processAudioFrame(audioData, numFrames)
                    }
                    return com.google.oboe.AudioStreamCallback.DataCallbackResult.Continue
                }
            })

        audioStream = streamBuilder.build()
        Timber.d("Audio stream created: ${audioStream?.channelCount} channels, $sampleRate Hz")
    }

    // Gestion des templates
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

    fun hasKeyword(keyword: String): Boolean {
        return templateManager.getTemplate(keyword) != null
    }

    // Détection
    fun startListening() {
        if (!isInitialized) {
            Timber.w("KeywordDetector not initialized")
            return
        }

        if (isListening) return

        try {
            audioStream?.requestStart()
            isListening = true

            startDetectionLoop()
            Timber.i("Started listening for keywords")
        } catch (e: Exception) {
            Timber.e(e, "Failed to start listening")
        }
    }

    fun stopListening() {
        if (!isListening) return

        isListening = false
        detectionJob?.cancel()
        detectionJob = null

        try {
            audioStream?.requestStop()
        } catch (e: Exception) {
            Timber.e(e, "Error stopping audio stream")
        }

        Timber.i("Stopped listening for keywords")
    }

    private fun processAudioFrame(audioData: ShortArray, numFrames: Int) {
        // Convertir en float et normaliser
        val floatData = FloatArray(numFrames)
        for (i in 0 until numFrames) {
            floatData[i] = audioData[i].toFloat() / Short.MAX_VALUE
        }

        // Détection d'activité vocale
        val isVoiceActive = vad.detect(floatData)
        scope.launch {
            _detectionEvents.emit(DetectionEvent.VoiceActivity(isVoiceActive))
        }

        // Ajouter au buffer circulaire pour détection
        detectionBuffer.add(floatData)

        // Si activité vocale détectée, traiter pour keyword
        if (isVoiceActive) {
            scope.launch {
                detectKeywordsInBuffer()
            }
        }
    }

    private fun startDetectionLoop() {
        detectionJob = scope.launch {
            while (isListening) {
                // Vérifier périodiquement le buffer pour les keywords
                if (vad.isVoiceActive) {
                    detectKeywordsInBuffer()
                }
                delay(100) // Vérifier toutes les 100ms
            }
        }
    }

    private suspend fun detectKeywordsInBuffer() {
        val currentBuffer = detectionBuffer.getSnapshot()
        if (currentBuffer.isEmpty()) return

        // Pour chaque template enregistré
        templateManager.getTemplate("lali")?.let { template ->
            // Extraire features du buffer
            val bufferFeatures = extractFeaturesFromBuffer(currentBuffer)
            val templateFeatures = template.mfccFeatures

            // Faire le matching
            val score = templateMatcher.match(templateFeatures, bufferFeatures)

            if (templateMatcher.isMatch(score)) {
                Timber.i("Keyword 'lali' detected with score: $score")

                // Émettre l'événement
                _detectionEvents.emit(
                    DetectionEvent.KeywordDetected("lali", score)
                )

                // Extraire le segment audio correspondant
                val keywordSegment = extractKeywordSegment(currentBuffer, template.durationMs)

                // Analyser la commande qui suit
                analyzeFollowingCommand(keywordSegment, currentBuffer)

                // Vider le buffer après détection
                detectionBuffer.clear()
            }
        }
    }

    private fun extractFeaturesFromBuffer(buffer: FloatArray): FloatArray {
        // Pré-traiter le buffer
        val preprocessed = audioPreprocessor.preprocessForKeywordDetection(
            floatArrayToPcm16(buffer), // Convertir en PCM 16-bit
            sampleRate
        )

        // Extraire MFCCs
        return mfccExtractor.extractMFCC(preprocessed)
    }

    private fun extractKeywordSegment(buffer: FloatArray, durationMs: Int): ByteArray {
        // Extraire approximativement la durée du keyword
        val samplesNeeded = durationMs * sampleRate / 1000
        val startIndex = maxOf(0, buffer.size - samplesNeeded)
        val segment = buffer.copyOfRange(startIndex, buffer.size)

        return floatArrayToPcm16(segment)
    }

    private suspend fun analyzeFollowingCommand(keywordSegment: ByteArray, buffer: FloatArray) {
        // Ici, nous analyserions le contenu qui suit "lali"
        // Pour l'instant, détection simple basée sur l'énergie

        // Exemple simple : pause si silence suit, nouveau chapitre si parole suit
        val energyAfterKeyword = calculateEnergy(buffer, buffer.size / 2)

        val commandType = when {
            energyAfterKeyword < 0.01f -> VoiceCommandType.PAUSE
            else -> {
                // Ici, nous pourrions analyser le contenu audio pour détecter
                // "nouveau chapitre", "reprends", etc.
                // Pour Phase 2, nous retournons NEW_CHAPTER par défaut
                VoiceCommandType.NEW_CHAPTER
            }
        }

        val command = VoiceCommand(
            type = commandType,
            confidence = 0.8f, // À améliorer avec vrai modèle
            timestamp = System.currentTimeMillis(),
            audioSegment = keywordSegment
        )

        _commandEvents.emit(command)
        Timber.i("Voice command detected: ${command.type}")
    }

    private fun calculateEnergy(buffer: FloatArray, startIndex: Int): Float {
        val endIndex = min(startIndex + sampleRate / 2, buffer.size) // 500ms
        var energy = 0f

        for (i in startIndex until endIndex) {
            energy += buffer[i] * buffer[i]
        }

        return energy / (endIndex - startIndex)
    }

    // Utilitaires de conversion
    private fun floatArrayToPcm16(floatArray: FloatArray): ByteArray {
        val byteBuffer = ByteBuffer.allocate(floatArray.size * 2)
        byteBuffer.order(ByteOrder.LITTLE_ENDIAN)

        for (sample in floatArray) {
            val pcmValue = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            byteBuffer.putShort(pcmValue)
        }

        return byteBuffer.array()
    }

    // Nettoyage
    fun release() {
        stopListening()
        audioStream?.close()
        isInitialized = false
        Timber.i("KeywordDetector released")
    }
}

// Buffer circulaire pour stocker l'audio récent
class CircularBuffer(private val capacity: Int) {
    private val buffer = FloatArray(capacity)
    private var writeIndex = 0
    private var isFull = false

    @Synchronized
    fun add(data: FloatArray) {
        for (sample in data) {
            buffer[writeIndex] = sample
            writeIndex = (writeIndex + 1) % capacity
            if (writeIndex == 0) isFull = true
        }
    }

    @Synchronized
    fun getSnapshot(): FloatArray {
        return if (isFull) {
            // Buffer plein, retourner les derniers échantillons
            val snapshot = FloatArray(capacity)
            val startIndex = writeIndex
            for (i in 0 until capacity) {
                snapshot[i] = buffer[(startIndex + i) % capacity]
            }
            snapshot
        } else {
            // Buffer pas encore plein
            buffer.copyOfRange(0, writeIndex)
        }
    }

    @Synchronized
    fun clear() {
        writeIndex = 0
        isFull = false
    }
}

// Détecteur d'activité vocale simple
class VoiceActivityDetector(private val sampleRate: Int) {
    var isVoiceActive = false
        private set

    private val energyThreshold = 0.01f
    private val zcrThreshold = 0.1f
    private val historySize = 5
    private val energyHistory = ArrayDeque<Float>()

    fun detect(audioFrame: FloatArray): Boolean {
        // Calculer l'énergie
        val energy = calculateEnergy(audioFrame)

        // Calculer le taux de passage par zéro
        val zcr = calculateZeroCrossingRate(audioFrame)

        // Mettre à jour l'historique
        energyHistory.addLast(energy)
        if (energyHistory.size > historySize) {
            energyHistory.removeFirst()
        }

        // Moyenne mobile de l'énergie
        val avgEnergy = energyHistory.average().toFloat()

        // Détection VAD basique
        val wasActive = isVoiceActive
        isVoiceActive = energy > energyThreshold * 2 ||
                (avgEnergy > energyThreshold && zcr < zcrThreshold)

        // Délai d'extinction pour éviter coupures brusques
        if (wasActive && !isVoiceActive && energy > energyThreshold / 2) {
            isVoiceActive = true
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
}