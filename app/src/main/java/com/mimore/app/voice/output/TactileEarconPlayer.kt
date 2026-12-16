package com.mimore.app.voice.output

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.voice.VoiceEarcon
import com.mimore.app.voice.VoiceEarconGateway
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TactileEarconPlayer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configSource: BackendConfigSource,
) : VoiceEarconGateway {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager: AudioManager?
        get() = context.getSystemService(AudioManager::class.java)

    private val soundIds = ConcurrentHashMap<VoiceEarcon, Int>()
    private val loadedIds = ConcurrentHashMap.newKeySet<Int>()

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
        .apply {
            setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) {
                    loadedIds += sampleId
                }
            }
        }

    init {
        preloadAllEarcons()
    }

    private fun preloadAllEarcons() {
        scope.launch {
            runCatching {
                val dir = File(context.cacheDir, "mimore_earcons").apply { mkdirs() }
                for (earcon in VoiceEarcon.entries) {
                    val wavFile = File(dir, "earcon_${earcon.name.lowercase()}.wav")
                    if (!wavFile.exists() || wavFile.length() < 44L) {
                        wavFile.writeBytes(ProceduralEarcons.renderWav(earcon))
                    }
                    val id = soundPool.load(wavFile.absolutePath, 1)
                    soundIds[earcon] = id
                }
            }
        }
    }

    override fun play(earcon: VoiceEarcon) {
        if (!configSource.currentConfig().earconsEnabled) return
        val ringerMode = audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        if (ringerMode != AudioManager.RINGER_MODE_NORMAL) return

        val sampleId = soundIds[earcon] ?: return
        if (!loadedIds.contains(sampleId)) return
        runCatching {
            soundPool.play(sampleId, 0.72f, 0.72f, 1, 0, 1.0f)
        }
    }
}
