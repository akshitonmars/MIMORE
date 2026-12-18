package com.mimore.app.voice.live

import com.mimore.app.brain.LiveSessionConfig
import com.mimore.app.brain.OkHttpTransport
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

sealed interface LiveVoiceEvent {
    data object Connected : LiveVoiceEvent
    data object SetupComplete : LiveVoiceEvent
    data class AudioChunk(val pcmBytes: ByteArray, val sampleRateHz: Int) : LiveVoiceEvent
    data class InputTranscript(val text: String, val isFinal: Boolean = false) : LiveVoiceEvent
    data class OutputTranscript(val text: String) : LiveVoiceEvent
    data class ToolCall(val callId: String, val name: String, val argsJson: String) : LiveVoiceEvent
    data object Interrupted : LiveVoiceEvent
    data object TurnComplete : LiveVoiceEvent
    data class SessionResumed(val handle: String) : LiveVoiceEvent
    data class Failure(val reason: String, val code: Int = 0) : LiveVoiceEvent
    data object Closed : LiveVoiceEvent
}

interface LiveVoiceTransport {
    val events: Flow<LiveVoiceEvent>
    fun connect(config: LiveSessionConfig)
    fun sendAudioChunk(pcmBytes: ByteArray, sampleRateHz: Int)
    fun sendTextTurn(text: String)
    fun sendToolResult(callId: String, name: String, resultJson: JsonObject)
    fun sendInterruptSignal()
    fun close()
}

/**
 * Modular live bidirectional voice client supporting Gemini Live (BidiGenerateContentConstrained)
 * and OpenAI Realtime (v1/realtime) through a unified transport abstraction.
 */
@Singleton
class LiveVoiceSessionClient @Inject constructor(
    private val okHttpTransport: OkHttpTransport,
) {
    @Volatile
    private var activeTransport: LiveVoiceTransport? = null

    @Volatile
    private var activeProvider: String = ""

    fun startSession(config: LiveSessionConfig): LiveVoiceTransport {
        closeSession()
        val transport: LiveVoiceTransport = if (config.provider.equals("openai_realtime", ignoreCase = true)) {
            OpenAiRealtimeTransport(okHttpTransport)
        } else {
            GeminiLiveTransport(okHttpTransport)
        }
        activeTransport = transport
        activeProvider = config.provider
        transport.connect(config)
        return transport
    }

    fun currentTransport(): LiveVoiceTransport? = activeTransport
    fun currentProvider(): String = activeProvider

    fun closeSession() {
        runCatching { activeTransport?.close() }
        activeTransport = null
        activeProvider = ""
    }
}

