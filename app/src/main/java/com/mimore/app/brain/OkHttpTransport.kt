package com.mimore.app.brain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provides Bearer token resolution, one-shot refresh on HTTP 401, and terminal session-expired callback.
 * Attached strictly to requests matching the configured Mimore backend host.
 */
interface BackendAuthInterceptorDelegate {
    fun backendHost(): String?
    suspend fun getAccessToken(forceRefresh: Boolean): String?
    suspend fun onSessionExpired()
}

private class BackendAuthRefreshInterceptor : Interceptor {
    private val refreshMutex = Mutex()

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val delegate = OkHttpTransport.authDelegate ?: return chain.proceed(original)
        val targetHost = delegate.backendHost()?.trim()?.lowercase().orEmpty()
        if (targetHost.isEmpty() || !original.url.host.equals(targetHost, ignoreCase = true)) {
            return chain.proceed(original)
        }
        if (original.header(HEADER_SKIP_AUTH) == "1") {
            val cleaned = original.newBuilder().removeHeader(HEADER_SKIP_AUTH).build()
            return chain.proceed(cleaned)
        }

        val currentAuthHeader = original.header("Authorization")
        val initialToken = if (currentAuthHeader.isNullOrBlank()) {
            runBlocking { delegate.getAccessToken(forceRefresh = false) }
        } else {
            currentAuthHeader.removePrefix("Bearer ").removePrefix("bearer ").trim()
        }

        val requestToSend = if (!initialToken.isNullOrBlank() && currentAuthHeader.isNullOrBlank()) {
            original.newBuilder().header("Authorization", "Bearer $initialToken").build()
        } else {
            original
        }

        val response = chain.proceed(requestToSend)
        if (response.code != 401 || initialToken.isNullOrBlank() || original.header(HEADER_AUTH_RETRIED) == "1") {
            return response
        }

        // Only retry once on 401 after forcing a fresh token.
        val refreshedToken = runBlocking {
            refreshMutex.withLock {
                delegate.getAccessToken(forceRefresh = true)
            }
        }
        if (refreshedToken.isNullOrBlank()) {
            // Do not close response here so callers can safely read the 401 body.
            return response
        }

        response.close()
        val retried = requestToSend.newBuilder()
            .header("Authorization", "Bearer $refreshedToken")
            .header(HEADER_AUTH_RETRIED, "1")
            .build()
        val retryResponse = chain.proceed(retried)
        if (retryResponse.code == 401) {
            runBlocking { delegate.onSessionExpired() }
        }
        return retryResponse
    }

    companion object {
        const val HEADER_AUTH_RETRIED = "X-Mimore-Auth-Retried"
        const val HEADER_SKIP_AUTH = "X-Mimore-Skip-Auth"
    }
}

@Singleton
class OkHttpTransport @Inject constructor() : HttpTransport {

    private val client: OkHttpClient = sharedClient

    fun openWebSocket(
        url: String,
        headers: Map<String, String> = emptyMap(),
        listener: WebSocketListener,
    ): WebSocket {
        val builder = Request.Builder().url(url)
        for ((key, value) in headers) {
            builder.header(key, value)
        }
        return client.newWebSocket(builder.build(), listener)
    }

    override suspend fun getJson(
        url: String,
        headers: Map<String, String>,
    ): HttpResult = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .get()
        for ((key, value) in headers) {
            builder.header(key, value)
        }
        client.newCall(builder.build()).execute().use { response ->
            HttpResult(
                statusCode = response.code,
                body = response.body?.string().orEmpty(),
            )
        }
    }

    override suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        jsonBody: String,
    ): HttpResult = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")

        for ((key, value) in headers) {
            builder.header(key, value)
        }

        client.newCall(builder.build()).execute().use { response ->
            HttpResult(
                statusCode = response.code,
                body = response.body?.string().orEmpty(),
            )
        }
    }

    override suspend fun postMultipartAudio(
        url: String,
        headers: Map<String, String>,
        audioBytes: ByteArray,
        filename: String,
        mimeType: String,
        fields: Map<String, String>,
    ): HttpResult = withContext(Dispatchers.IO) {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
        for ((key, value) in fields) {
            multipart.addFormDataPart(key, value)
        }
        multipart.addFormDataPart(
            "audio",
            filename,
            audioBytes.toRequestBody(mimeType.toMediaType()),
        )

        val builder = Request.Builder()
            .url(url)
            .post(multipart.build())
        for ((key, value) in headers) {
            builder.header(key, value)
        }

        client.newCall(builder.build()).execute().use { response ->
            HttpResult(
                statusCode = response.code,
                body = response.body?.string().orEmpty(),
            )
        }
    }

    override suspend fun postBinary(
        url: String,
        headers: Map<String, String>,
        jsonBody: String,
    ): HttpBinaryResult = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")

        for ((key, value) in headers) {
            builder.header(key, value)
        }

        client.newCall(builder.build()).execute().use { response ->
            val ct = response.header("Content-Type").orEmpty()
            if (response.isSuccessful) {
                HttpBinaryResult(
                    statusCode = response.code,
                    contentType = ct,
                    bytes = response.body?.bytes() ?: ByteArray(0),
                )
            } else {
                HttpBinaryResult(
                    statusCode = response.code,
                    contentType = ct,
                    bytes = ByteArray(0),
                    errorText = response.body?.string().orEmpty(),
                )
            }
        }
    }

    override suspend fun openBinaryStream(
        url: String,
        headers: Map<String, String>,
        jsonBody: String,
    ): HttpStreamResult = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")

        for ((key, value) in headers) {
            builder.header(key, value)
        }

        val call = client.newCall(builder.build())
        val response = call.execute()
        val ct = response.header("Content-Type").orEmpty()
        val provider = response.header("X-Mimore-Voice-Provider").orEmpty()
        if (response.isSuccessful) {
            val body = response.body
            if (body == null) {
                response.close()
                HttpStreamResult(
                    statusCode = 502,
                    contentType = ct,
                    voiceProvider = provider,
                    errorText = "Empty streaming response body",
                )
            } else {
                HttpStreamResult(
                    statusCode = response.code,
                    contentType = ct,
                    voiceProvider = provider,
                    stream = body.byteStream(),
                    cancelAndClose = {
                        runCatching { call.cancel() }
                        runCatching { response.close() }
                    },
                )
            }
        } else {
            val err = response.use { it.body?.string().orEmpty() }
            HttpStreamResult(
                statusCode = response.code,
                contentType = ct,
                voiceProvider = provider,
                errorText = err,
            )
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SHARED_POOL = ConnectionPool(5, 5, TimeUnit.MINUTES)

        @Volatile
        var authDelegate: BackendAuthInterceptorDelegate? = null

        fun extractHost(baseUrl: String): String? = runCatching {
            URI(baseUrl.trim()).host?.takeIf { it.isNotBlank() }
        }.getOrNull()

        val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(SHARED_POOL)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .callTimeout(35, TimeUnit.SECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .addInterceptor(BackendAuthRefreshInterceptor())
                .build()
        }
    }
}
