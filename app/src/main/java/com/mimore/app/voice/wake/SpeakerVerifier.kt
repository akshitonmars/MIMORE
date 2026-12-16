package com.mimore.app.voice.wake

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.data.prefs.VoiceMatchStrictness
import com.mimore.app.voice.audio.PcmWavUtil
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

data class AmbientNoiseReport(
    val rms: Float,
    val isQuietEnough: Boolean,
    val label: String,
)

data class SpeakerMatchResult(
    val matched: Boolean,
    val similarity: Float,
    val threshold: Float,
    val latencyMs: Long,
)

data class VoiceprintEnrollResult(
    val success: Boolean,
    val consistencyScore: Float,
    val message: String,
)

/**
 * Stage 3 Local Voice Match (<50ms on-device, 100% local — embeddings NEVER leave the device).
 * Uses ONNX Runtime WeSpeaker embedding when speaker_wespeaker.onnx is downloaded,
 * with a fast zero-dependency 48-dim spectral/filterbank acoustic embedding fallback.
 */
@Singleton
class SpeakerVerifier @Inject constructor(
    private val modelManager: VoiceModelManager,
    private val securePreferences: SecurePreferences,
) {
    private val lock = Any()
    private var speakerSession: OrtSession? = null
    private var ortEnv: OrtEnvironment? = null

    fun ensureLoaded() {
        val modelFile = modelManager.modelFileFor(VoiceModelPack.SPEAKER_EMBEDDING)
        if (!modelFile.exists() || modelFile.length() < 16_384L) return
        synchronized(lock) {
            if (speakerSession != null) return
            runCatching {
                val env = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(1)
                    setInterOpNumThreads(1)
                }
                ortEnv = env
                speakerSession = env.createSession(modelFile.absolutePath, opts)
            }
        }
    }

    fun checkAmbientNoise(samples: ShortArray, count: Int = samples.size): AmbientNoiseReport {
        val (rms, _) = PcmWavUtil.computeRmsAndNorm(samples, count)
        val quiet = rms < 620f
        val label = when {
            rms < 320f -> "Quiet room — clear sample"
            rms < 620f -> "Moderate room tone — usable"
            else -> "Background noise detected — move closer to mic"
        }
        return AmbientNoiseReport(rms = rms, isQuietEnough = quiet, label = label)
    }

    fun enrollFromSamples(sampleRecordings: List<ShortArray>): VoiceprintEnrollResult {
        if (sampleRecordings.size < 4) {
            return VoiceprintEnrollResult(false, 0f, "Please record all 4 'Hey Mimore' samples.")
        }
        val embeddings = sampleRecordings.mapNotNull { extractEmbedding(it) }
        if (embeddings.size < 4) {
            return VoiceprintEnrollResult(false, 0f, "One of the samples was too quiet. Try speaking clearly.")
        }

        val centroid = averageAndNormalize(embeddings)
        if (centroid.isEmpty()) {
            return VoiceprintEnrollResult(false, 0f, "Could not build voiceprint. Please try again.")
        }

        val sims = embeddings.map { cosineSimilarity(it, centroid) }
        val minSim = sims.minOrNull() ?: 0f
        if (minSim < 0.45f) {
            return VoiceprintEnrollResult(
                false,
                minSim,
                "Samples varied too much (${(minSim * 100).toInt()}% match). Re-record calmly at steady distance.",
            )
        }

        securePreferences.saveVoiceprintEmbedding(centroid)
        return VoiceprintEnrollResult(
            success = true,
            consistencyScore = sims.average().toFloat(),
            message = "Personal voiceprint saved locally on your device.",
        )
    }

    fun verifySpeaker(
        utteranceSamples: ShortArray,
        strictness: VoiceMatchStrictness,
    ): SpeakerMatchResult {
        val started = System.currentTimeMillis()
        val enrolled = securePreferences.getVoiceprintEmbedding()
        if (enrolled == null || enrolled.isEmpty()) {
            // Voiceprint not yet enrolled -> pass cleanly if Voice Match hasn't been enrolled yet.
            return SpeakerMatchResult(
                matched = true,
                similarity = 1.0f,
                threshold = strictness.threshold,
                latencyMs = System.currentTimeMillis() - started,
            )
        }

        val probe = extractEmbedding(utteranceSamples) ?: return SpeakerMatchResult(
            matched = false,
            similarity = 0f,
            threshold = strictness.threshold,
            latencyMs = System.currentTimeMillis() - started,
        )

        val sim = if (probe.size == enrolled.size) {
            cosineSimilarity(probe, enrolled)
        } else {
            // Model pack dimension mismatch (e.g. user downloaded ONNX model after heuristic enrollment)
            0.0f
        }
        val elapsed = System.currentTimeMillis() - started
        return SpeakerMatchResult(
            matched = sim >= strictness.threshold,
            similarity = sim,
            threshold = strictness.threshold,
            latencyMs = elapsed,
        )
    }

    internal fun extractEmbedding(samples: ShortArray): FloatArray? {
        if (samples.size < 3200) return null
        ensureLoaded()
        val session = speakerSession
        val env = ortEnv
        if (session != null && env != null) {
            val neural = extractWeSpeakerEmbedding(env, session, samples)
            if (neural != null && neural.isNotEmpty()) return neural
        }
        return extractSpectralProfileEmbedding(samples)
    }

    private fun extractWeSpeakerEmbedding(
        env: OrtEnvironment,
        session: OrtSession,
        samples: ShortArray,
    ): FloatArray? = synchronized(lock) {
        return runCatching {
            val fbank = computeMelFilterbankFrames(samples, numBands = 80)
            if (fbank.isEmpty()) return@runCatching null
            val frames = fbank.size
            val flat = FloatArray(frames * 80)
            for (t in 0 until frames) {
                fbank[t].copyInto(flat, t * 80)
            }
            val inputName = session.inputNames.firstOrNull() ?: "feats"
            val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(flat), longArrayOf(1L, frames.toLong(), 80L))
            tensor.use { t ->
                session.run(mapOf(inputName to t)).use { res ->
                    val raw = res[0].value
                    val vec = when (raw) {
                        is Array<*> -> (raw.firstOrNull() as? FloatArray)
                        is FloatArray -> raw
                        else -> null
                    }
                    vec?.let { l2Normalize(it) }
                }
            }
        }.getOrNull()
    }

    companion object {
        private const val ACOUSTIC_DIM = 48

        internal fun l2Normalize(vec: FloatArray): FloatArray {
            if (vec.isEmpty()) return vec
            var normSq = 0.0
            for (v in vec) normSq += v * v
            if (normSq <= 1e-12) return vec
            val inv = (1.0 / sqrt(normSq)).toFloat()
            return FloatArray(vec.size) { i -> vec[i] * inv }
        }

        internal fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
            var dot = 0.0
            var na = 0.0
            var nb = 0.0
            for (i in a.indices) {
                dot += a[i] * b[i]
                na += a[i] * a[i]
                nb += b[i] * b[i]
            }
            val denom = sqrt(na) * sqrt(nb)
            if (denom <= 1e-12) return 0f
            return (dot / denom).toFloat().coerceIn(-1f, 1f)
        }

        internal fun averageAndNormalize(embeddings: List<FloatArray>): FloatArray {
            val dim = embeddings.firstOrNull()?.size ?: return FloatArray(0)
            if (dim == 0 || embeddings.any { it.size != dim }) return FloatArray(0)
            val sum = FloatArray(dim)
            for (emb in embeddings) {
                for (i in 0 until dim) sum[i] += emb[i]
            }
            val n = embeddings.size.toFloat()
            for (i in 0 until dim) sum[i] /= n
            return l2Normalize(sum)
        }

        /**
         * Fast (<8ms) zero-dependency speaker-discriminative 48-d log-Mel + delta spectral profile
         * computed exclusively over active voiced frames.
         */
        internal fun extractSpectralProfileEmbedding(samples: ShortArray): FloatArray? {
            val frames = computeMelFilterbankFrames(samples, numBands = 24)
            if (frames.size < 4) return null

            // Select voiced frames using min-max spread gate (handles negative log-Mel sums cleanly)
            val frameEnergies = FloatArray(frames.size) { t -> frames[t].sum() }
            val minE = frameEnergies.minOrNull() ?: 0f
            val maxE = frameEnergies.maxOrNull() ?: 0f
            val energyGate = minE + (maxE - minE) * 0.20f
            val activeIndices = frames.indices.filter { frameEnergies[it] >= energyGate }
            if (activeIndices.size < 3) return null

            val meanVec = FloatArray(24)
            for (idx in activeIndices) {
                val f = frames[idx]
                for (b in 0 until 24) meanVec[b] += f[b]
            }
            for (b in 0 until 24) meanVec[b] /= activeIndices.size.toFloat()

            // Subtract per-utterance spectral tilt mean for channel invariance, track std + tilt
            val centeredMean = meanVec.average().toFloat()
            val out = FloatArray(ACOUSTIC_DIM)
            for (b in 0 until 24) {
                out[b] = meanVec[b] - centeredMean
            }
            // Std deviation across voiced frames captures vocal tract formant dispersion
            for (idx in activeIndices) {
                val f = frames[idx]
                for (b in 0 until 24) {
                    val d = f[b] - meanVec[b]
                    out[24 + b] += d * d
                }
            }
            for (b in 0 until 24) {
                out[24 + b] = sqrt((out[24 + b] / activeIndices.size.toFloat()).coerceAtLeast(0f))
            }
            return l2Normalize(out)
        }

        private fun computeMelFilterbankFrames(samples: ShortArray, numBands: Int): List<FloatArray> {
            val winSize = 400 // 25ms @ 16kHz
            val hop = 160 // 10ms
            if (samples.size < winSize) return emptyList()

            val window = FloatArray(winSize) { n ->
                (0.54 - 0.46 * cos(2.0 * PI * n / (winSize - 1))).toFloat()
            }
            val fftSize = 512
            val freqStep = 16_000.0 / fftSize
            val melLow = hzToMel(85.0)
            val melHigh = hzToMel(7600.0)
            val melPoints = DoubleArray(numBands + 2) { m ->
                melToHz(melLow + (melHigh - melLow) * m / (numBands + 1))
            }
            val binPoints = IntArray(numBands + 2) { m ->
                (melPoints[m] / freqStep).toInt().coerceIn(1, fftSize / 2 - 1)
            }

            // Cosine/sine lookup for fast real DFT over 257 bins (<=128 max samples capped to keep CPU tiny)
            val frames = ArrayList<FloatArray>(samples.size / hop)
            val maxFrames = 140
            val stride = ((samples.size - winSize) / hop / maxFrames).coerceAtLeast(1)

            var pos = 0
            while (pos + winSize <= samples.size) {
                val re = FloatArray(fftSize)
                val im = FloatArray(fftSize)
                for (i in 0 until winSize) {
                    val preEmph = if (i > 0) samples[pos + i] - 0.97f * samples[pos + i - 1] else samples[pos + i].toFloat()
                    re[i] = (preEmph / 32768f) * window[i]
                }
                fftRadix2(re, im)

                val power = FloatArray(fftSize / 2) { k -> re[k] * re[k] + im[k] * im[k] }
                val melVec = FloatArray(numBands)
                for (m in 1..numBands) {
                    val left = binPoints[m - 1]
                    val center = binPoints[m]
                    val right = binPoints[m + 1]
                    var energy = 1e-6f
                    for (k in left..center) {
                        val w = if (center > left) (k - left).toFloat() / (center - left) else 1f
                        energy += power[k] * w
                    }
                    for (k in center..right) {
                        val w = if (right > center) (right - k).toFloat() / (right - center) else 1f
                        energy += power[k] * w
                    }
                    melVec[m - 1] = ln(energy.toDouble()).toFloat()
                }
                frames += melVec
                pos += hop * stride
            }
            return frames
        }

        private fun hzToMel(hz: Double): Double = 2595.0 * kotlin.math.log10(1.0 + hz / 700.0)
        private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

        private fun fftRadix2(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2.0 * PI / len
                val wLenRe = cos(ang).toFloat()
                val wLenIm = kotlin.math.sin(ang).toFloat()
                var i = 0
                while (i < n) {
                    var wRe = 1f
                    var wIm = 0f
                    for (k in 0 until len / 2) {
                        val uRe = re[i + k]
                        val uIm = im[i + k]
                        val vRe = re[i + k + len / 2] * wRe - im[i + k + len / 2] * wIm
                        val vIm = re[i + k + len / 2] * wIm + im[i + k + len / 2] * wRe
                        re[i + k] = uRe + vRe
                        im[i + k] = uIm + vIm
                        re[i + k + len / 2] = uRe - vRe
                        im[i + k + len / 2] = uIm - vIm
                        val nextWRe = wRe * wLenRe - wIm * wLenIm
                        wIm = wRe * wLenIm + wIm * wLenRe
                        wRe = nextWRe
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}
