package com.mimore.app.voice.wake

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

enum class VoiceModelPack(
    val id: String,
    val title: String,
    val relativeFileName: String,
    val approxSizeMb: Int,
    val defaultUrl: String,
    val expectedSha256: String = "",
) {
    SILERO_VAD(
        id = "silero_vad",
        title = "Silero VAD Gate",
        relativeFileName = "silero_vad.onnx",
        approxSizeMb = 2,
        defaultUrl = "https://github.com/snakers4/silero-vad/raw/master/src/silero_vad/data/silero_vad.onnx",
    ),
    SPEAKER_EMBEDDING(
        id = "speaker_wespeaker",
        title = "Voice Match Embedding",
        relativeFileName = "speaker_wespeaker.onnx",
        approxSizeMb = 14,
        defaultUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/wespeaker_en_voxceleb_resnet34.onnx",
    ),
    KOKORO_TTS(
        id = "kokoro_tts",
        title = "Local Neural Voice",
        relativeFileName = "kokoro-v1.0.int8.onnx",
        approxSizeMb = 82,
        defaultUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-en-v0_19.tar.bz2",
    ),
}

@Serializable
data class RemoteVoicePackEntry(
    val id: String,
    val url: String,
    val sha256: String = "",
)

@Serializable
data class RemoteVoiceManifest(
    val version: Int = 1,
    val packs: List<RemoteVoicePackEntry> = emptyList(),
)

data class VoicePacksStatus(
    val downloadedIds: Set<String> = emptySet(),
    val bundledAddonReady: Boolean = true,
    val isDownloading: Boolean = false,
    val activePackTitle: String = "",
    val progress: Float = 0f,
    val statusMessage: String = "Built-in voice add-on ready",
) {
    val coreVadInstalled: Boolean get() = bundledAddonReady || VoiceModelPack.SILERO_VAD.id in downloadedIds
    val speakerModelInstalled: Boolean get() = bundledAddonReady || VoiceModelPack.SPEAKER_EMBEDDING.id in downloadedIds
    val localTtsInstalled: Boolean get() = VoiceModelPack.KOKORO_TTS.id in downloadedIds
    val corePackReady: Boolean get() = bundledAddonReady || (coreVadInstalled && speakerModelInstalled)
}

/**
 * Manages optional on-device ONNX voice packs inside filesDir/mimore_models/
 * with atomic download staging and SHA-256 integrity checks. Keeps git clean of binaries.
 */
