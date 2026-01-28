package com.lali.audiobookrecorder.data.audio.recorder

import android.content.Context
import com.google.oboe.AudioStream
import com.google.oboe.AudioStreamBuilder
import com.lali.audiobookrecorder.core.utils.MathUtils
import com.lali.audiobookrecorder.domain.model.AudioLevel
import com.lali.audiobookrecorder.domain.model.VoiceCommand
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

import com.lali.audiobookrecorder.domain.service.VoiceCommandService
import javax.inject.Inject

/**
 * Enregistreur audio hybride avec double buffer :
 * 1. Buffer principal : écrit directement dans fichier WAV
 * 2. Buffer secondaire : 10 dernières secondes en mémoire pour analyse vocale
 */


class HybridAudioRecorder @Inject constructor(
    private val context: Context,
    private val voiceCommandService: VoiceCommandService, // ← INJECTION
    private val sampleRate: Int = 16000,
    private val channelCount: Int = 1,
    private val audioFormat: Int = android.media.AudioFormat.ENCODING_PCM_16BIT
) : AudioRecorder {

    // Ajouter une propriété pour le callback
    var onKeywordDetected: ((Long) -> Unit)? = null

    // Configuration des buffers
    companion object {
        const val SECONDARY_BUFFER_DURATION_MS = 15_000L // 15 secondes
        const val COMMAND_EXTRACTION_DURATION_MS = 10_000L // 10 secondes (5s avant + 5s après)
        private const val WAV_HEADER_SIZE = 44
    }

    // État
    private var audioStream: AudioStream? = null
    private var wavFile: File? = null
    private var fileOutputStream: FileOutputStream? = null
    private var _currentFilePath: String? = null
    private val isRecordingFlag = AtomicBoolean(false)
    private val isPausedFlag = AtomicBoolean(false)
    private val startTime = AtomicLong(0)
    private val pausedTime = AtomicLong(0)
    private val totalPausedDuration = AtomicLong(0)

    // Buffers
    private lateinit var primaryBuffer: FileCircularBuffer
    private lateinit var secondaryBuffer: MemoryCircularBuffer

    // Audio processing
    private var rmsAccumulator = 0.0
    private var sampleCount = 0
    private var peakValue = 0.0f
    private val bufferSize = sampleRate / 10 // 100ms buffer

    // Flows
    private val _audioLevel = MutableStateFlow(AudioLevel(0f, 0f, AudioLevel.MIN_DB))
    val audioLevel: StateFlow<AudioLevel> = _audioLevel

    // Événements
    private val _bufferState = MutableStateFlow(BufferState.IDLE)
    val bufferState: StateFlow<BufferState> = _bufferState

    // Statistics
    private val stats = RecorderStats()

    enum class BufferState {
        IDLE,
        RECORDING,
        PAUSED,
        EXTRACTING_COMMAND,
        ERROR
    }

    data class RecorderStats(
        var totalSamplesRecorded: Long = 0,
        var secondaryBufferOverflows: Int = 0,
        var extractionCount: Int = 0,
        var audioLossCount: Int = 0
    )

    override fun start(filePath: String) {
        if (isRecordingFlag.get()) {
            Timber.w("Already recording")
            return
        }

        try {
            // Initialiser les buffers
            initializeBuffers()

            // Configurer le fichier WAV
            _currentFilePath = filePath
            wavFile = File(filePath)
            wavFile?.parentFile?.mkdirs()

            fileOutputStream = FileOutputStream(wavFile)
            writeWavHeader(fileOutputStream!!, sampleRate, channelCount, audioFormat)

            // Configurer le stream audio Oboe
            setupAudioStream()

            // Démarrer l'enregistrement
            audioStream?.requestStart()

            // Mettre à jour l'état
            isRecordingFlag.set(true)
            isPausedFlag.set(false)
            startTime.set(System.currentTimeMillis())
            totalPausedDuration.set(0)
            resetAudioLevel()

            _bufferState.value = BufferState.RECORDING
            Timber.i("HybridAudioRecorder started: $filePath")
            Timber.i("Secondary buffer: ${secondaryBuffer.capacityMs}ms capacity")

        } catch (e: Exception) {
            Timber.e(e, "Failed to start recording")
            cleanup()
            _bufferState.value = BufferState.ERROR
            throw e
        }
    }

    private fun initializeBuffers() {
        // Calculer la taille du buffer secondaire (10 secondes)
        val secondaryBufferSamples = (SECONDARY_BUFFER_DURATION_MS * sampleRate / 1000).toInt()

        primaryBuffer = FileCircularBuffer(sampleRate, channelCount)
        secondaryBuffer = MemoryCircularBuffer(
            capacitySamples = secondaryBufferSamples,
            sampleRate = sampleRate,
            channelCount = channelCount
        )

        Timber.d("Buffers initialized: secondary=$secondaryBufferSamples samples")
    }

    private fun setupAudioStream() {
        val streamBuilder = AudioStreamBuilder()
            .setDirection(AudioStreamBuilder.Direction.INPUT)
            .setPerformanceMode(AudioStreamBuilder.PerformanceMode.LOW_LATENCY)
            .setSharingMode(AudioStreamBuilder.SharingMode.SHARED)
            .setFormat(com.google.oboe.AudioFormat.I16)
            .setChannelCount(channelCount)
            .setSampleRate(sampleRate)
            .setCallback(object : com.google.oboe.AudioStreamCallback() {
                override fun onAudioReady(
                    stream: AudioStream,
                    audioData: Any?,
                    numFrames: Int
                ): com.google.oboe.AudioStreamCallback.DataCallbackResult {

                    if (isRecordingFlag.get() && !isPausedFlag.get() && audioData is ShortArray) {
                        processAudioData(audioData, numFrames)
                    }

                    return com.google.oboe.AudioStreamCallback.DataCallbackResult.Continue
                }

                override fun onErrorBeforeClose(
                    stream: AudioStream,
                    error: com.google.oboe.AudioStreamError?
                ) {
                    Timber.e("Audio stream error: $error")
                    _bufferState.value = BufferState.ERROR
                }
            })

        audioStream = streamBuilder.build()
    }

    private fun processAudioData(data: ShortArray, numFrames: Int) {
        val timestamp = System.currentTimeMillis()

        try {
            // 1. Écrire dans le buffer principal (fichier)
            writeToPrimaryBuffer(data, numFrames, timestamp)

            // 2. Ajouter au buffer secondaire (mémoire)
            writeToSecondaryBuffer(data, numFrames, timestamp)

            // 3. Calculer les niveaux audio
            updateAudioLevels(data, numFrames)

            // 4. Mettre à jour les statistiques
            stats.totalSamplesRecorded += numFrames

        } catch (e: Exception) {
            Timber.e(e, "Error processing audio data")
            stats.audioLossCount++
        }
    }

    private fun writeToPrimaryBuffer(data: ShortArray, numFrames: Int, timestamp: Long) {
        if (isPausedFlag.get()) return

        try {
            // Convertir en bytes PCM 16-bit
            val byteData = shortArrayToByteArray(data, numFrames)

            // Écrire dans le fichier
            fileOutputStream?.write(byteData)

            // Mettre à jour le buffer circulaire fichier
            primaryBuffer.add(byteData, timestamp)

        } catch (e: Exception) {
            Timber.e(e, "Error writing to primary buffer")
            throw e
        }
    }

    private fun writeToSecondaryBuffer(data: ShortArray, numFrames: Int, timestamp: Long) {
        try {
            // Convertir en bytes pour le buffer mémoire
            val byteData = shortArrayToByteArray(data, numFrames)

            // Ajouter au buffer secondaire
            val success = secondaryBuffer.add(byteData, timestamp)

            if (!success) {
                stats.secondaryBufferOverflows++
                Timber.w("Secondary buffer overflow - data lost")
            }

        } catch (e: Exception) {
            Timber.e(e, "Error writing to secondary buffer")
        }
    }

    /**
     * Extrait un segment audio autour d'un timestamp pour analyse de commande vocale
     * @param triggerTimestamp Moment où "lali" a été détecté
     * @return Segment audio PCM 16-bit (5s avant + 5s après) ou null si indisponible
     */
    fun extractCommandAudio(triggerTimestamp: Long): AudioSegment? {
        if (!isRecordingFlag.get()) {
            Timber.w("Cannot extract audio - not recording")
            return null
        }

        try {
            _bufferState.value = BufferState.EXTRACTING_COMMAND

            Timber.d("Extracting command audio at $triggerTimestamp")

            // Calculer la fenêtre d'extraction (5s avant, 5s après)
            val startTime = triggerTimestamp - 5000 // 5 secondes avant
            val endTime = triggerTimestamp + 5000    // 5 secondes après

            // Extraire du buffer secondaire
            val extractedData = secondaryBuffer.extractTimeWindow(startTime, endTime)

            if (extractedData != null) {
                stats.extractionCount++

                val segment = AudioSegment(
                    audioData = extractedData,
                    startTimestamp = startTime,
                    endTimestamp = endTime,
                    sampleRate = sampleRate,
                    channelCount = channelCount,
                    format = audioFormat
                )

                Timber.i("Command audio extracted: ${extractedData.size} bytes")
                return segment

            } else {
                Timber.w("Could not extract audio for time window: $startTime-$endTime")
                return null
            }

        } catch (e: Exception) {
            Timber.e(e, "Error extracting command audio")
            return null
        } finally {
            _bufferState.value = if (isPausedFlag.get()) BufferState.PAUSED else BufferState.RECORDING
        }
    }

    /**
     * Extrait un segment du buffer principal (fichier) pour montage
     */
    fun extractFromPrimaryBuffer(startTimeMs: Long, endTimeMs: Long): ByteArray? {
        return primaryBuffer.extractTimeWindow(startTimeMs, endTimeMs)
    }

    override fun pause() {
        if (!isRecordingFlag.get() || isPausedFlag.get()) {
            return
        }

        isPausedFlag.set(true)
        pausedTime.set(System.currentTimeMillis())
        _bufferState.value = BufferState.PAUSED

        Timber.i("Recording paused - buffers maintained in memory")
    }

    override fun resume() {
        if (!isRecordingFlag.get() || !isPausedFlag.get()) {
            return
        }

        isPausedFlag.set(false)
        totalPausedDuration.addAndGet(System.currentTimeMillis() - pausedTime.get())
        _bufferState.value = BufferState.RECORDING

        Timber.i("Recording resumed")
    }

    override fun stop() {
        if (!isRecordingFlag.get()) {
            return
        }

        try {
            // Arrêter le stream audio
            audioStream?.requestStop()

            // Finaliser le fichier WAV
            fileOutputStream?.let { fos ->
                val fileSize = wavFile?.length() ?: 0
                updateWavHeader(fos, fileSize)
                fos.close()
            }

            // Nettoyer
            cleanup()

            Timber.i("Recording stopped. Duration: ${durationMs}ms")
            Timber.i("Stats: $stats")

        } catch (e: Exception) {
            Timber.e(e, "Error stopping recording")
        } finally {
            isRecordingFlag.set(false)
            _bufferState.value = BufferState.IDLE
        }
    }

    private fun updateAudioLevels(data: ShortArray, numFrames: Int) {
        var sum = 0.0
        var currentPeak = 0.0f

        for (i in 0 until numFrames) {
            val sample = data[i].toFloat() / Short.MAX_VALUE
            sum += sample * sample
            currentPeak = maxOf(currentPeak, abs(sample))
        }

        rmsAccumulator += sum
        sampleCount += numFrames
        peakValue = maxOf(peakValue, currentPeak)

        // Mettre à jour toutes les 100ms
        if (sampleCount >= bufferSize) {
            val rms = sqrt(rmsAccumulator / sampleCount).toFloat()
            val db = if (rms > 0) {
                20 * log10(rms.toDouble()).toFloat()
            } else {
                AudioLevel.MIN_DB
            }.coerceIn(AudioLevel.MIN_DB, AudioLevel.MAX_DB)

            _audioLevel.value = AudioLevel(
                rms = rms,
                peak = peakValue,
                decibels = db
            )

            // Réinitialiser pour le prochain calcul
            rmsAccumulator = 0.0
            sampleCount = 0
            peakValue = 0f
        }
    }

    private fun resetAudioLevel() {
        rmsAccumulator = 0.0
        sampleCount = 0
        peakValue = 0f
        _audioLevel.value = AudioLevel(0f, 0f, AudioLevel.MIN_DB)
    }

    private fun cleanup() {
        try {
            audioStream?.close()
            fileOutputStream?.close()
            secondaryBuffer.clear()
        } catch (e: Exception) {
            Timber.e(e, "Error during cleanup")
        }

        audioStream = null
        fileOutputStream = null
        wavFile = null
        _currentFilePath = null
        resetAudioLevel()
    }

    // Getters
    override fun getAudioLevel(): AudioLevel = _audioLevel.value

    override val isRecording: Boolean
        get() = isRecordingFlag.get()

    override val isPaused: Boolean
        get() = isPausedFlag.get()

    override val currentFilePath: String?
        get() = _currentFilePath

    override val durationMs: Long
        get() {
            return if (isRecordingFlag.get()) {
                val currentTime = System.currentTimeMillis()
                val elapsed = currentTime - startTime.get() - totalPausedDuration.get()
                if (isPausedFlag.get()) {
                    elapsed - (currentTime - pausedTime.get())
                } else {
                    elapsed
                }
            } else {
                0
            }
        }

    fun getBufferStats(): RecorderStats = stats.copy()

    fun getSecondaryBufferCapacityMs(): Long = secondaryBuffer.capacityMs

    // Utilitaires de conversion
    private fun shortArrayToByteArray(data: ShortArray, length: Int): ByteArray {
        val byteBuffer = ByteBuffer.allocate(length * 2)
        byteBuffer.order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until length) {
            byteBuffer.putShort(data[i])
        }
        return byteBuffer.array()
    }

    private fun writeWavHeader(
        fos: FileOutputStream,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8

        val header = ByteBuffer.allocate(WAV_HEADER_SIZE)
        header.order(ByteOrder.LITTLE_ENDIAN)

        // RIFF header
        header.put("RIFF".toByteArray())
        header.putInt(0) // Placeholder pour file size
        header.put("WAVE".toByteArray())

        // fmt chunk
        header.put("fmt ".toByteArray())
        header.putInt(16) // PCM chunk size
        header.putShort(1.toShort()) // PCM format
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())

        // data chunk
        header.put("data".toByteArray())
        header.putInt(0) // Placeholder pour data size

        fos.write(header.array())
    }

    private fun updateWavHeader(fos: FileOutputStream, fileSize: Long) {
        val dataSize = fileSize - WAV_HEADER_SIZE

        val header = ByteBuffer.allocate(8)
        header.order(ByteOrder.LITTLE_ENDIAN)

        // Update file size in RIFF header
        fos.channel.position(4)
        header.putInt((fileSize - 8).toInt())
        fos.write(header.array(), 0, 4)

        // Update data size in data chunk
        fos.channel.position(40)
        header.clear()
        header.putInt(dataSize.toInt())
        fos.write(header.array(), 0, 4)
    }
}

