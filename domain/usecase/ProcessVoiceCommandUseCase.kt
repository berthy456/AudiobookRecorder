package com.lali.audiobookrecorder.domain.usecase

import com.lali.audiobookrecorder.domain.model.VoiceCommand
import com.lali.audiobookrecorder.domain.repository.VoiceCommandRepository
import com.lali.audiobookrecorder.domain.service.VoiceCommandService
import javax.inject.Inject

class ProcessVoiceCommandUseCase @Inject constructor(
    private val voiceCommandService: VoiceCommandService,
    private val voiceCommandRepository: VoiceCommandRepository
) {

    suspend operator fun invoke(
        audioSegment: com.lali.audiobookrecorder.data.audio.recorder.AudioSegment,
        keywordTimestamp: Long
    ) {
        voiceCommandService.processAudioSegment(
            audioSegment.toDomainModel(),
            keywordTimestamp
        )
    }

    private fun com.lali.audiobookrecorder.data.audio.recorder.AudioSegment.toDomainModel():
            com.lali.audiobookrecorder.domain.model.AudioSegment {

        return com.lali.audiobookrecorder.domain.model.AudioSegment(
            audioData = this.audioData,
            startTimestamp = this.startTimestamp,
            endTimestamp = this.endTimestamp,
            sampleRate = this.sampleRate,
            channelCount = this.channelCount,
            format = this.format
        )
    }
}