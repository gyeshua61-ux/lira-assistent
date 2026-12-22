package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

data class LiraVoiceStatus(
    val enabled: Boolean,
    val listeningEnabled: Boolean,
    val speakingEnabled: Boolean
)

data class LiraTranscription(
    val text: String,
    val provider: String
)

data class LiraGeneratedSpeech(
    val audio: ByteArray,
    val contentType: String
)

data class LiraVoiceSession(
    val conversationToken: String,
    val voiceSessionToken: String,
    val expiresAt: Long,
    val expiresIn: Int
)

private data class VoiceHttpResponse(
    val json: JSONObject? = null,
    val audio: ByteArray? = null,
    val contentType: String = "audio/mpeg"
)

object LiraVoiceApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_AUDIO_BYTES = 20 * 1024 * 1024
    private const val MAX_SPEECH_BYTES = 15 * 1024 * 1024
    private const val MAX_DURATION_MS = 5 * 60 * 1000L
    private const val MIN_DURATION_MS = 1000L

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getStatus(
        callback: (Result<LiraVoiceStatus>) -> Unit
    ) {
        request(
            method = "GET",
            path = "/api/voice/status"
        ) { result ->
            result.fold(
                onSuccess = { response ->
                    try {
                        val voice = response.json
                            ?.getJSONObject("voice")
                            ?: throw Exception("Estado de voz inválido.")

                        val listening =
                            voice.optJSONObject("speechToText")

                        val speaking =
                            voice.optJSONObject("textToSpeech")

                        callback(
                            Result.success(
                                LiraVoiceStatus(
                                    enabled = voice.optBoolean("enabled"),
                                    listeningEnabled =
                                        listening?.optBoolean("enabled") == true,
                                    speakingEnabled =
                                        speaking?.optBoolean("enabled") == true
                                )
                            )
                        )
                    } catch (error: Exception) {
                        callback(Result.failure(error))
                    }
                },
                onFailure = {
                    callback(Result.failure(it))
                }
            )
        }
    }

    fun createSession(
        area: String = "informatica",
        groupId: String? = null,
        callback: (Result<LiraVoiceSession>) -> Unit
    ) {
        if (area !in listOf("informatica", "groups")) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El área de LIRA no es válida."
                    )
                )
            )
            return
        }

        if (
            area == "groups" &&
            (groupId.isNullOrBlank() || groupId.length > 200)
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "Debes indicar un grupo válido para iniciar esta sesión."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("area", area)

            if (area == "groups") {
                put("groupId", groupId!!.trim())
            }
        }

        request(
            method = "POST",
            path = "/api/voice/session",
            jsonBody = body
        ) { result ->
            result.fold(
                onSuccess = { response ->
                    try {
                        val json = response.json
                            ?: throw Exception(
                                "El servidor no devolvió los datos de la sesión."
                            )

                        val conversationToken =
                            json.optString("conversationToken").trim()

                        val voiceSessionToken =
                            json.optString("voiceSessionToken").trim()

                        val expiresAt =
                            json.optLong("expiresAt", 0L)

                        val expiresIn =
                            json.optInt("expiresIn", 0)

                        if (
                            conversationToken.isBlank() ||
                            voiceSessionToken.isBlank() ||
                            expiresAt <= 0L ||
                            expiresIn <= 0
                        ) {
                            throw Exception(
                                "El servidor devolvió una sesión incompleta."
                            )
                        }

                        callback(
                            Result.success(
                                LiraVoiceSession(
                                    conversationToken = conversationToken,
                                    voiceSessionToken = voiceSessionToken,
                                    expiresAt = expiresAt,
                                    expiresIn = expiresIn
                                )
                            )
                        )
                    } catch (error: Exception) {
                        callback(Result.failure(error))
                    }
                },
                onFailure = {
                    callback(Result.failure(it))
                }
            )
        }
    }

    fun transcribe(
        audioBytes: ByteArray,
        durationMs: Long,
        callback: (Result<LiraTranscription>) -> Unit
    ) {
        if (durationMs !in MIN_DURATION_MS..MAX_DURATION_MS) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El audio debe durar entre 1 segundo y 5 minutos."
                    )
                )
            )
            return
        }

        if (audioBytes.isEmpty() || audioBytes.size > MAX_AUDIO_BYTES) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El archivo de audio supera el tamaño permitido."
                    )
                )
            )
            return
        }

        request(
            method = "POST",
            path = "/api/voice/transcribe",
            audioBytes = audioBytes,
            durationMs = durationMs
        ) { result ->
            result.fold(
                onSuccess = { response ->
                    val json = response.json
                    val text = json?.optString("text")?.trim().orEmpty()

                    if (text.isBlank()) {
                        callback(
                            Result.failure(
                                Exception("LIRA no pudo reconocer el audio.")
                            )
                        )
                    } else {
                        callback(
                            Result.success(
                                LiraTranscription(
                                    text = text,
                                    provider = json?.optString(
                                        "provider",
                                        "groq"
                                    ) ?: "groq"
                                )
                            )
                        )
                    }
                },
                onFailure = {
                    callback(Result.failure(it))
                }
            )
        }
    }

    fun speak(
        text: String,
        callback: (Result<LiraGeneratedSpeech>) -> Unit
    ) {
        val cleanText = text.trim()

        if (cleanText.isBlank() || cleanText.length > 5000) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El texto debe tener entre 1 y 5000 caracteres."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("text", cleanText)
        }

        request(
            method = "POST",
            path = "/api/voice/speak",
            jsonBody = body,
            expectAudioResponse = true
        ) { result ->
            result.fold(
                onSuccess = { response ->
                    val audio = response.audio ?: ByteArray(0)

                    if (audio.isEmpty()) {
                        callback(
                            Result.failure(
                                Exception("LIRA no recibió un audio válido.")
                            )
                        )
                    } else {
                        callback(
                            Result.success(
                                LiraGeneratedSpeech(
                                    audio = audio,
                                    contentType = response.contentType
                                )
                            )
                        )
                    }
                },
                onFailure = {
                    callback(Result.failure(it))
                }
            )
        }
    }

    private fun request(
        method: String,
        path: String,
        audioBytes: ByteArray? = null,
        durationMs: Long? = null,
        jsonBody: JSONObject? = null,
        expectAudioResponse: Boolean = false,
        callback: (Result<VoiceHttpResponse>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse {
                callback(Result.failure(it))
                return@getToken
            }

            executor.execute {
                try {
                    val connection = URL("$BASE_URL$path")
                        .openConnection() as HttpURLConnection

                    try {
                        connection.requestMethod = method
                        connection.connectTimeout = 20000
                        connection.readTimeout = 120000

                        connection.setRequestProperty(
                            "Authorization",
                            "Bearer $token"
                        )

                        if (audioBytes != null) {
                            connection.doOutput = true

                            connection.setRequestProperty(
                                "Accept",
                                "application/json"
                            )

                            connection.setRequestProperty(
                                "Content-Type",
                                "audio/mp4"
                            )

                            connection.setRequestProperty(
                                "X-Audio-Filename",
                                "lira-audio.m4a"
                            )

                            durationMs?.let {
                                connection.setRequestProperty(
                                    "X-Audio-Duration",
                                    String.format(
                                        Locale.US,
                                        "%.3f",
                                        it / 1000.0
                                    )
                                )
                            }

                            connection.setFixedLengthStreamingMode(
                                audioBytes.size
                            )

                            connection.outputStream.use {
                                it.write(audioBytes)
                                it.flush()
                            }
                        } else if (jsonBody != null) {
                            connection.doOutput = true

                            connection.setRequestProperty(
                                "Accept",
                                if (expectAudioResponse) {
                                    "audio/mpeg"
                                } else {
                                    "application/json"
                                }
                            )

                            connection.setRequestProperty(
                                "Content-Type",
                                "application/json; charset=utf-8"
                            )

                            connection.outputStream.use {
                                it.write(
                                    jsonBody.toString().toByteArray(
                                        Charsets.UTF_8
                                    )
                                )
                                it.flush()
                            }
                        } else {
                            connection.setRequestProperty(
                                "Accept",
                                "application/json"
                            )
                        }

                        val statusCode = connection.responseCode

                        val stream = if (statusCode in 200..299) {
                            connection.inputStream
                        } else {
                            connection.errorStream
                        }

                        if (statusCode !in 200..299) {
                            val errorText = stream?.bufferedReader(
                                Charsets.UTF_8
                            )?.use { it.readText() }.orEmpty()

                            val message = try {
                                JSONObject(errorText).optString(
                                    "error",
                                    "Error HTTP $statusCode al conectar con LIRA."
                                )
                            } catch (_: Exception) {
                                "Error HTTP $statusCode al conectar con LIRA."
                            }

                            throw Exception(message)
                        }

                        val result = if (expectAudioResponse) {
                            val contentType =
                                connection.contentType ?: "audio/mpeg"

                            if (!contentType.startsWith("audio/")) {
                                throw Exception(
                                    "El servidor no devolvió un archivo de audio."
                                )
                            }

                            val audio = stream?.use { it.readBytes() }
                                ?: ByteArray(0)

                            if (
                                audio.isEmpty() ||
                                audio.size > MAX_SPEECH_BYTES
                            ) {
                                throw Exception(
                                    "El audio generado no es válido o supera el límite."
                                )
                            }

                            VoiceHttpResponse(
                                audio = audio,
                                contentType = contentType
                            )
                        } else {
                            val responseText = stream?.bufferedReader(
                                Charsets.UTF_8
                            )?.use { it.readText() }.orEmpty()

                            val json = JSONObject(responseText)

                            if (!json.optBoolean("success", false)) {
                                throw Exception(
                                    json.optString(
                                        "error",
                                        "La solicitud de voz no pudo completarse."
                                    )
                                )
                            }

                            VoiceHttpResponse(json = json)
                        }

                        mainHandler.post {
                            callback(Result.success(result))
                        }
                    } finally {
                        connection.disconnect()
                    }
                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }
}
