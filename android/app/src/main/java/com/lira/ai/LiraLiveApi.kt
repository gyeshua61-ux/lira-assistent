package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Mensaje del historial de LIRA LIVE.
 */
data class LiraLiveMessage(
    val role: String,
    val content: String
)

/**
 * Solicitud cancelable de LIRA LIVE.
 */
class LiraLiveApiRequest internal constructor(
    private val cancelled: AtomicBoolean,
    private val connection: AtomicReference<HttpURLConnection?>
) {
    /**
     * Cancela la solicitud y cierra la conexión de red.
     */
    fun cancel() {
        if (!cancelled.compareAndSet(false, true)) {
            return
        }

        connection.getAndSet(null)?.disconnect()
    }

    fun isCancelled(): Boolean {
        return cancelled.get()
    }
}

/**
 * Comunicación de LIRA LIVE con Railway.
 *
 * Envía texto reconocido localmente y recibe audio PCM
 * progresivo desde el servidor.
 *
 * El cerebro y las credenciales de ElevenLabs permanecen
 * en Railway.
 *
 * Formato de audio esperado:
 * PCM signed 16-bit little-endian, mono, 24 kHz.
 */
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

    private const val AUDIO_BUFFER_SIZE = 8 * 1024

    private const val EXPECTED_SAMPLE_RATE = 24_000

    private val executor: ExecutorService =
        Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "LIRA-LIVE-NETWORK").apply {
                isDaemon = true
            }
        }

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Envía una intervención del usuario a LIRA.
     *
     * Los fragmentos de audio recibidos se entregan
     * directamente al callback onAudioChunk.
     *
     * La respuesta textual del cerebro se genera
     * antes de que Railway comience a transmitir
     * los fragmentos de voz.
     *
     * Devuelve un identificador cancelable.
     */
    fun sendTurn(
        text: String,
        history: List<LiraLiveMessage> = emptyList(),
        area: String = "informatica",
        groupId: String? = null,
        onAudioChunk: (ByteArray) -> Unit,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ): LiraLiveApiRequest {

        val cancelled = AtomicBoolean(false)

        val connectionReference =
            AtomicReference<HttpURLConnection?>(null)

        val request = LiraLiveApiRequest(
            cancelled = cancelled,
            connection = connectionReference
        )

        val cleanText = text.trim()

        val validationError = validateRequest(
            text = cleanText,
            history = history,
            area = area,
            groupId = groupId
        )

        if (validationError != null) {
            notifyError(
                cancelled = cancelled,
                callback = onError,
                message = validationError
            )
            return request
        }

        FirebaseTokenProvider.getToken { tokenResult ->

            if (cancelled.get()) {
                return@getToken
            }

            val token = tokenResult.getOrElse { error ->
                notifyError(
                    cancelled = cancelled,
                    callback = onError,
                    message = error.message
                        ?: "No se pudo autenticar LIRA LIVE."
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
                        onAudioChunk = onAudioChunk,
                        onComplete = onComplete,
                        onError = onError
                    )
                }
            } catch (error: Exception) {
                notifyError(
                    cancelled = cancelled,
                    callback = onError,
                    message = error.message
                        ?: "No se pudo iniciar la conexión LIVE."
                )
            }
        }

        return request
    }

    /**
     * Construye y ejecuta la solicitud HTTP.
     *
     * La lectura de audio se realiza en bloques.
     * Nunca se acumula la respuesta completa en memoria.
     */
    private fun executeLiveRequest(
        request: LiraLiveApiRequest,
        connectionReference: AtomicReference<HttpURLConnection?>,
        token: String,
        text: String,
        history: List<LiraLiveMessage>,
        area: String,
        groupId: String?,
        onAudioChunk: (ByteArray) -> Unit,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {

        if (request.isCancelled()) {
            return
        }

        var connection: HttpURLConnection? = null

        try {
            val body = buildRequestBody(
                text = text,
                history = history,
                area = area,
                groupId = groupId
            )

            connection = URL(LIVE_ENDPOINT)
                .openConnection() as HttpURLConnection

            connectionReference.set(connection)

            if (request.isCancelled()) {
                return
            }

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
                "audio/pcm"
            )

            connection.setRequestProperty(
                "X-Lira-Audio-Format",
                "pcm_s16le"
            )

            connection.setRequestProperty(
                "X-Lira-Sample-Rate",
                EXPECTED_SAMPLE_RATE.toString()
            )

            connection.setRequestProperty(
                "X-Lira-Channels",
                "1"
            )

            connection.outputStream.use { output ->
                output.write(body.toByteArray(Charsets.UTF_8))
                output.flush()
            }

            if (request.isCancelled()) {
                return
            }

            val statusCode = connection.responseCode

            if (statusCode !in 200..299) {
                val errorText = connection.errorStream
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    .orEmpty()

                throw Exception(
                    extractServerError(
                        statusCode = statusCode,
                        response = errorText
                    )
                )
            }

            val contentType = connection.contentType
                ?.substringBefore(";")
                ?.trim()
                ?.lowercase()
                .orEmpty()

            if (
                contentType != "audio/pcm" &&
                contentType != "audio/l16" &&
                contentType != "application/octet-stream"
            ) {
                throw Exception(
                    "Railway devolvió un formato de audio incompatible con LIRA LIVE."
                )
            }

            val sampleRateHeader = connection.getHeaderField(
                "X-Lira-Sample-Rate"
            )

            if (
                sampleRateHeader != null &&
                sampleRateHeader.toIntOrNull() != EXPECTED_SAMPLE_RATE
            ) {
                throw Exception(
                    "La frecuencia de audio recibida no es compatible con LIRA LIVE."
                )
            }

            val stream = connection.inputStream

            stream.use { input ->

                val buffer = ByteArray(AUDIO_BUFFER_SIZE)

                var pendingByte = -1

                while (!request.isCancelled()) {

                    val count = input.read(buffer)

                    if (count < 0) {
                        break
                    }

                    if (count == 0) {
                        continue
                    }

                    var offset = 0

                    if (pendingByte >= 0) {
                        val aligned = ByteArray(count + 1)

                        aligned[0] = pendingByte.toByte()

                        System.arraycopy(
                            buffer,
                            0,
                            aligned,
                            1,
                            count
                        )

                        pendingByte = -1

                        val evenLength = aligned.size -
                            (aligned.size % 2)

                        if (evenLength > 0) {
                            deliverAudioChunk(
                                request = request,
                                chunk = if (evenLength == aligned.size) {
                                    aligned
                                } else {
                                    aligned.copyOf(evenLength)
                                },
                                callback = onAudioChunk
                            )
                        }

                        if (aligned.size % 2 != 0) {
                            pendingByte = aligned.last().toInt()
                        }

                        continue
                    }

                    val evenLength = count - (count % 2)

                    if (evenLength > 0) {
                        val chunk = buffer.copyOfRange(
                            offset,
                            offset + evenLength
                        )

                        deliverAudioChunk(
                            request = request,
                            chunk = chunk,
                            callback = onAudioChunk
                        )
                    }

                    if (count % 2 != 0) {
                        pendingByte = buffer[count - 1].toInt()
                    }
                }

                if (pendingByte >= 0 && !request.isCancelled()) {
                    throw Exception(
                        "El flujo de audio terminó con una muestra incompleta."
                    )
                }
            }

            if (!request.isCancelled()) {
                mainHandler.post {
                    if (!request.isCancelled()) {
                        onComplete()
                    }
                }
            }

        } catch (error: Exception) {

            if (!request.isCancelled()) {
                notifyError(
                    cancelled = AtomicBoolean(false),
                    callback = onError,
                    message = error.message
                        ?: "Se perdió la conexión con LIRA LIVE."
                )
            }

        } finally {
            connectionReference.compareAndSet(
                connection,
                null
            )

            connection?.disconnect()
        }
    }

    /**
     * Entrega un fragmento de audio al consumidor.
     */
    private fun deliverAudioChunk(
        request: LiraLiveApiRequest,
        chunk: ByteArray,
        callback: (ByteArray) -> Unit
    ) {
        if (request.isCancelled() || chunk.isEmpty()) {
            return
        }

        callback(chunk)
    }

    /**
     * Construye el cuerpo JSON de la conversación.
     */
    private fun buildRequestBody(
        text: String,
        history: List<LiraLiveMessage>,
        area: String,
        groupId: String?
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

            if (area == "groups") {
                put("groupId", groupId)
            }
        }.toString()
    }

    /**
     * Valida los datos antes de abrir una conexión.
     */
    private fun validateRequest(
        text: String,
        history: List<LiraLiveMessage>,
        area: String,
        groupId: String?
    ): String? {

        if (text.isBlank() || text.length > MAX_TEXT_LENGTH) {
            return "La frase reconocida está vacía o supera el límite permitido."
        }

        if (area != "informatica" && area != "groups") {
            return "El área de LIRA no es válida."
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

    /**
     * Extrae un mensaje de error seguro del servidor.
     */
    private fun extractServerError(
        statusCode: Int,
        response: String
    ): String {

        val serverMessage = try {
            JSONObject(response).optString("error").trim()
        } catch (_: Exception) {
            ""
        }

        return if (serverMessage.isNotBlank()) {
            "Error HTTP $statusCode: $serverMessage"
        } else {
            "Error HTTP $statusCode al conectar con LIRA LIVE."
        }
    }

    /**
     * Devuelve errores en el hilo principal.
     */
    private fun notifyError(
        cancelled: AtomicBoolean,
        callback: (String) -> Unit,
        message: String
    ) {
        if (cancelled.get()) {
            return
        }

        mainHandler.post {
            if (!cancelled.get()) {
                callback(message)
            }
        }
    }
}
