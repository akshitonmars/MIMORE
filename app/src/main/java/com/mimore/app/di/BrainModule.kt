package com.mimore.app.di

import com.mimore.app.brain.DeviceContextGateway
import com.mimore.app.brain.HttpTransport
import com.mimore.app.brain.HudGateway
import com.mimore.app.brain.InferenceGateway
import com.mimore.app.brain.LibrarySink
import com.mimore.app.brain.ModelRouter
import com.mimore.app.brain.OkHttpTransport
import com.mimore.app.brain.ScreenPerceptionGateway
import com.mimore.app.brain.TaskLogSink
import com.mimore.app.brain.Tier0Gateway
import com.mimore.app.brain.UiActionGateway
import com.mimore.app.data.db.RoomLibrarySink
import com.mimore.app.data.db.RoomTaskLogSink
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.intelligence.memory.RoomMemoryStore
import com.mimore.app.overlay.FloatingHudManager
import com.mimore.app.perception.AccessibilityBridge
import com.mimore.app.perception.ActionExecutor
import com.mimore.app.perception.DeviceContextCollector
import com.mimore.app.tier0.DefaultTier0Gateway
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class BrainModule {

    @Binds
    @Singleton
    abstract fun bindBackendConfigSource(impl: SecurePreferences): BackendConfigSource

    @Binds
    @Singleton
    abstract fun bindHttpTransport(impl: OkHttpTransport): HttpTransport

    @Binds
    @Singleton
    abstract fun bindTier0Gateway(impl: DefaultTier0Gateway): Tier0Gateway

    @Binds
    @Singleton
    abstract fun bindHudGateway(impl: FloatingHudManager): HudGateway

    @Binds
    @Singleton
    abstract fun bindTaskLogSink(impl: RoomTaskLogSink): TaskLogSink

    @Binds
    @Singleton
    abstract fun bindLibrarySink(impl: RoomLibrarySink): LibrarySink

    @Binds
    @Singleton
    abstract fun bindMemoryStore(impl: RoomMemoryStore): MemoryStore

    @Binds
    @Singleton
    abstract fun bindScreenPerceptionGateway(impl: AccessibilityBridge): ScreenPerceptionGateway

    @Binds
    @Singleton
    abstract fun bindUiActionGateway(impl: ActionExecutor): UiActionGateway

    @Binds
    @Singleton
    abstract fun bindDeviceContextGateway(impl: DeviceContextCollector): DeviceContextGateway

    @Binds
    @Singleton
    abstract fun bindInferenceGateway(impl: ModelRouter): InferenceGateway
}