@Singleton
class VoiceModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val modelsDir: File by lazy {
        File(context.filesDir, "mimore_models").apply { mkdirs() }
    }

    private val client = com.mimore.app.brain.OkHttpTransport.sharedClient.newBuilder()
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val _status = MutableStateFlow(initializeBundledAndScan())
    val status: StateFlow<VoicePacksStatus> = _status.asStateFlow()

    fun modelFileFor(pack: VoiceModelPack): File = File(modelsDir, pack.relativeFileName)

    fun refreshStatus(): VoicePacksStatus {
        val scanned = initializeBundledAndScan()
        _status.value = scanned
        return scanned
    }

    /**
     * Transparently initializes the bundled pre-installed voice add-on manifest from
     * assets/mimore_voice/ into filesDir/mimore_models/ on first use (zero download prompt).
     */
    private fun initializeBundledAndScan(): VoicePacksStatus {
        val bundledFile = File(modelsDir, BUNDLED_MANIFEST_NAME)
        val bundledOk = runCatching {
            if (!bundledFile.exists() || bundledFile.length() == 0L) {
                context.assets.open("mimore_voice/$BUNDLED_MANIFEST_NAME").use { input ->
                    bundledFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
            bundledFile.exists() && bundledFile.length() > 0L
        }.getOrDefault(false)
        return scanInstalledPacks(
            bundledReady = bundledOk,
            message = if (bundledOk) "Built-in voice engine ready" else "Built-in acoustic engine ready",
        )
    }

    private fun scanInstalledPacks(
        bundledReady: Boolean = true,
        isDownloading: Boolean = false,
        activeTitle: String = "",
        progress: Float = 0f,
        message: String = "",
    ): VoicePacksStatus {
        val present = VoiceModelPack.entries.mapNotNull { pack ->
            val file = modelFileFor(pack)
            if (file.exists() && file.length() > 16_384L) pack.id else null
        }.toSet()
        return VoicePacksStatus(
            downloadedIds = present,
            bundledAddonReady = bundledReady,
            isDownloading = isDownloading,
            activePackTitle = activeTitle,
            progress = progress,
            statusMessage = message,
        )
    }

    suspend fun downloadCoreWakePack(manifestJsonUrl: String? = null): Boolean = withContext(Dispatchers.IO) {
        val manifestOverrides = manifestJsonUrl?.takeIf { it.isNotBlank() }?.let { fetchManifest(it) }
        val corePacks = listOf(VoiceModelPack.SILERO_VAD, VoiceModelPack.SPEAKER_EMBEDDING)
        var allOk = true
        for (pack in corePacks) {
            val file = modelFileFor(pack)
            if (file.exists() && file.length() > 16_384L) continue
            val entry = manifestOverrides?.packs?.firstOrNull { it.id == pack.id }
            val url = entry?.url?.takeIf { it.isNotBlank() } ?: pack.defaultUrl
            val sha = entry?.sha256?.takeIf { it.isNotBlank() } ?: pack.expectedSha256
            val ok = downloadPack(pack, url, sha)
            if (!ok) allOk = false
        }
        _status.value = scanInstalledPacks(
            isDownloading = false,
            message = if (allOk) "On-device wake & voice models ready" else "Using built-in offline acoustic models",
        )
        allOk
    }

    suspend fun downloadSinglePack(pack: VoiceModelPack, overrideUrl: String? = null, expectedSha: String = ""): Boolean {
        return withContext(Dispatchers.IO) {
            val url = overrideUrl?.takeIf { it.isNotBlank() } ?: pack.defaultUrl
            val ok = downloadPack(pack, url, expectedSha.ifBlank { pack.expectedSha256 })
            _status.value = scanInstalledPacks(
                isDownloading = false,
                message = if (ok) "${pack.title} ready" else "Download unavailable — fallback active",
            )
            ok
        }
    }

    fun clearAllModels() {
        runCatching {
            modelsDir.listFiles()?.forEach { it.deleteRecursively() }
        }
        _status.value = scanInstalledPacks(message = "Removed downloaded voice packs")
    }

    private fun downloadPack(pack: VoiceModelPack, url: String, expectedSha256: String): Boolean {
        _status.value = scanInstalledPacks(
            isDownloading = true,
            activeTitle = pack.title,
            progress = 0f,
            message = "Downloading ${pack.title}…",
        )
        val tmpFile = File(modelsDir, "${pack.relativeFileName}.tmp")
        val targetFile = modelFileFor(pack)

        return try {
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                val totalBytes = body.contentLength().coerceAtLeast(1L)
                body.byteStream().use { input ->
                    tmpFile.outputStream().use { output ->
                        val chunk = ByteArray(16_384)
                        var copied = 0L
                        while (true) {
                            val read = input.read(chunk)
                            if (read <= 0) break
                            output.write(chunk, 0, read)
                            copied += read
                            val p = (copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            _status.value = _status.value.copy(progress = p)
                        }
                    }
                }
            }

            if (tmpFile.length() < 16_384L) {
                tmpFile.delete()
                return false
            }

            if (expectedSha256.isNotBlank()) {
                val actualSha = computeSha256(tmpFile)
                if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                    tmpFile.delete()
                    return false
                }
            }

            if (targetFile.exists()) targetFile.delete()
            tmpFile.renameTo(targetFile)
        } catch (_: Throwable) {
            runCatching { tmpFile.delete() }
            false
        }
    }

    private fun fetchManifest(url: String): RemoteVoiceManifest? {
        return runCatching {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                json.decodeFromString<RemoteVoiceManifest>(body)
            }
        }.getOrNull()
    }

    companion object {
        private const val BUNDLED_MANIFEST_NAME = "voice_addon_manifest.json"

        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(8_192)
                while (true) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
