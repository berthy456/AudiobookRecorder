package com.lali.audiobookrecorder.data.audio.recorder

import timber.log.Timber
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentSkipListMap
import kotlin.math.min

/**
 * Buffer circulaire en mémoire optimisé pour :
 * - Lecture/écriture concurrente
 * - Extraction temporelle précise
 * - Pas de perte de données (si capacité suffisante)
 */
class MemoryCircularBuffer(
    private val capacitySamples: Int,
    private val sampleRate: Int,
    private val channelCount: Int = 1,
    private val bytesPerSample: Int = 2 // PCM 16-bit
) {

    private val buffer: ByteArray
    private var writeIndex = 0
    private var readIndex = 0
    private var bufferSize = 0
    private var isFull = false

    // Index temporel pour extraction rapide
    private val timeIndex = ConcurrentSkipListMap<Long, Int>()
    private val bytesPerSecond = sampleRate * channelCount * bytesPerSample
    private val maxTimeIndexSize = 1000 // Garder 1000 index max

    init {
        val bufferSizeBytes = capacitySamples * channelCount * bytesPerSample
        buffer = ByteArray(bufferSizeBytes)

        Timber.d("MemoryCircularBuffer initialized: $bufferSizeBytes bytes, $capacityMs ms capacity")
    }

    val capacityMs: Long
        get() = (capacitySamples * 1000L) / sampleRate

    val currentSizeMs: Long
        get() = (bufferSize * 1000L) / (sampleRate * channelCount)

    @Synchronized
    fun add(data: ByteArray, timestamp: Long): Boolean {
        val dataSize = data.size

        // Vérifier si assez d'espace
        if (dataSize > buffer.size) {
            Timber.e("Data too large for buffer: $dataSize > ${buffer.size}")
            return false
        }

        // Gérer l'écriture circulaire
        val availableSpace = buffer.size - bufferSize

        if (dataSize > availableSpace) {
            // Pas assez d'espace, décaler readIndex
            val overflow = dataSize - availableSpace
            readIndex = (readIndex + overflow) % buffer.size
            bufferSize = min(bufferSize - overflow, buffer.size)
            Timber.w("Buffer overflow handled, shifted readIndex by $overflow bytes")
        }

        // Écrire les données
        if (writeIndex + dataSize <= buffer.size) {
            // Écriture simple
            data.copyInto(buffer, writeIndex)
        } else {
            // Écriture circulaire (split)
            val firstPart = buffer.size - writeIndex
            data.copyInto(buffer, writeIndex, 0, firstPart)
            data.copyInto(buffer, 0, firstPart)
        }

        // Mettre à jour les indices
        writeIndex = (writeIndex + dataSize) % buffer.size
        bufferSize = min(bufferSize + dataSize, buffer.size)

        if (bufferSize == buffer.size) {
            isFull = true
        }

        // Ajouter à l'index temporel (tous les 100ms pour optimiser)
        if (timeIndex.size < maxTimeIndexSize) {
            timeIndex[timestamp] = writeIndex
        } else if (timeIndex.isEmpty() || timestamp - timeIndex.firstKey() > 5000) {
            // Nettoyer les vieilles entrées si nécessaire
            timeIndex.clear()
            timeIndex[timestamp] = writeIndex
        }

        return true
    }

    /**
     * Extrait une fenêtre temporelle précise
     * @param startTimeMs Timestamp de début (ms)
     * @param endTimeMs Timestamp de fin (ms)
     * @return Les données audio ou null si hors du buffer
     */
    @Synchronized
    fun extractTimeWindow(startTimeMs: Long, endTimeMs: Long): ByteArray? {
        if (bufferSize == 0) {
            Timber.w("Buffer is empty")
            return null
        }

        val windowDurationMs = endTimeMs - startTimeMs
        if (windowDurationMs <= 0) {
            Timber.w("Invalid time window: $startTimeMs to $endTimeMs")
            return null
        }

        // Calculer les positions approximatives dans le buffer
        val samplesNeeded = (windowDurationMs * sampleRate / 1000).toInt()
        val bytesNeeded = samplesNeeded * channelCount * bytesPerSample

        if (bytesNeeded > bufferSize) {
            Timber.w("Requested window too large: $bytesNeeded > $bufferSize")
            return null
        }

        // Trouver la position de départ approximative
        val startOffset = estimateBufferPosition(startTimeMs)
        if (startOffset == -1) {
            Timber.w("Cannot estimate start position for $startTimeMs")
            return null
        }

        // Extraire les données
        val extracted = ByteArray(bytesNeeded)

        if (startOffset + bytesNeeded <= buffer.size) {
            // Extraction simple
            buffer.copyInto(extracted, 0, startOffset, startOffset + bytesNeeded)
        } else {
            // Extraction circulaire
            val firstPart = buffer.size - startOffset
            buffer.copyInto(extracted, 0, startOffset, buffer.size)
            buffer.copyInto(extracted, firstPart, 0, bytesNeeded - firstPart)
        }

        Timber.d("Extracted $bytesNeeded bytes from $startTimeMs to $endTimeMs ms")
        return extracted
    }

    /**
     * Extrait les N dernières millisecondes
     */
    @Synchronized
    fun extractLastMillis(durationMs: Long): ByteArray? {
        val currentTime = System.currentTimeMillis()
        return extractTimeWindow(currentTime - durationMs, currentTime)
    }

    private fun estimateBufferPosition(timestamp: Long): Int {
        // Trouver l'entrée d'index la plus proche
        val nearestEntry = timeIndex.floorEntry(timestamp) ?: timeIndex.ceilingEntry(timestamp)

        return if (nearestEntry != null) {
            // Ajuster basé sur la différence de temps
            val timeDiffMs = timestamp - nearestEntry.key
            val byteDiff = (timeDiffMs * bytesPerSecond / 1000).toInt()

            var position = nearestEntry.value + byteDiff

            // Normaliser dans la plage du buffer
            while (position < 0) position += buffer.size
            position % buffer.size

            position
        } else {
            // Pas d'index, utiliser writeIndex comme approximation
            writeIndex
        }
    }

    @Synchronized
    fun clear() {
        writeIndex = 0
        readIndex = 0
        bufferSize = 0
        isFull = false
        timeIndex.clear()

        Timber.d("Buffer cleared")
    }

    @Synchronized
    fun getCurrentSnapshot(): ByteArray {
        return if (isFull) {
            // Buffer plein, prendre les derniers bytes
            val snapshot = ByteArray(buffer.size)

            if (writeIndex == 0) {
                // Cas simple
                buffer.copyInto(snapshot)
            } else {
                // Copier circulairement
                val firstPart = buffer.size - writeIndex
                buffer.copyInto(snapshot, 0, writeIndex, buffer.size)
                buffer.copyInto(snapshot, firstPart, 0, writeIndex)
            }

            snapshot
        } else {
            // Buffer partiellement rempli
            buffer.copyOfRange(0, writeIndex)
        }
    }

    fun getUtilization(): Double {
        return bufferSize.toDouble() / buffer.size
    }
}