package com.mimore.app.context

import com.mimore.app.brain.OkHttpTransport
import com.mimore.app.data.auth.NeonAuthClient
import com.mimore.app.data.prefs.SecurePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ContextApiClient @Inject constructor(
    private val securePreferences: SecurePreferences,
    private val authClient: NeonAuthClient,
) {
    private val client = OkHttpTransport.sharedClient
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    internal val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    suspend fun fetchStatus(): Result<ContextStatusSnapshot> = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveEndpointAndAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to sync Mimore Context."))
        runCatching {
            val tz = ZoneId.systemDefault().id
            val req = buildBaseRequest("$baseUrl/context/status?timezone=$tz", token, clientToken, tz)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(extractError(body, "Context status failed (HTTP ${resp.code})"))
                }
                json.decodeFromString<ContextStatusSnapshot>(body).copy(syncedWithServer = true)
            }
        }
    }

    suspend fun calibrate(
        sampleReplies: List<String> = emptyList(),
        pastedSamples: List<String> = emptyList(),
        refinement: String? = null,
        profileName: String? = null,
        profileId: String? = null,
        relationshipTone: String = "friend",
        existingProfile: TextingStyleProfile? = null,
    ): Result<ContextStatusSnapshot> = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveEndpointAndAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to calibrate Texting DNA."))
        val tz = ZoneId.systemDefault().id
        val payload = buildJsonObject {
            put("timezone", tz)
            put("relationshipTone", relationshipTone)
            if (!profileName.isNullOrBlank()) put("profileName", profileName)
            if (!profileId.isNullOrBlank()) put("profileId", profileId)
            if (!refinement.isNullOrBlank()) put("refinement", refinement)
            put("sampleReplies", buildJsonArray { sampleReplies.forEach { add(JsonPrimitive(it)) } })
            if (pastedSamples.isNotEmpty()) {
                put("pastedSamples", buildJsonArray { pastedSamples.forEach { add(JsonPrimitive(it)) } })
            }
            if (existingProfile != null) {
                put("existingProfile", json.encodeToJsonElement(TextingStyleProfile.serializer(), existingProfile))
            }
        }
        runCatching {
            val req = buildBaseRequest("$baseUrl/context/calibrate", token, clientToken, tz)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(extractError(body, "Calibration failed (HTTP ${resp.code})"))
                }
                json.decodeFromString<ContextStatusSnapshot>(body).copy(syncedWithServer = true)
            }
        }
    }

    suspend fun deleteProfile(profileId: String): Result<ContextStatusSnapshot> = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveEndpointAndAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in required."))
        val tz = ZoneId.systemDefault().id
        val payload = buildJsonObject {
            put("mode", "delete_profile")
            put("profileId", profileId)
            put("timezone", tz)
        }
        runCatching {
            val req = buildBaseRequest("$baseUrl/context/calibrate", token, clientToken, tz)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(extractError(body, "Could not delete profile (HTTP ${resp.code})"))
                }
                json.decodeFromString<ContextStatusSnapshot>(body).copy(syncedWithServer = true)
            }
        }
    }

    suspend fun sandboxTurn(
        styleProfile: TextingStyleProfile,
        relationshipTone: String,
        goal: String,
        transcript: List<ContextTranscriptMessage>,
        contactName: String = "Alex",
        relationshipProfile: ContextProfileRecord? = null,
    ): Result<ContextTurnDecision> = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveEndpointAndAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to try your twin."))
        val tz = ZoneId.systemDefault().id
        val payload = buildJsonObject {
            put("timezone", tz)
            put("goal", goal)
            put("contactName", contactName)
            put("relationshipTone", relationshipTone)
            put("styleProfile", json.encodeToJsonElement(TextingStyleProfile.serializer(), styleProfile))
            if (relationshipProfile != null) {
                put(
                    "relationshipProfile",
                    buildJsonObject {
                        put("relationship_tone", relationshipProfile.relationshipTone)
                        put(
                            "profile_json",
                            json.encodeToJsonElement(TextingStyleProfile.serializer(), relationshipProfile.profile),
                        )
                    },
                )
            }
            put(
                "transcript",
                JsonArray(
                    transcript.takeLast(14).map { msg ->
                        buildJsonObject {
                            put("speaker", msg.speaker)
                            put("text", msg.text)
                        }
                    },
                ),
            )
        }
        runCatching {
            val req = buildBaseRequest("$baseUrl/context/sandbox/turn", token, clientToken, tz)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(extractError(body, "Sandbox reply failed (HTTP ${resp.code})"))
                }
                json.decodeFromString<ContextTurnDecision>(body)
            }
        }
    }

    suspend fun whatsAppTurn(
        sessionId: String,
        styleProfile: TextingStyleProfile,
        relationshipProfile: ContextProfileRecord?,
        relationshipTone: String,
        goal: String,
        contactName: String,
        mode: ContextMode,
        transcript: List<ContextTranscriptMessage>,
        turnsUsed: Int,
    ): ContextTurnResult = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveEndpointAndAuth()
            ?: return@withContext ContextTurnResult.Failure("Sign in required.")
        val tz = ZoneId.systemDefault().id
        val payload = buildJsonObject {
            put("sessionId", sessionId)
            put("timezone", tz)
            put("goal", goal)
            put("contactName", contactName)
            put("relationshipTone", relationshipTone)
            put("mode", mode.wireValue)
            put("turnsUsed", turnsUsed)
            put("styleProfile", json.encodeToJsonElement(TextingStyleProfile.serializer(), styleProfile))
            if (relationshipProfile != null) {
                put(
                    "relationshipProfile",
                    buildJsonObject {
                        put("profile_id", relationshipProfile.profileId)
                        put("relationship_tone", relationshipProfile.relationshipTone)
                        put(
                            "profile_json",
                            json.encodeToJsonElement(TextingStyleProfile.serializer(), relationshipProfile.profile),
                        )
                    },
                )
            }
            put(
                "transcript",
                JsonArray(
                    transcript.takeLast(18).map { msg ->
                        buildJsonObject {
                            put("speaker", msg.speaker)
                            put("text", msg.text)
                            if (msg.timestamp.isNotBlank()) put("timestamp", msg.timestamp)
                        }
                    },
                ),
            )
        }
        runCatching {
            val req = buildBaseRequest("$baseUrl/context/whatsapp/turn", token, clientToken, tz)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 429) {
                    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                    return@use ContextTurnResult.QuotaExceeded(
                        message = obj?.get("error")?.jsonPrimitive?.contentOrNull
                            ?: "Daily Mimore Context limit reached.",
                        sessionsUsed = obj?.get("sessions_used")?.jsonPrimitive?.intOrNull ?: 2,
                        sessionsLimit = obj?.get("sessions_limit")?.jsonPrimitive?.intOrNull ?: 2,
                        resetsAt = obj?.get("resets_at")?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }
                if (!resp.isSuccessful) {
                    return@use ContextTurnResult.Failure(
                        extractError(body, "Draft failed (HTTP ${resp.code})"),
                    )
                }
                ContextTurnResult.Success(json.decodeFromString<ContextTurnDecision>(body))
            }
        }.getOrElse {
            ContextTurnResult.Failure(it.message ?: "Connection issue. Quota unchanged.")
        }
    }

    suspend fun confirmSent(
        sessionId: String,
        contactName: String,
        goal: String,
        mode: ContextMode,
    ): Result<ContextConfirmSentResponse> = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveEndpointAndAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in required."))
        val tz = ZoneId.systemDefault().id
        val payload = buildJsonObject {
            put("sessionId", sessionId)
            put("timezone", tz)
            put("contactName", contactName)
            put("goal", goal.take(120))
            put("mode", mode.wireValue)
        }
        runCatching {
            val req = buildBaseRequest("$baseUrl/context/whatsapp/confirm-sent", token, clientToken, tz)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(extractError(body, "Confirm sent failed (HTTP ${resp.code})"))
                }
                json.decodeFromString<ContextConfirmSentResponse>(body)
            }
        }
    }

    private suspend fun resolveEndpointAndAuth(): Triple<String, String, String>? {
        val cfg = securePreferences.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) return null
        val token = authClient.ensureFreshAccessToken()?.trim().orEmpty()
        if (token.isEmpty()) return null
        return Triple(baseUrl, token, cfg.clientAccessToken.trim())
    }

    private fun buildBaseRequest(url: String, token: String, clientToken: String, tz: String): Request.Builder =
        Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Mimore-Timezone", tz)
            .apply {
                if (clientToken.isNotEmpty()) {
                    addHeader("X-Mimore-Client-Token", clientToken)
                    addHeader("X-Mimore-Client-Key", clientToken)
                }
            }

    private fun extractError(body: String, fallback: String): String {
        val obj: JsonObject? = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        return obj?.get("error")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: fallback
    }
}
