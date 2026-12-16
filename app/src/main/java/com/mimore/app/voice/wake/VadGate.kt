package com.mimore.app.voice.wake

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.mimore.app.voice.audio.PcmWavUtil
import java.nio.FloatBuffer
import java.nio.LongBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Stage 1 Voice Activity Detection Gate:
 * Uses Silero VAD ONNX session when silero_vad.onnx is downloaded, keeping CPU & battery
 * near zero during silence, and cleanly falls back to calibrated short-time energy + ZCR gating.
 */
@Singleton
class VadGate @Inject constructor(
    private val modelManager: VoiceModelManager,
) {
    private val lock = Any()
    private var ortEnv: OrtEnvironment? = null
    private var vadSession: OrtSession? = null
    private var vadState = FloatArray(2 * 1 * 128)
    private var ambientFloorRms = 140f

    val isNeuralVadLoaded: Boolean
        get() = vadSession != null

    fun ensureLoaded() {
        val modelFile = modelManager.modelFileFor(VoiceModelPack.SILERO_VAD)
        if (!modelFile.exists() || modelFile.length() < 16_384L) return
        synchronized(lock) {
            if (vadSession != null) return
            runCatching {
                val env = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(1)
                    setInterOpNumThreads(1)
                }
                ortEnv = env
                vadSession = env.createSession(modelFile.absolutePath, opts)
                vadState.fill(0f)
            }
        }
    }

    fun resetState() = synchronized(lock) {
        vadState.fill(0f)
        ambientFloorRms = 140f
    }

    /**
     * Evaluates a 16kHz PCM frame (ideally 512 samples = 32ms). Returns probability in [0f..1f]
     * and whether speech activity is detected above gate threshold.
     */
    fun isSpeechActive(samples: ShortArray, count: Int = samples.size, sensitivity: Float = 0.62f): Boolean {
        ensureLoaded()
        val session = vadSession
        val env = ortEnv
        if (session != null && env != null && count >= 512) {
            val prob = runSileroInference(env, session, samples, 512)
            if (prob != null) {
                val probThreshold = (0.68f - (sensitivity - 0.5f) * 0.35f).coerceIn(0.28f, 0.78f)
                return prob >= probThreshold
            }
        }
        return checkHeuristicSpeechGate(samples, count, sensitivity)
    }

    private fun runSileroInference(
        env: OrtEnvironment,
        session: OrtSession,
        samples: ShortArray,
        windowSize: Int,
    ): Float? = synchronized(lock) {
        return runCatching {
            val floatInput = FloatArray(windowSize) { i -> samples[i] / 32768f }
            val inputTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatInput), longArrayOf(1L, windowSize.toLong()))
            val srTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(16_000L)), longArrayOf(1L))
            val stateTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(vadState), longArrayOf(2L, 1L, 128L))

            inputTensor.use { inp ->
                srTensor.use { sr ->
                    stateTensor.use { st ->
                        val inputs = mapOf(
                            "input" to inp,
                            "sr" to sr,
                            "state" to st,
                        )
                        session.run(inputs).use { results ->
                            val outProb = (results[0].value as? Array<*>)
                                ?.firstOrNull() as? FloatArray
                            val newState = results[1].value as? Array<*>
                            if (newState != null) {
                                flattenStateInto(newState, vadState)
                            }
                            outProb?.firstOrNull()
                        }
                    }
                }
            }
        }.getOrNull()
    }

    private fun checkHeuristicSpeechGate(samples: ShortArray, count: Int, sensitivity: Float): Boolean {
        val (rms, _) = PcmWavUtil.computeRmsAndNorm(samples, count)
        var zcr = 0
        for (i in 1 until count) {
            if ((samples[i] >= 0) != (samples[i - 1] >= 0)) zcr++
        }
        val zcrRatio = zcr.toFloat() / count.coerceAtLeast(1)
        val threshold = (maxOf(290f, ambientFloorRms * 2.0f) * (1.25f - sensitivity * 0.45f)).coerceIn(210f, 950f)
        val isSpeechBandZcr = zcrRatio in 0.02f..0.48f
        val active = rms >= threshold && isSpeechBandZcr
        if (!active) {
            ambientFloorRms = (ambientFloorRms * 0.92f + rms * 0.08f).coerceIn(80f, 520f)
        }
        return active
    }

    private fun flattenStateInto(nested: Any, target: FloatArray) {
        var idx = 0
        val outer = nested as? Array<*> ?: return
        for (mid in outer) {
            val midArr = mid as? Array<*> ?: continue
            for (leaf in midArr) {
                val leafFloats = leaf as? FloatArray ?: continue
                for (v in leafFloats) {
                    if (idx < target.size) target[idx++] = v
                }
            }
        }
    }

    fun close() = synchronized(lock) {
        runCatching { vadSession?.close() }
        vadSession = null
    }
}
