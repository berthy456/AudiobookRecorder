package com.lali.audiobookrecorder.data.audio.voice.preprocessor

import com.lali.audiobookrecorder.core.utils.MathUtils
import timber.log.Timber
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

class AudioPreprocessor(
    private val targetSampleRate: Int = 16000,
    private val frameSizeMs: Int = 25,
    private val frameShiftMs: Int = 10
) {

    private val frameSizeSamples = targetSampleRate * frameSizeMs / 1000
    private val frameShiftSamples = targetSampleRate * frameShiftMs / 1000

    // Pré-traitement audio pour keyword spotting
    fun preprocessForKeywordDetection(
        audioData: ByteArray,
        originalSampleRate: Int,
        originalChannels: Int = 1
    ): FloatArray {
        Timber.d("Preprocessing audio: ${audioData.size} bytes, $originalSampleRate Hz")

        // 1. Convertir en float mono
        val monoFloat = convertToMonoFloat(audioData, originalSampleRate, originalChannels)

        // 2. Resample si nécessaire
        val resampled = if (originalSampleRate != targetSampleRate) {
            resampleAudio(monoFloat, originalSampleRate, targetSampleRate)
        } else {
            monoFloat
        }

        // 3. Normalisation du volume
        val normalized = normalizeVolume(resampled)

        // 4. Pré-accentuation (amélioration hautes fréquences)
        val preemphasized = applyPreEmphasis(normalized, alpha = 0.97f)

        Timber.d("Preprocessed: ${preemphasized.size} samples")
        return preemphasized
    }

    private fun convertToMonoFloat(
        audioData: ByteArray,
        sampleRate: Int,
        channels: Int
    ): FloatArray {
        val bytesPerSample = 2 // PCM 16-bit
        val totalSamples = audioData.size / (bytesPerSample * channels)
        val monoSignal = FloatArray(totalSamples)

        val buffer = ByteBuffer.wrap(audioData)
        buffer.order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until totalSamples) {
            var sum = 0f
            for (ch in 0 until channels) {
                val sample = buffer.short.toFloat() / Short.MAX_VALUE
                sum += sample
            }
            monoSignal[i] = sum / channels
        }

        return monoSignal
    }

    private fun resampleAudio(
        signal: FloatArray,
        fromRate: Int,
        toRate: Int
    ): FloatArray {
        if (fromRate == toRate) return signal

        val ratio = fromRate.toDouble() / toRate
        val newLength = (signal.size / ratio).toInt()
        val resampled = FloatArray(newLength)

        for (i in 0 until newLength) {
            val oldIndex = i * ratio
            val index1 = oldIndex.toInt()
            val index2 = min(index1 + 1, signal.size - 1)
            val fraction = oldIndex - index1

            resampled[i] = when {
                index1 >= signal.size -> 0f
                index2 >= signal.size -> signal[index1]
                else -> signal[index1] * (1 - fraction) + signal[index2] * fraction
            }
        }

        return resampled
    }

    private fun normalizeVolume(signal: FloatArray): FloatArray {
        // Trouver le pic maximum
        val maxAmplitude = signal.maxOfOrNull { abs(it) } ?: 1f

        // Éviter la division par zéro
        if (maxAmplitude < 0.001f) return signal

        // Normaliser à 0.8 pour éviter la distorsion
        val targetPeak = 0.8f
        val gain = targetPeak / maxAmplitude

        return signal.map { it * gain }.toFloatArray()
    }

    private fun applyPreEmphasis(signal: FloatArray, alpha: Float): FloatArray {
        val emphasized = FloatArray(signal.size)
        emphasized[0] = signal[0]

        for (i in 1 until signal.size) {
            emphasized[i] = signal[i] - alpha * signal[i - 1]
        }

        return emphasized
    }

    // Découpage en frames avec fenêtrage
    fun createFrames(signal: FloatArray): List<FloatArray> {
        val frames = mutableListOf<FloatArray>()
        var start = 0

        while (start + frameSizeSamples <= signal.size) {
            val frame = signal.copyOfRange(start, start + frameSizeSamples)

            // Appliquer fenêtre de Hamming
            applyHammingWindow(frame)

            frames.add(frame)
            start += frameShiftSamples
        }

        return frames
    }

    private fun applyHammingWindow(frame: FloatArray) {
        for (i in frame.indices) {
            val window = 0.54 - 0.46 * cos(2 * PI * i / (frame.size - 1))
            frame[i] *= window.toFloat()
        }
    }
}