package com.mimore.app.di

import com.mimore.app.voice.SpeechInputGateway
import com.mimore.app.voice.VoiceEarconGateway
import com.mimore.app.voice.VoiceSpeechGateway
import com.mimore.app.voice.input.SpeechCaptureManager
import com.mimore.app.voice.output.LocalTtsEngine
import com.mimore.app.voice.output.TactileEarconPlayer
import com.mimore.app.voice.output.VoiceOutputEngine
import com.mimore.app.voice.wake.SherpaOnnxTtsAdapter
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class VoiceModule {

    @Binds
    @Singleton
    abstract fun bindLocalTtsEngine(impl: SherpaOnnxTtsAdapter): LocalTtsEngine

    @Binds
    @Singleton
    abstract fun bindVoiceSpeechGateway(impl: VoiceOutputEngine): VoiceSpeechGateway

    @Binds
    @Singleton
    abstract fun bindVoiceEarconGateway(impl: TactileEarconPlayer): VoiceEarconGateway

    @Binds
    @Singleton
    abstract fun bindSpeechInputGateway(impl: SpeechCaptureManager): SpeechInputGateway
}
