package com.mimore.app.di

import com.mimore.app.voice.NoOpSpeechInputGateway
import com.mimore.app.voice.NoOpVoiceEarconGateway
import com.mimore.app.voice.NoOpVoiceSpeechGateway
import com.mimore.app.voice.SpeechInputGateway
import com.mimore.app.voice.VoiceEarconGateway
import com.mimore.app.voice.VoiceSpeechGateway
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
    abstract fun bindVoiceSpeechGateway(impl: NoOpVoiceSpeechGateway): VoiceSpeechGateway

    @Binds
    @Singleton
    abstract fun bindVoiceEarconGateway(impl: NoOpVoiceEarconGateway): VoiceEarconGateway

    @Binds
    @Singleton
    abstract fun bindSpeechInputGateway(impl: NoOpSpeechInputGateway): SpeechInputGateway
}
