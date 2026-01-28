package com.lali.audiobookrecorder.core.utils

import kotlin.math.*

object MathUtils {

    // Conversion amplitude -> dB
    fun amplitudeToDb(amplitude: Float, reference: Float = 1.0f): Float {
        return if (amplitude > 0) {
            20 * log10(amplitude / reference).toFloat()
        } else {
            -80f // Silence
        }
    }

    // Normalisation vectorielle
    fun normalizeVector(vector: FloatArray): FloatArray {
        val norm = sqrt(vector.sumOf { it * it }.toDouble()).toFloat()
        return if (norm > 0) {
            vector.map { it / norm }.toFloatArray()
        } else {
            vector
        }
    }

    // Distance Euclidienne
    fun euclideanDistance(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "Vectors must have same size" }
        return sqrt(a.zip(b).sumOf { (ai, bi) ->
            (ai - bi).toDouble().pow(2)
        }.toFloat())
    }

    // Dynamic Time Warping pour matching temporel
    fun dynamicTimeWarping(seq1: FloatArray, seq2: FloatArray): Float {
        val n = seq1.size
        val m = seq2.size

        val dtw = Array(n + 1) { FloatArray(m + 1) { Float.POSITIVE_INFINITY } }
        dtw[0][0] = 0f

        for (i in 1..n) {
            for (j in 1..m) {
                val cost = abs(seq1[i - 1] - seq2[j - 1])
                dtw[i][j] = cost + minOf(
                    dtw[i - 1][j],      // insertion
                    dtw[i][j - 1],      // deletion
                    dtw[i - 1][j - 1]   // match
                )
            }
        }

        return dtw[n][m]
    }

    // Zero-crossing rate (détection de parole)
    fun zeroCrossingRate(signal: FloatArray): Float {
        var crossings = 0
        for (i in 1 until signal.size) {
            if (signal[i - 1] * signal[i] < 0) {
                crossings++
            }
        }
        return crossings.toFloat() / signal.size
    }

    // Energy calculation
    fun signalEnergy(signal: FloatArray): Float {
        return signal.sumOf { it * it }.toFloat()
    }
}