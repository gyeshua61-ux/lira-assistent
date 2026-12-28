
package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class LiraLiveMessage(
    val role: String,
    val content: String
)

class LiraLiveApiRequest internal constructor(
    private val cancelled: AtomicBoolean,
    private val connection: AtomicReference<HttpURLConnection?>
) {
    fun cancel() {
        if (!cancelled.compareAndSet(false, true)) return
        connection.getAndSet(null)?.disconnect()
    }

    fun isCancelled(): Boolean = cancelled.get()
}

object LiraLiveApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val LIVE_ENDPOINT =
        "$BASE_URL/api/voice/live"

    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 120_000

    private const val MAX_TEXT_LENGTH = 10_000
    private const val MAX_HISTORY_MESSAGES = 30
    private const val MAX_HISTORY_MESSAGE_LENGTH = 10_000

    private val executor: ExecutorService =
        Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "LIRA-LIVE-NETWORK").apply {
                isDaemon = true
            }
        }

    private val mainHandler = Handler(Looper.getMainLooper())

    fun sendTurn(
        text: String,
        history: List<LiraLiveMessage> = emptyList(),
        area: String = "informatica",
        groupId: String? = null,
        conversationType: String = "member",
        onAssistantText: (String) -> Unit = {},
        onAudioChunk: (ByteArray) -> Unit,
        onComplete: () -> Unit,
        onError: (String) -> Unit,
        onAssistantChunk: (String) -> Unit = {}
    ): LiraLiveApiRequest {

        val cancelled = AtomicBoolean(false)
        val connectionReference =
            AtomicReference<HttpURLConnection?>(null)

        val request = LiraLiveApiRequest(
            cancelled,
            connectionReference
        )

        val cleanText = text.trim()

        val validationError = validateRequest(
            text = cleanText,
            history = history,
            area = area,
            groupId = groupId,
            conversationType = conversationType
        )

        if (validationError != null) {
            notifyError(cancelled, onError, validationError)
            return request
        }

        FirebaseTokenProvider.getToken { tokenResult ->

            if (cancelled.get()) return@getToken

            val token = tokenResult.getOrElse { error ->
                notifyError(
                    cancelled,
                    onError,
                    error.message ?: "No se pudo autenticar LIRA LIVE."
                )
                return@getToken
            }

            try {
                executor.execute {
                    executeLiveRequest(
                        request = request,
                        connectionReference = connectionReference,
                        token = token,
                        text = cleanText,
                        history = history,
                        area = area,
                        groupId = groupId,
                        conversationType = conversationType,
                        onAssistantText = onAssistantText,
                        onComplete = onComplete,
                        onError = onError,
                        onAssistantChunk = onAssistantChunk
                    )
                }
            } catch (error: Exception) {
                notifyError(
                    cancelled,
                    onError,
                    error.message ?: "No se pudo iniciar la conexión LIVE."
                )
            }
        }

        return request
    }

    private fun executeLiveRequest(
        request: LiraLiveApiRequest,
        connectionReference: AtomicReference<HttpURLConnection?>,
        token: String,
        text: String,
        history: List<LiraLiveMessage>,
        area: String,
        groupId: String?,
        conversationType: String,
        onAssistantText: (String) -> Unit,
        onComplete: () -> Unit,
        onError: (String) -> Unit,
        onAssistantChunk: (String) -> Unit
    ) {

        if (request.isCancelled()) return

        var connection: HttpURLConnection? = null

        try {
            val body = buildRequestBody(
                text,
                history,
                area,
                groupId,
                conversationType
            )

            connection = URL(LIVE_ENDPOINT)
                .openConnection() as HttpURLConnection

            connectionReference.set(connection)

            if (request.isCancelled()) return

            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.useCaches = false

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            connection.setRequestProperty(
                "Content-Type",
                "application/json; charset=utf-8"
            )

            connection.setRequestProperty(
                "Accept",
                "text/event-stream"
            )

            connection.outputStream.use { output ->
                output.write(body.toByteArray(Charsets.UTF_8))
                output.flush()
            }

            if (request.isCancelled()) return

            val statusCode = connection.responseCode

            if (statusCode !in 200..299) {
                val errorText = connection.errorStream
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    .orEmpty()

                throw Exception(
                    extractServerError(statusCode, errorText)
                )
            }

            val contentType = connection.contentType.orEmpty()

            if (!contentType.contains("text/event-stream", true)) {
                throw Exception(
                    "El servidor todavía no está entregando el protocolo de streaming de LIRA LIVE."
                )
            }

            readServerEvents(
                request = request,
                connection = connection,
                onAssistantChunk = onAssistantChunk,
                onAssistantText = onAssistantText,
                onComplete = onComplete,
                onError = onError
            )

        } catch (error: Exception) {
            if (!request.isCancelled()) {
                notifyError(
                    cancelled = requestCancellationState(request),
                    callback = onError,
                    message = error.message
                        ?: "Se perdió la conexión con LIRA LIVE."
                )
            }
        } finally {
            connectionReference.compareAndSet(connection, null)
            connection?.disconnect()
        }
    }

    private fun readServerEvents(
        request: LiraLiveApiRequest,
        connection: HttpURLConnection,
        onAssistantChunk: (String) -> Unit,
        onAssistantText: (String) -> Unit,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {

        val completeText = StringBuilder()
        var currentEvent = "message"
        val dataLines = mutableListOf<String>()
        var completed = false

        fun dispatchEvent() {
            if (request.isCancelled() || dataLines.isEmpty()) {
                dataLines.clear()
                currentEvent = "message"
                return
            }

            val rawData = dataLines.joinToString("\n")
            dataLines.clear()

            when (currentEvent) {
                "start" -> Unit

                "chunk" -> {
                    val chunk = extractChunk(rawData)

                    if (chunk.isNotEmpty()) {
                        if (
                            completeText.length + chunk.length >
                            MAX_TEXT_LENGTH
                        ) {
                            throw Exception(
                                "La respuesta de LIRA supera el límite permitido."
                            )
                        }

                        completeText.append(chunk)

                        mainHandler.post {
                            if (!request.isCancelled()) {
                                onAssistantChunk(chunk)
                            }
                        }
                    }
                }

                "done" -> {
                    val finalText = completeText.toString().trim()

                    if (finalText.isBlank()) {
                        throw Exception(
                            "LIRA terminó sin devolver texto."
                        )
                    }

                    completed = true

                    mainHandler.post {
                        if (!request.isCancelled()) {
                            onAssistantText(finalText)
                            onComplete()
                        }
                    }
                }

                "error" -> {
                    throw Exception(extractError(rawData))
                }

                else -> {
                    val chunk = extractChunk(rawData)

                    if (chunk.isNotEmpty()) {
                        if (
                            completeText.length + chunk.length >
                            MAX_TEXT_LENGTH
                        ) {
                            throw Exception(
                                "La respuesta de LIRA supera el límite permitido."
                            )
                        }

                        completeText.append(chunk)

                        mainHandler.post {
                            if (!request.isCancelled()) {
                                onAssistantChunk(chunk)
                            }
                        }
                    }
                }
            }

            currentEvent = "message"
        }

        BufferedReader(
            InputStreamReader(
                connection.inputStream,
                Charsets.UTF_8
            )
        ).use { reader ->

            while (!request.isCancelled()) {
                val line = reader.readLine() ?: break

                if (line.isEmpty()) {
                    dispatchEvent()

                    if (completed) return
                    continue
                }

                if (line.startsWith(":")) continue

                when {
                    line.startsWith("event:") -> {
                        currentEvent =
                            line.substringAfter("event:").trim()
                    }

                    line.startsWith("data:") -> {
                        dataLines.add(
                            line.substringAfter("data:").trimStart()
                        )
                    }
                }
            }

            if (!request.isCancelled() && !completed) {
                dispatchEvent()
            }
        }

        if (!request.isCancelled() && !completed) {
            throw Exception(
                "La conexión terminó antes del evento final de LIRA LIVE."
            )
        }
    }
        private fun extractChunk(rawData: String): String {
        return try {
            val json = JSONObject(rawData)

            when {
                json.has("chunk") -> json.optString("chunk")
                json.has("text") -> json.optString("text")
                else -> ""
            }
        } catch (_: Exception) {
            rawData
        }
    }

    private fun extractError(rawData: String): String {
        return try {
            JSONObject(rawData)
                .optString("error")
                .ifBlank { "LIRA no pudo completar la respuesta." }
        } catch (_: Exception) {
            rawData.ifBlank {
                "LIRA no pudo completar la respuesta."
            }
        }
    }

    private fun requestCancellationState(
        request: LiraLiveApiRequest
    ): AtomicBoolean {
        return AtomicBoolean(request.isCancelled())
    }

    private fun buildRequestBody(
        text: String,
        history: List<LiraLiveMessage>,
        area: String,
        groupId: String?,
        conversationType: String
    ): String {

        val messages = JSONArray()

        history.forEach { item ->
            messages.put(
                JSONObject().apply {
                    put("role", item.role)
                    put("content", item.content)
                }
            )
        }

        messages.put(
            JSONObject().apply {
                put("role", "user")
                put("content", text)
            }
        )

        return JSONObject().apply {
            put("text", text)
            put("messages", messages)
            put("area", area)
            put("conversationType", conversationType)

            if (area == "groups") {
                put("groupId", groupId)
            }
        }.toString()
    }

    private fun validateRequest(
        text: String,
        history: List<LiraLiveMessage>,
        area: String,
        groupId: String?,
        conversationType: String
    ): String? {

        if (text.isBlank() || text.length > MAX_TEXT_LENGTH) {
            return "La frase reconocida está vacía o supera el límite permitido."
        }

        if (area != "informatica" && area != "groups") {
            return "El área de LIRA no es válida."
        }

        if (conversationType != "member" && conversationType != "admin") {
            return "El tipo de conversación de LIRA LIVE no es válido."
        }

        if (area != "groups" && conversationType != "member") {
            return "El modo administrativo solo está disponible en Grupos."
        }

        if (area == "groups") {
            if (groupId.isNullOrBlank() || groupId.length > 200) {
                return "Debes indicar un grupo válido para LIRA LIVE."
            }
        }

        if (history.size > MAX_HISTORY_MESSAGES) {
            return "El historial de conversación supera el límite permitido."
        }

        val invalidMessage = history.any { item ->
            (item.role != "user" && item.role != "assistant") ||
                item.content.isBlank() ||
                item.content.length > MAX_HISTORY_MESSAGE_LENGTH
        }

        if (invalidMessage) {
            return "El historial de conversación no es válido."
        }

        return null
    }

    private fun extractServerError(
        statusCode: Int,
        response: String
    ): String {

        if (response.isNotBlank()) {
            try {
                val message = JSONObject(response)
                    .optString("error")
                    .trim()

                if (message.isNotBlank()) return message
            } catch (_: Exception) {
                // Se utiliza el mensaje HTTP genérico.
            }
        }

        return "Railway respondió con el código HTTP $statusCode."
    }

    private fun notifyError(
        cancelled: AtomicBoolean,
        callback: (String) -> Unit,
        message: String
    ) {
        if (cancelled.get()) return

        mainHandler.post {
            if (!cancelled.get()) {
                callback(message)
            }
        }
    }
}
