package com.mimore.app.brain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OkHttpTransport @Inject constructor() : HttpTransport {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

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

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
