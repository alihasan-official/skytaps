package io.github.himanshujain112.skytaps.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Shared OpenAI-compatible HTTP client for chat completions, SSE streaming, and model discovery. */
class OpenAiCompatibleClient(
    private val baseUrl: String,
    private val apiKey: String,
    private val headers: Map<String, String> = emptyMap(),
    private val providerId: AiProviderId = AiProviderId.OPENAI,
    private val model: String = "",
    private val http: OkHttpClient = DEFAULT_HTTP,
    private val json: Json = JSON,
) {
    companion object {
        val JSON: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
            encodeDefaults = true
        }
        val DEFAULT_HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    suspend fun models(): AiResult<List<String>> = callJson(buildRequest("models", "application/json")) { body ->
        json.decodeFromString<ModelsResponse>(body).data.mapNotNull { it.id }.filter { it.isNotBlank() }
    }

    suspend fun complete(request: AiRequest): AiResult<AiResponse> {
        val model = resolveModel(request)
            ?: return AiResult.Failure(AiError.InvalidRequest("A model is required."))
        val payload = ChatCompletionRequest(
            model = model,
            messages = listOf(
                ChatMessage("system", request.instructions),
                ChatMessage("user", request.input),
            ),
            stream = false,
        )
        return callJson(buildRequest("chat/completions", "application/json", json.encodeToString(ChatCompletionRequest.serializer(), payload))) { body ->
            val parsed = json.decodeFromString<ChatCompletionResponse>(body)
            val choice = parsed.choices.firstOrNull()
            AiResponse(
                text = choice?.message?.content.orEmpty(),
                provider = providerId,
                model = parsed.model ?: model,
                finishReason = choice?.finishReason,
            )
        }
    }

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    fun stream(request: AiRequest): Flow<AiStreamEvent> = callbackFlow {
        val model = resolveModel(request) ?: run {
            trySend(AiStreamEvent.Failed(AiError.InvalidRequest("A model is required.")))
            close()
            return@callbackFlow
        }
        val payload = ChatCompletionRequest(
            model = model,
            messages = listOf(
                ChatMessage("system", request.instructions),
                ChatMessage("user", request.input),
            ),
            stream = true,
        )
        val call = http.newCall(buildRequest("chat/completions", "text/event-stream", json.encodeToString(ChatCompletionRequest.serializer(), payload)))
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                trySend(AiStreamEvent.Failed(AiError.Network(e.message ?: "Network error")))
                close()
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) {
                        trySend(AiStreamEvent.Failed(mapHttpError(it)))
                        close()
                        return
                    }
                    val source = it.body?.source()
                    if (source == null) {
                        trySend(AiStreamEvent.Failed(AiError.Provider(providerId, "Empty response body", null)))
                        close()
                        return
                    }
                    trySend(AiStreamEvent.Ready)
                    val text = StringBuilder()
                    try {
                        while (!isClosedForSend) {
                            val line = source.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val data = line.removePrefix("data:").trim()
                            if (data.isEmpty()) continue
                            if (data == "[DONE]") break
                            val chunk = json.decodeFromString<StreamChunk>(data)
                            val delta = chunk.choices.firstOrNull()?.delta?.content
                            if (!delta.isNullOrEmpty()) {
                                text.append(delta)
                                trySend(AiStreamEvent.TextDelta(delta))
                            }
                        }
                        trySend(AiStreamEvent.Completed(AiResponse(text.toString(), providerId, model)))
                    } catch (e: Exception) {
                        trySend(AiStreamEvent.Failed(AiError.Provider(providerId, "Invalid stream data: ${e.message}", null)))
                    } finally {
                        close()
                    }
                }
            }
        })
        awaitClose { call.cancel() }
    }

    /** Maps an HTTP failure to a typed [AiError]; exposed for router and tests. */
    fun mapHttpError(response: Response, body: String? = null): AiError {
        val text = body ?: runCatching { response.body?.string() }.getOrNull().orEmpty()
        val detail = errorDetail(text)
        val code = response.code
        val message = detail ?: "HTTP $code from $providerId"
        return when (code) {
            401, 403 -> AiError.Authentication(message)
            429 -> AiError.RateLimited(message, response.header("Retry-After")?.toLongOrNull())
            else -> AiError.Provider(providerId, message, code)
        }
    }

    private fun errorDetail(body: String): String? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val err = root["error"]
        when (err) {
            null -> root["message"]?.jsonPrimitive?.content
            is JsonObject -> err["message"]?.jsonPrimitive?.content
            else -> err.jsonPrimitive.content
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun resolveModel(request: AiRequest): String? =
        request.model?.takeIf { it.isNotBlank() } ?: model.takeIf { it.isNotBlank() }

    private fun endpoint(path: String): String = baseUrl.trimEnd('/') + "/" + path.trimStart('/')

    private fun buildRequest(path: String, accept: String, bodyJson: String? = null): Request {
        val builder = Request.Builder()
            .url(endpoint(path))
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", accept)
        headers.forEach { (name, value) -> builder.header(name, value) }
        if (bodyJson == null) {
            builder.get()
        } else {
            builder.post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
        }
        return builder.build()
    }

    private suspend fun <T> callJson(request: Request, parse: (String) -> T): AiResult<T> =
        withContext(Dispatchers.IO) {
            try {
                http.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        try {
                            AiResult.Success(parse(body))
                        } catch (e: Exception) {
                            AiResult.Failure(AiError.Provider(providerId, "Invalid response: ${e.message}", response.code))
                        }
                    } else {
                        AiResult.Failure(mapHttpError(response, body))
                    }
                }
            } catch (e: IOException) {
                AiResult.Failure(AiError.Network(e.message ?: "Network error"))
            }
        }
}

@Serializable
private data class ModelsResponse(val data: List<ModelEntry> = emptyList())

@Serializable
private data class ModelEntry(val id: String? = null)

@Serializable
private data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val stream: Boolean = false,
)

@Serializable
private data class ChatMessage(val role: String, val content: String)

@Serializable
private data class ChatCompletionResponse(
    val model: String? = null,
    val choices: List<ChatChoice> = emptyList(),
)

@Serializable
private data class ChatChoice(
    val message: ChatMessage? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
private data class StreamChunk(
    val choices: List<StreamChoice> = emptyList(),
)

@Serializable
private data class StreamChoice(
    val delta: StreamDelta? = null,
)

@Serializable
private data class StreamDelta(val content: String? = null)
