package com.lali.audiobookrecorder.core.di

import com.lali.audiobookrecorder.data.audio.recorder.HybridAudioRecorder
import com.lali.audiobookrecorder.data.audio.voice.HybridKeywordDetector
import com.lali.audiobookrecorder.data.audio.voice.command.VoiceCommandClassifier
import com.lali.audiobookrecorder.domain.service.VoiceCommandService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AudioModule {

    @Provides
    @Singleton
    fun provideVoiceCommandClassifier(): VoiceCommandClassifier {
        return VoiceCommandClassifier()
    }

    @Provides
    @Singleton
    fun provideHybridAudioRecorder(
        context: android.content.Context,
        voiceCommandService: VoiceCommandService
    ): HybridAudioRecorder {
        return HybridAudioRecorder(
            context = context,
            voiceCommandService = voiceCommandService,
            sampleRate = 16000
        )
    }

    @Provides
    @Singleton
    fun provideHybridKeywordDetector(
        context: android.content.Context,
        hybridRecorder: HybridAudioRecorder
    ): HybridKeywordDetector {
        return HybridKeywordDetector(
            context = context,
            hybridRecorder = hybridRecorder,
            sampleRate = 16000
        )
    }
}