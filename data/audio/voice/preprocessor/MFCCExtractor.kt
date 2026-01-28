package com.lali.audiobookrecorder.data.audio.voice.preprocessor

import com.lali.audiobookrecorder.core.utils.MathUtils
import kotlin.math.*
import kotlin.math.cos

class MFCCExtractor(
    private val sampleRate: Int = 16000,
    private val numCoefficients: Int = 13,
    private val numFilters: Int = 26,
    private val fftSize: Int = 512
) {

    private val melFilterBank = createMelFilterBank()

    // Extraire MFCCs d'un signal audio
    fun extractMFCC(signal: FloatArray): FloatArray {
        val frames = splitIntoFrames(signal)
        val mfccs = mutableListOf<Float>()

        for (frame in frames) {
            val frameMFCC = extractMFCCFromFrame(frame)
            mfccs.addAll(frameMFCC.toList())
        }

        // Prendre la moyenne sur tous les frames pour template matching
        return averageMFCCs(mfccs.toFloatArray(), frames.size)
    }

    private fun splitIntoFrames(signal: FloatArray, frameSize: Int = 400, stepSize: Int = 160): List<FloatArray> {
        val frames = mutableListOf<FloatArray>()
        var start = 0

        while (start + frameSize <= signal.size) {
            val frame = signal.copyOfRange(start, start + frameSize)

            // Zero-padding si nécessaire
            if (frame.size < fftSize) {
                val paddedFrame = FloatArray(fftSize)
                frame.copyInto(paddedFrame)
                frames.add(paddedFrame)
            } else {
                frames.add(frame)
            }

            start += stepSize
        }

        return frames
    }

    private fun extractMFCCFromFrame(frame: FloatArray): FloatArray {
        // 1. Fenêtrage
        applyHammingWindow(frame)

        // 2. FFT
        val spectrum = computeFFT(frame)

        // 3. Puissance spectrale
        val powerSpectrum = computePowerSpectrum(spectrum)

        // 4. Filtre Mel
        val melSpectrum = applyMelFilterBank(powerSpectrum)

        // 5. Log
        val logMelSpectrum = melSpectrum.map { ln(it + 1e-10).toFloat() }.toFloatArray()

        // 6. DCT (Discrete Cosine Transform)
        val mfcc = applyDCT(logMelSpectrum)

        // Garder seulement les premiers coefficients
        return mfcc.copyOfRange(0, numCoefficients)
    }

    private fun createMelFilterBank(): Array<FloatArray> {
        val lowFreqMel = hzToMel(0f)
        val highFreqMel = hzToMel(sampleRate / 2f)
        val melPoints = (0..numFilters + 1).map { i ->
            lowFreqMel + i * (highFreqMel - lowFreqMel) / (numFilters + 1)
        }

        val hzPoints = melPoints.map { melToHz(it) }
        val fftBins = hzPoints.map { it * fftSize / sampleRate }.toFloatArray()

        val filters = Array(numFilters) { FloatArray(fftSize / 2 + 1) }

        for (m in 1..numFilters) {
            val left = fftBins[m - 1]
            val center = fftBins[m]
            val right = fftBins[m + 1]

            for (k in filters[m - 1].indices) {
                val weight = when {
                    k < left -> 0f
                    k <= center -> (k - left) / (center - left)
                    k <= right -> (right - k) / (right - center)
                    else -> 0f
                }
                filters[m - 1][k] = weight
            }
        }

        return filters
    }

    private fun hzToMel(hz: Float): Float {
        return 2595 * log10(1 + hz / 700).toFloat()
    }

    private fun melToHz(mel: Float): Float {
        return 700 * (10.pow(mel / 2595) - 1).toFloat()
    }

    private fun applyHammingWindow(frame: FloatArray) {
        for (i in frame.indices) {
            val window = 0.54 - 0.46 * cos(2 * PI * i / (frame.size - 1))
            frame[i] *= window.toFloat()
        }
    }

    private fun computeFFT(frame: FloatArray): FloatArray {
        // Implémentation simple de FFT (pour production, utiliser une lib)
        val n = frame.size
        val real = frame.copyOf()
        val imag = FloatArray(n)

        // Bit-reversal permutation
        var j = 0
        for (i in 0 until n - 1) {
            if (i < j) {
                real[i] = real[j].also { real[j] = real[i] }
            }
            var k = n / 2
            while (k <= j) {
                j -= k
                k /= 2
            }
            j += k
        }

        // FFT computation
        var step = 1
        while (step < n) {
            val jump = step * 2
            val angle = -PI / step
            val wmReal = cos(angle).toFloat()
            val wmImag = sin(angle).toFloat()

            for (group in 0 until step) {
                var wReal = 1f
                var wImag = 0f

                for (pair in group until n step jump) {
                    val match = pair + step
                    val productReal = wReal * real[match] - wImag * imag[match]
                    val productImag = wReal * imag[match] + wImag * real[match]

                    real[match] = real[pair] - productReal
                    imag[match] = imag[pair] - productImag
                    real[pair] += productReal
                    imag[pair] += productImag
                }

                val temp = wReal
                wReal = temp * wmReal - wImag * wmImag
                wImag = temp * wmImag + wImag * wmReal
            }

            step = jump
        }

        return real // Retourne seulement la partie réelle pour simplifier
    }

    private fun computePowerSpectrum(fftResult: FloatArray): FloatArray {
        val n = fftResult.size / 2
        val power = FloatArray(n)

        for (i in 0 until n) {
            val real = fftResult[i * 2]
            val imag = if (i * 2 + 1 < fftResult.size) fftResult[i * 2 + 1] else 0f
            power[i] = real * real + imag * imag
        }

        return power
    }

    private fun applyMelFilterBank(powerSpectrum: FloatArray): FloatArray {
        val melSpectrum = FloatArray(numFilters)

        for (m in 0 until numFilters) {
            var sum = 0f
            for (k in powerSpectrum.indices) {
                sum += powerSpectrum[k] * melFilterBank[m][k]
            }
            melSpectrum[m] = sum
        }

        return melSpectrum
    }

    private fun applyDCT(melSpectrum: FloatArray): FloatArray {
        val n = melSpectrum.size
        val mfcc = FloatArray(numCoefficients)

        for (i in 0 until numCoefficients) {
            var sum = 0f
            for (j in 0 until n) {
                sum += melSpectrum[j] * cos(PI * i * (2 * j + 1) / (2 * n))
            }
            mfcc[i] = sum * sqrt(2.0 / n).toFloat()
        }

        return mfcc
    }

    private fun averageMFCCs(allMFCCs: FloatArray, numFrames: Int): FloatArray {
        val mfccSize = allMFCCs.size / numFrames
        val averaged = FloatArray(mfccSize)

        for (i in 0 until mfccSize) {
            var sum = 0f
            for (frame in 0 until numFrames) {
                sum += allMFCCs[frame * mfccSize + i]
            }
            averaged[i] = sum / numFrames
        }

        return averaged
    }
}