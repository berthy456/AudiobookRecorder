package com.lali.audiobookrecorder.data.audio.recorder

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import com.google.oboe.AudioStream
import com.google.oboe.AudioStreamBuilder
import com.google.oboe.StreamState
import com.lali.audiobookrecorder.domain.model.AudioLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

class OboeRecorder(
    private val context: Context,
    private val sampleRate: Int = 44100,
    private val channelCount: Int = 1,
    private val audioFormat: Int = android.media.AudioFormat.ENCODING_PCM_16BIT
) : AudioRecorder {

    private var audioStream: AudioStream? = null
    private var fileOutputStream: FileOutputStream? = null
    private var wavFile: File? = null
    private var _currentFilePath: String? = null
    private var startTime: Long = 0
    private var pausedTime: Long = 0
    private var totalPausedDuration: Long = 0
    private var isPausedFlag = AtomicBoolean(false)
    private var isRecordingFlag = AtomicBoolean(false)

    // Audio level calculation
    private var rmsAccumulator = 0.0
    private var sampleCount = 0
    private var peakValue = 0.0f
    private val bufferSize = sampleRate / 10 // 100ms buffer

    // State flows for observing
    private val _audioLevel = MutableStateFlow(AudioLevel(0f, 0f, MIN_DB))
    val audioLevel: StateFlow<AudioLevel> = _audioLevel

    override fun start(filePath: String) {
        if (isRecordingFlag.get()) {
            Timber.w("Already recording")
            return
        }

        try {
            _currentFilePath = filePath
            wavFile = File(filePath)
            wavFile?.parentFile?.mkdirs()

            // Write WAV header
            fileOutputStream = FileOutputStream(wavFile)
            writeWavHeader(fileOutputStream!!, sampleRate, channelCount, audioFormat)

            // Configure Oboe audio stream
            val streamBuilder = AudioStreamBuilder()
                .setDirection(AudioStreamBuilder.Direction.OUTPUT)
                .setPerformanceMode(AudioStreamBuilder.PerformanceMode.LOW_LATENCY)
                .setSharingMode(AudioStreamBuilder.SharingMode.EXCLUSIVE)
                .setFormat(audioFormat)
                .setChannelCount(channelCount)
                .setSampleRate(sampleRate)
                .setCallback(object : AudioStreamCallback() {
                    override fun onAudioReady(
                        stream: AudioStream,
                        audioData: Any?,
                        numFrames: Int
                    ): AudioStreamCallback.DataCallbackResult {
                        if (isRecordingFlag.get() && !isPausedFlag.get()) {
                            audioData?.let { data ->
                                when (data) {
                                    is ShortArray -> processAudioData(data, numFrames)
                                    is FloatArray -> processFloatAudioData(data, numFrames)
                                }
                            }
                        }
                        return AudioStreamCallback.DataCallbackResult.Continue
                    }

                    override fun onErrorBeforeClose(
                        stream: AudioStream,
                        error: AudioStreamError?
                    ) {
                        Timber.e("Audio stream error: $error")
                    }

                    override fun onErrorAfterClose(
                        stream: AudioStream,
                        error: AudioStreamError?
                    ) {
                        Timber.e("Audio stream closed with error: $error")
                    }
                })

            audioStream = streamBuilder.build()
            audioStream?.requestStart()

            isRecordingFlag.set(true)
            isPausedFlag.set(false)
            startTime = System.currentTimeMillis()
            totalPausedDuration = 0
            resetAudioLevel()

            Timber.i("Recording started: $filePath")
        } catch (e: Exception) {
            Timber.e(e, "Failed to start recording")
            cleanup()
            throw e
        }
    }

    override fun pause() {
        if (!isRecordingFlag.get() || isPausedFlag.get()) {
            return
        }

        isPausedFlag.set(true)
        pausedTime = System.currentTimeMillis()
        Timber.i("Recording paused")
    }

    override fun resume() {
        if (!isRecordingFlag.get() || !isPausedFlag.get()) {
            return
        }

        isPausedFlag.set(false)
        totalPausedDuration += System.currentTimeMillis() - pausedTime
        Timber.i("Recording resumed")
    }

    override fun stop() {
        if (!isRecordingFlag.get()) {
            return
        }

        try {
            audioStream?.stop()
            audioStream?.close()

            // Finalize WAV file
            fileOutputStream?.let { fos ->
                updateWavHeader(fos, wavFile!!.length())
                fos.close()
            }

            Timber.i("Recording stopped. Duration: ${durationMs}ms")
        } catch (e: Exception) {
            Timber.e(e, "Error stopping recording")
        } finally {
            cleanup()
        }
    }

    override fun getAudioLevel(): AudioLevel {
        return _audioLevel.value
    }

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
                val elapsed = currentTime - startTime - totalPausedDuration
                if (isPausedFlag.get()) {
                    elapsed - (currentTime - pausedTime)
                } else {
                    elapsed
                }
            } else {
                0
            }
        }

    private fun processAudioData(data: ShortArray, numFrames: Int) {
        // Calculate audio levels
        var sum = 0.0
        var currentPeak = 0.0f

        for (i in 0 until numFrames) {
            val sample = data[i].toFloat() / Short.MAX_VALUE
            sum += sample * sample
            currentPeak = maxOf(currentPeak, abs(sample))
        }

        updateAudioLevels(sum, numFrames, currentPeak)

        // Write to file
        if (!isPausedFlag.get()) {
            fileOutputStream?.write(shortArrayToByteArray(data, numFrames))
        }
    }

    private fun processFloatAudioData(data: FloatArray, numFrames: Int) {
        // Calculate audio levels
        var sum = 0.0
        var currentPeak = 0.0f

        for (i in 0 until numFrames) {
            val sample = data[i]
            sum += sample * sample
            currentPeak = maxOf(currentPeak, abs(sample))
        }

        updateAudioLevels(sum, numFrames, currentPeak)

        // Write to file (convert to PCM 16-bit)
        if (!isPausedFlag.get()) {
            val shortData = FloatArray(numFrames)
            for (i in 0 until numFrames) {
                shortData[i] = (data[i] * Short.MAX_VALUE).toShort().toFloat()
            }
            fileOutputStream?.write(floatArrayToByteArray(shortData, numFrames))
        }
    }

    private fun updateAudioLevels(sum: Double, count: Int, peak: Float) {
        rmsAccumulator += sum
        sampleCount += count

        peakValue = maxOf(peakValue, peak)

        // Update every 100ms (approx)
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

            // Reset for next calculation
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
        isRecordingFlag.set(false)
        isPausedFlag.set(false)
        _currentFilePath = null

        try {
            audioStream?.close()
            fileOutputStream?.close()
        } catch (e: Exception) {
            Timber.e(e, "Error during cleanup")
        }

        audioStream = null
        fileOutputStream = null
        resetAudioLevel()
    }

    private fun writeWavHeader(
        fos: FileOutputStream,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8

        val header = ByteBuffer.allocate(44)
        header.order(ByteOrder.LITTLE_ENDIAN)

        // RIFF header
        header.put("RIFF".toByteArray())
        header.putInt(0) // Placeholder for file size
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
        header.putInt(0) // Placeholder for data size

        fos.write(header.array())
    }

    private fun updateWavHeader(fos: FileOutputStream, fileSize: Long) {
        val dataSize = fileSize - 44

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

    private fun shortArrayToByteArray(data: ShortArray, length: Int): ByteArray {
        val byteBuffer = ByteBuffer.allocate(length * 2)
        byteBuffer.order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until length) {
            byteBuffer.putShort(data[i])
        }
        return byteBuffer.array()
    }

    private fun floatArrayToByteArray(data: FloatArray, length: Int): ByteArray {
        val byteBuffer = ByteBuffer.allocate(length * 2)
        byteBuffer.order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until length) {
            byteBuffer.putShort((data[i]).toInt().toShort())
        }
        return byteBuffer.array()
    }
}