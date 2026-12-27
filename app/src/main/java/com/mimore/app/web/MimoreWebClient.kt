package com.mimore.app.web

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.mimore.app.brain.OkHttpTransport
import com.mimore.app.brain.RunTelemetryCollector
import com.mimore.app.brain.RunTelemetrySummary
import com.mimore.app.data.auth.NeonAuthClient
import com.mimore.app.data.prefs.SecurePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MimoreWebClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val securePreferences: SecurePreferences,
    private val authClient: NeonAuthClient,
    private val telemetryCollector: RunTelemetryCollector,
) {
    private val client = OkHttpTransport.sharedClient
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    suspend fun fetchWebAnswer(
        query: String,
        cityHint: String = "",
        forceWeather: Boolean = false,
    ): Result<WebAnswerResponse> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Backend URL not configured."))
        }
        val token = authClient.ensureFreshAccessToken()
        val loc = if (forceWeather && cityHint.isBlank()) getLastKnownCoarseLocation() else null
        val payload = buildJsonObject {
            put("query", query)
            put("timezone", ZoneId.systemDefault().id)
            if (forceWeather) put("forceWeather", true)
            if (cityHint.isNotBlank()) put("city", cityHint)
            if (loc != null) {
                put("lat", loc.latitude)
                put("lon", loc.longitude)
            }
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/web/answer")
                .apply {
                    if (!token.isNullOrBlank()) addHeader("Authorization", "Bearer $token")
                    val clientToken = cfg.clientAccessToken.trim()
                    if (clientToken.isNotEmpty()) {
                        addHeader("X-Mimore-Client-Token", clientToken)
                        addHeader("X-Mimore-Client-Key", clientToken)
                    }
                }
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = "HTTP ${resp.code}: ${body.take(240)}"
                    Log.w("MimoreWebClient", "/web/answer failed -> $detail")
                    telemetryCollector.record(
                        RunTelemetrySummary(
                            taskId = System.currentTimeMillis(),
                            perceptionMode = "LIVE_INFO",
                            providerUsed = "ERROR",
                            stepCount = 0,
                            avgStepMs = 0L,
                            totalMs = 0L,
                            loopGuardTriggers = 0,
                            outcome = "FAILED",
                            failoverReason = "/web/answer $detail",
                            goal = query,
                        ),
                    )
                    throw IllegalStateException("Web lookup failed (HTTP ${resp.code})")
                }
                val parsed = json.decodeFromString<WebAnswerResponse>(body).copy(query = query)
                if (!parsed.billable || parsed.providerUsed == "fallback_link") {
                    Log.w("MimoreWebClient", "/web/answer fallback -> provider=${parsed.providerUsed} summary=${parsed.summary}")
                    telemetryCollector.record(
                        RunTelemetrySummary(
                            taskId = System.currentTimeMillis(),
                            perceptionMode = "LIVE_INFO",
                            providerUsed = parsed.providerUsed,
                            stepCount = 0,
                            avgStepMs = 0L,
                            totalMs = 0L,
                            loopGuardTriggers = 0,
                            outcome = "FALLBACK",
                            failoverReason = parsed.summary.take(180),
                            goal = query,
                        ),
                    )
                }
                parsed
            }
        }
    }

    suspend fun requestBrowserStep(
        goal: String,
        domState: String,
        recentActions: List<String>,
        step: Int,
        maxSteps: Int,
    ): BrowserStepResult = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return@withContext BrowserStepResult(false, error = "Backend URL not configured.")
        }
        val token = authClient.ensureFreshAccessToken()
        val payload = buildJsonObject {
            put("goal", goal)
            put("domState", domState.take(6500))
            put("step", step)
            put("maxSteps", maxSteps)
            put(
                "recentActions",
                buildJsonArray {
                    recentActions.takeLast(6).forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                },
            )
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/web/step")
                .apply {
                    if (!token.isNullOrBlank()) addHeader("Authorization", "Bearer $token")
                    val clientToken = cfg.clientAccessToken.trim()
                    if (clientToken.isNotEmpty()) {
                        addHeader("X-Mimore-Client-Token", clientToken)
                        addHeader("X-Mimore-Client-Key", clientToken)
                    }
                }
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use BrowserStepResult(false, error = "Browser step failed (HTTP ${resp.code})")
                }
                val root = json.decodeFromString<kotlinx.serialization.json.JsonObject>(body)
                val actObj = root["action"]?.jsonObject
                    ?: return@use BrowserStepResult(false, error = "Missing action in response")
                val action = BrowserStepAction(
                    thought = actObj["thought"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    action = actObj["action"]?.jsonPrimitive?.contentOrNull ?: "done",
                    nodeId = actObj["node_id"]?.jsonPrimitive?.intOrNull
                        ?: actObj["node_id"]?.jsonPrimitive?.contentOrNull?.trimStart('#')?.toIntOrNull(),
                    text = actObj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    url = actObj["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    direction = actObj["direction"]?.jsonPrimitive?.contentOrNull ?: "down",
                    submit = actObj["submit"]?.jsonPrimitive?.booleanOrNull ?: true,
                    finalAnswer = actObj["final_answer"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
                BrowserStepResult(
                    ok = true,
                    providerUsed = root["providerUsed"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    action = action,
                )
            }
        }.getOrElse { BrowserStepResult(false, error = it.message ?: "Network error") }
    }

    @SuppressLint("MissingPermission")
    private fun getLastKnownCoarseLocation(): Location? {
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasCoarse && !hasFine) return null
        return runCatching {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
            val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
            providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
        }.getOrNull()
    }
}
