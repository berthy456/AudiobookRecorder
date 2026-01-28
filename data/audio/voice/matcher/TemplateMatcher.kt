package com.lali.audiobookrecorder.data.audio.voice.matcher

import com.lali.audiobookrecorder.core.utils.MathUtils
import timber.log.Timber

interface TemplateMatcher {
    fun match(templateFeatures: FloatArray, inputFeatures: FloatArray): Float
    fun isMatch(score: Float): Boolean
}

class DTWMatcher(
    private val threshold: Float = 0.3f,
    private val minTemplateLength: Int = 100 // ms
) : TemplateMatcher {

    override fun match(templateFeatures: FloatArray, inputFeatures: FloatArray): Float {
        if (templateFeatures.isEmpty() || inputFeatures.isEmpty()) {
            return 1f // Pas de match
        }

        // Normaliser les features
        val normTemplate = MathUtils.normalizeVector(templateFeatures)
        val normInput = MathUtils.normalizeVector(inputFeatures)

        // Calculer DTW
        val dtwDistance = computeDTW(normTemplate, normInput)

        // Convertir distance en score de similarité (0-1)
        val maxPossibleDist = sqrt(normTemplate.size * 4.0).toFloat() // Distance max théorique
        val similarity = 1 - (dtwDistance / maxPossibleDist).coerceIn(0f, 1f)

        Timber.d("DTW matching: distance=$dtwDistance, similarity=$similarity")
        return similarity
    }

    override fun isMatch(score: Float): Boolean {
        return score >= threshold
    }

    private fun computeDTW(seq1: FloatArray, seq2: FloatArray): Float {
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
}

class MFCCMatcher(
    private val threshold: Float = 0.7f
) : TemplateMatcher {

    override fun match(templateFeatures: FloatArray, inputFeatures: FloatArray): Float {
        if (templateFeatures.size != inputFeatures.size) {
            Timber.w("Feature size mismatch: ${templateFeatures.size} vs ${inputFeatures.size}")
            return 0f
        }

        // Calculer cosine similarity
        var dotProduct = 0f
        var normA = 0f
        var normB = 0f

        for (i in templateFeatures.indices) {
            dotProduct += templateFeatures[i] * inputFeatures[i]
            normA += templateFeatures[i] * templateFeatures[i]
            normB += inputFeatures[i] * inputFeatures[i]
        }

        if (normA == 0f || normB == 0f) return 0f

        val similarity = dotProduct / (sqrt(normA) * sqrt(normB))

        Timber.d("MFCC matching: similarity=$similarity")
        return similarity.coerceIn(-1f, 1f)
    }

    override fun isMatch(score: Float): Boolean {
        return score >= threshold
    }
}