/**
 * Segment audio extrait avec métadonnées
 */
data class AudioSegment(
    val audioData: ByteArray,
    val startTimestamp: Long,
    val endTimestamp: Long,
    val sampleRate: Int,
    val channelCount: Int,
    val format: Int
) {
    val durationMs: Long
        get() = endTimestamp - startTimestamp

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as AudioSegment

        if (!audioData.contentEquals(other.audioData)) return false
        if (startTimestamp != other.startTimestamp) return false
        if (endTimestamp != other.endTimestamp) return false
        if (sampleRate != other.sampleRate) return false
        if (channelCount != other.channelCount) return false
        return format == other.format
    }

    override fun hashCode(): Int {
        var result = audioData.contentHashCode()
        result = 31 * result + startTimestamp.hashCode()
        result = 31 * result + endTimestamp.hashCode()
        result = 31 * result + sampleRate
        result = 31 * result + channelCount
        result = 31 * result + format
        return result
    }
}

    /**
     * Méthode publique pour déclencher l'extraction depuis l'extérieur
     * (Appelée par HybridKeywordDetector quand "lali" est détecté)
     */
    fun onKeywordDetected(timestamp: Long) {
        Timber.i("Keyword detected at $timestamp, extracting audio segment")

        scope.launch {
            try {
                // Extraire le segment audio
                val audioSegment = extractCommandAudio(timestamp)

                if (audioSegment != null) {
                    // Envoyer au service de commandes vocales
                    voiceCommandService.processAudioSegment(audioSegment, timestamp)

                    // Callback optionnel
                    onKeywordDetected?.invoke(timestamp)

                    Timber.i("Audio segment sent to voice command service")
                } else {
                    Timber.w("Could not extract audio segment for timestamp: $timestamp")
                }
            } catch (e: Exception) {
                Timber.e(e, "Error processing keyword detection")
            }
        }
    }