internal class GeminiLiveTransport(
    private val okHttpTransport: OkHttpTransport,
) : LiveVoiceTransport {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val eventChannel = Channel<LiveVoiceEvent>(Channel.UNLIMITED)
    override val events: Flow<LiveVoiceEvent> = eventChannel.receiveAsFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var closedManually: Boolean = false

    override fun connect(config: LiveSessionConfig) {
        closedManually = false
        webSocket = okHttpTransport.openWebSocket(
            url = config.websocketUrl,
            listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    eventChannel.trySend(LiveVoiceEvent.Connected)
                    val setupPayload = buildJsonObject {
                        put(
                            "setup",
                            buildJsonObject {
                                put("model", config.model)
                            },
                        )
                    }.toString()
                    webSocket.send(setupPayload)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleServerPayload(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleServerPayload(bytes.utf8())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (!closedManually && code != 1000) {
                        eventChannel.trySend(LiveVoiceEvent.Failure(reason.ifBlank { "Live socket closed ($code)" }, code))
                    } else {
                        eventChannel.trySend(LiveVoiceEvent.Closed)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!closedManually) {
                        eventChannel.trySend(
                            LiveVoiceEvent.Failure(
                                t.message ?: "Live connection error",
                                response?.code ?: 0,
                            ),
                        )
                    }
                }
            },
        )
    }

    override fun sendAudioChunk(pcmBytes: ByteArray, sampleRateHz: Int) {
        if (pcmBytes.isEmpty() || closedManually) return
        val b64 = Base64.getEncoder().encodeToString(pcmBytes)
        val payload = buildJsonObject {
            put(
                "realtimeInput",
                buildJsonObject {
                    put(
                        "audio",
                        buildJsonObject {
                            put("mimeType", "audio/pcm;rate=$sampleRateHz")
                            put("data", b64)
                        },
                    )
                },
            )
        }.toString()
        webSocket?.send(payload)
    }

    override fun sendTextTurn(text: String) {
        if (text.isBlank() || closedManually) return
        val payload = buildJsonObject {
            put(
                "clientContent",
                buildJsonObject {
                    put(
                        "turns",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put(
                                        "parts",
                                        buildJsonArray {
                                            add(buildJsonObject { put("text", text) })
                                        },
                                    )
                                },
                            )
                        },
                    )
                    put("turnComplete", true)
                },
            )
        }.toString()
        webSocket?.send(payload)
    }

    override fun sendToolResult(callId: String, name: String, resultJson: JsonObject) {
        if (closedManually) return
        val payload = buildJsonObject {
            put(
                "toolResponse",
                buildJsonObject {
                    put(
                        "functionResponses",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("id", callId)
                                    put("name", name)
                                    put(
                                        "response",
                                        buildJsonObject {
                                            put("output", resultJson)
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }.toString()
        webSocket?.send(payload)
    }

    override fun sendInterruptSignal() {
        // Gemini Live handles barge-in automatically when new audio frames stream via realtimeInput.
    }

    override fun close() {
        closedManually = true
        runCatching { webSocket?.close(1000, "Session ended") }
        webSocket = null
        eventChannel.trySend(LiveVoiceEvent.Closed)
    }

    internal fun handleServerPayload(rawJson: String) {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return

        if (root.containsKey("setupComplete")) {
            eventChannel.trySend(LiveVoiceEvent.SetupComplete)
        }

        root["sessionResumptionUpdate"]?.jsonObject?.get("newHandle")?.jsonPrimitive?.content?.let { handle ->
            if (handle.isNotBlank()) {
                eventChannel.trySend(LiveVoiceEvent.SessionResumed(handle))
            }
        }

        root["serverContent"]?.jsonObject?.let { sc ->
            if (sc["interrupted"]?.jsonPrimitive?.booleanOrNull == true) {
                eventChannel.trySend(LiveVoiceEvent.Interrupted)
            }

            sc["inputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.content?.let { txt ->
                if (txt.isNotBlank()) {
                    eventChannel.trySend(LiveVoiceEvent.InputTranscript(txt, isFinal = false))
                }
            }

            sc["outputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.content?.let { txt ->
                if (txt.isNotBlank()) {
                    eventChannel.trySend(LiveVoiceEvent.OutputTranscript(txt))
                }
            }

            sc["modelTurn"]?.jsonObject?.get("parts")?.jsonArray?.forEach { elem ->
                val partObj = elem.jsonObject
                val inline = (partObj["inlineData"] ?: partObj["inline_data"])?.jsonObject
                val b64 = inline?.get("data")?.jsonPrimitive?.content
                if (!b64.isNullOrBlank()) {
                    val mime = (inline["mimeType"] ?: inline["mime_type"])?.jsonPrimitive?.content.orEmpty()
                    val rate = Regex("""rate=(\d+)""", RegexOption.IGNORE_CASE).find(mime)
                        ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 24_000
                    val pcm = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                    if (pcm != null && pcm.isNotEmpty()) {
                        eventChannel.trySend(LiveVoiceEvent.AudioChunk(pcm, rate))
                    }
                }
            }

            if (sc["turnComplete"]?.jsonPrimitive?.booleanOrNull == true) {
                eventChannel.trySend(LiveVoiceEvent.TurnComplete)
            }
        }

        root["toolCall"]?.jsonObject?.get("functionCalls")?.jsonArray?.forEach { elem ->
            val fn = elem.jsonObject
            val id = fn["id"]?.jsonPrimitive?.content.orEmpty()
            val name = fn["name"]?.jsonPrimitive?.content.orEmpty()
            val args = fn["args"]?.toString() ?: "{}"
            if (name.isNotBlank()) {
                eventChannel.trySend(LiveVoiceEvent.ToolCall(id, name, args))
            }
        }
    }
}

internal class OpenAiRealtimeTransport(
    private val okHttpTransport: OkHttpTransport,
) : LiveVoiceTransport {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val eventChannel = Channel<LiveVoiceEvent>(Channel.UNLIMITED)
    override val events: Flow<LiveVoiceEvent> = eventChannel.receiveAsFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var closedManually: Boolean = false

    private val pendingToolArgs = mutableMapOf<String, StringBuilder>()
    private val pendingToolNames = mutableMapOf<String, String>()

    override fun connect(config: LiveSessionConfig) {
        closedManually = false
        val headers = buildMap {
            if (config.ephemeralToken.isNotBlank()) {
                put("Authorization", "Bearer ${config.ephemeralToken}")
            }
        }
        webSocket = okHttpTransport.openWebSocket(
            url = config.websocketUrl,
            headers = headers,
            listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    eventChannel.trySend(LiveVoiceEvent.Connected)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleServerPayload(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleServerPayload(bytes.utf8())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (!closedManually && code != 1000) {
                        eventChannel.trySend(LiveVoiceEvent.Failure(reason.ifBlank { "Realtime socket closed ($code)" }, code))
                    } else {
                        eventChannel.trySend(LiveVoiceEvent.Closed)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!closedManually) {
                        eventChannel.trySend(
                            LiveVoiceEvent.Failure(t.message ?: "Realtime connection error", response?.code ?: 0),
                        )
                    }
                }
            },
        )
    }

    override fun sendAudioChunk(pcmBytes: ByteArray, sampleRateHz: Int) {
        if (pcmBytes.isEmpty() || closedManually) return
        val b64 = Base64.getEncoder().encodeToString(pcmBytes)
        val payload = buildJsonObject {
            put("type", "input_audio_buffer.append")
            put("audio", b64)
        }.toString()
        webSocket?.send(payload)
    }

    override fun sendTextTurn(text: String) {
        if (text.isBlank() || closedManually) return
        val itemCreate = buildJsonObject {
            put("type", "conversation.item.create")
            put(
                "item",
                buildJsonObject {
                    put("type", "message")
                    put("role", "user")
                    put(
                        "content",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("type", "input_text")
                                    put("text", text)
                                },
                            )
                        },
                    )
                },
            )
        }.toString()
        webSocket?.send(itemCreate)
        webSocket?.send(buildJsonObject { put("type", "response.create") }.toString())
    }

    override fun sendToolResult(callId: String, name: String, resultJson: JsonObject) {
        if (closedManually) return
        val outEvent = buildJsonObject {
            put("type", "conversation.item.create")
            put(
                "item",
                buildJsonObject {
                    put("type", "function_call_output")
                    put("call_id", callId)
                    put("output", resultJson.toString())
                },
            )
        }.toString()
        webSocket?.send(outEvent)
        webSocket?.send(buildJsonObject { put("type", "response.create") }.toString())
    }

    override fun sendInterruptSignal() {
        if (closedManually) return
        webSocket?.send(buildJsonObject { put("type", "response.cancel") }.toString())
        webSocket?.send(buildJsonObject { put("type", "output_audio_buffer.clear") }.toString())
    }

    override fun close() {
        closedManually = true
        runCatching { webSocket?.close(1000, "Session ended") }
        webSocket = null
        eventChannel.trySend(LiveVoiceEvent.Closed)
    }

    internal fun handleServerPayload(rawJson: String) {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return
        val type = root["type"]?.jsonPrimitive?.content.orEmpty()

        when (type) {
            "session.created", "session.updated" -> {
                eventChannel.trySend(LiveVoiceEvent.SetupComplete)
            }
            "input_audio_buffer.speech_started" -> {
                eventChannel.trySend(LiveVoiceEvent.Interrupted)
            }
            "response.output_audio.delta", "response.audio.delta" -> {
                val b64 = root["delta"]?.jsonPrimitive?.content
                if (!b64.isNullOrBlank()) {
                    val pcm = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                    if (pcm != null && pcm.isNotEmpty()) {
                        eventChannel.trySend(LiveVoiceEvent.AudioChunk(pcm, 24_000))
                    }
                }
            }
            "response.output_audio_transcript.delta", "response.audio_transcript.delta" -> {
                root["delta"]?.jsonPrimitive?.content?.let { txt ->
                    if (txt.isNotEmpty()) eventChannel.trySend(LiveVoiceEvent.OutputTranscript(txt))
                }
            }
            "conversation.item.input_audio_transcription.completed" -> {
                root["transcript"]?.jsonPrimitive?.content?.let { txt ->
                    if (txt.isNotBlank()) eventChannel.trySend(LiveVoiceEvent.InputTranscript(txt, isFinal = true))
                }
            }
            "response.output_item.added" -> {
                val item = root["item"]?.jsonObject
                if (item?.get("type")?.jsonPrimitive?.content == "function_call") {
                    val callId = item["call_id"]?.jsonPrimitive?.content.orEmpty()
                    val name = item["name"]?.jsonPrimitive?.content.orEmpty()
                    if (callId.isNotBlank() && name.isNotBlank()) {
                        pendingToolNames[callId] = name
                        pendingToolArgs[callId] = StringBuilder()
                    }
                }
            }
            "response.function_call_arguments.delta" -> {
                val callId = root["call_id"]?.jsonPrimitive?.content.orEmpty()
                val delta = root["delta"]?.jsonPrimitive?.content.orEmpty()
                if (callId.isNotBlank()) {
                    pendingToolArgs.getOrPut(callId) { StringBuilder() }.append(delta)
                }
            }
            "response.function_call_arguments.done" -> {
                val callId = root["call_id"]?.jsonPrimitive?.content.orEmpty()
                val name = root["name"]?.jsonPrimitive?.content ?: pendingToolNames.remove(callId).orEmpty()
                val args = root["arguments"]?.jsonPrimitive?.content
                    ?: pendingToolArgs.remove(callId)?.toString()
                    ?: "{}"
                if (name.isNotBlank()) {
                    eventChannel.trySend(LiveVoiceEvent.ToolCall(callId, name, args))
                }
            }
            "response.done" -> {
                eventChannel.trySend(LiveVoiceEvent.TurnComplete)
            }
            "error" -> {
                val msg = root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content ?: "Realtime API error"
                eventChannel.trySend(LiveVoiceEvent.Failure(msg))
            }
        }
    }
}
