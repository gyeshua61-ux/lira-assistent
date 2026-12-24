
package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
    fun cancel() {
        if (!cancelled.compareAndSet(false, true)) {
            return
        }

        connection.getAndSet(null)?.disconnect()
    }

    fun isCancelled(): Boolean = cancelled.get()
}

/**
 * Comunicación de LIRA LIVE con Railway.
 *
 * El servidor envía un encabezado binario de aplicación:
 * - 4 bytes: LIRA
 * - 4 bytes: longitud del JSON de metadatos (big endian)
 * - JSON UTF-8 con el texto de respuesta
 * - Audio PCM signed 16-bit little-endian, mono, 24 kHz
 *
 * El texto se entrega antes de los fragmentos de audio.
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

    private const val MAX_METADATA_BYTES = 64 * 1024

    private val FRAME_MAGIC = byteArrayOf(
        'L'.code.toByte(),
        'I'.code.toByte(),
        'R'.code.toByte(),
        'A'.code.toByte()
    )

    private val executor: ExecutorService =
        Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "LIRA-LIVE-NETWORK").apply {
                isDaemon = true
            }
        }

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Envía una intervención del usuario.
     *
     * Primero recibe y entrega el texto de LIRA.
     * Después entrega el audio PCM conforme llega.
     */
    fun sendTurn(
        text: String,
        history: List<LiraLiveMessage> = emptyList(),
        area: String = "informatica",
        groupId: String? = null,
        onAssistantText: (String) -> Unit,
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
                        onAssistantText = onAssistantText,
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
     */
    private fun executeLiveRequest(
        request: LiraLiveApiRequest,
        connectionReference: AtomicReference<HttpURLConnection?>,
        token: String,
        text: String,
        history: List<LiraLiveMessage>,
        area: String,
        groupId: String?,
        onAssistantText: (String) -> Unit,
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
                "application/vnd.lira.live"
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
                contentType != "application/vnd.lira.live" &&
                contentType != "application/octet-stream"
            ) {
                throw Exception(
                    "Railway devolvió un protocolo incompatible con LIRA LIVE."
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

                // La parte 2 continúa aquí: lectura del marco
                // de metadatos y recepción progresiva del audio.
                
                val metadata = readMetadataFrame(input)

                if (request.isCancelled()) {
                    return
                }

                val assistantText = metadata.optString("text")
                    .trim()

                if (assistantText.isBlank()) {
                    throw Exception(
                        "Railway no devolvió el texto de respuesta de LIRA."
                    )
                }

                if (assistantText.length > MAX_TEXT_LENGTH) {
                    throw Exception(
                        "La respuesta textual de LIRA supera el límite permitido."
                    )
                }

                mainHandler.post {
                    if (!request.isCancelled()) {
                        onAssistantText(assistantText)
                    }
                }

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

                        val evenLength =
                            aligned.size - (aligned.size % 2)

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
                        deliverAudioChunk(
                            request = request,
                            chunk = buffer.copyOfRange(
                                0,
                                evenLength
                            ),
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
     * Lee el marco inicial de metadatos.
     */
    private fun readMetadataFrame(
        input: java.io.InputStream
    ): JSONObject {
        val magic = ByteArray(FRAME_MAGIC.size)
        readFully(input, magic)

        if (!magic.contentEquals(FRAME_MAGIC)) {
            throw Exception(
                "Railway devolvió un encabezado LIVE no válido."
            )
        }

        val lengthBytes = ByteArray(4)
        readFully(input, lengthBytes)

        val metadataLength = ByteBuffer
            .wrap(lengthBytes)
            .order(ByteOrder.BIG_ENDIAN)
            .int

        if (
            metadataLength <= 0 ||
            metadataLength > MAX_METADATA_BYTES
        ) {
            throw Exception(
                "El encabezado de texto de LIRA tiene un tamaño no válido."
            )
        }

        val metadataBytes = ByteArray(metadataLength)
        readFully(input, metadataBytes)

        val metadataText = String(
            metadataBytes,
            Charsets.UTF_8
        )

        return try {
            JSONObject(metadataText)
        } catch (_: Exception) {
            throw Exception(
                "Railway devolvió metadatos de conversación no válidos."
            )
        }
    }

    /**
     * Lee exactamente la cantidad de bytes solicitada.
     */
    private fun readFully(
        input: java.io.InputStream,
        destination: ByteArray
    ) {
        var offset = 0

        while (offset < destination.size) {
            val count = input.read(
                destination,
                offset,
                destination.size - offset
            )

            if (count < 0) {
                throw Exception(
                    "La conexión terminó antes de completar los metadatos de LIRA."
                )
            }

            if (count == 0) {
                continue
            }

            offset += count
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
     * Extrae un error legible del servidor.
     */
    private fun extractServerError(
        statusCode: Int,
        response: String
    ): String {
        if (response.isNotBlank()) {
            try {
                val json = JSONObject(response)
                val message = json.optString("error").trim()

                if (message.isNotBlank()) {
                    return message
                }
            } catch (_: Exception) {
                // Se utiliza el mensaje HTTP genérico.
            }
        }

        return "Railway respondió con el código HTTP $statusCode."
    }

    /**
     * Publica errores en el hilo principal.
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

