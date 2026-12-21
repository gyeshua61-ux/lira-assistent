package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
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
        authenticatedRequest(
            method = "GET",
            path = "/api/voice/status"
        ) { result ->
            result.fold(
                onSuccess = { response ->
                    try {
                        val voice = response.getJSONObject("voice")
                        val listening = voice.optJSONObject("speechToText")
                        val speaking = voice.optJSONObject("textToSpeech")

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
                        callback(
                            Result.failure(
                                Exception(
                                    "No se pudo interpretar el estado de voz.",
                                    error
                                )
                            )
                        )
                    }
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    fun transcribe(
        audioBytes: ByteArray,
        durationMs: Long,
        callback: (Result<LiraTranscription>) -> Unit
    ) {
        if (
            durationMs !in MIN_DURATION_MS..MAX_DURATION_MS
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El audio debe durar entre 1 segundo y 5 minutos."
                    )
                )
            )
            return
        }

        if (
            audioBytes.isEmpty() ||
            audioBytes.size > MAX_AUDIO_BYTES
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El archivo de audio supera el tamaño permitido."
                    )
                )
            )
            return
        }

        authenticatedRequest(
            method = "POST",
            path = "/api/voice/transcribe",
            audioBytes = audioBytes,
            durationMs = durationMs
        ) { result ->
            result.fold(
                onSuccess = { response ->
                    val text = response.optString("text").trim()

                    if (text.isBlank()) {
                        callback(
                            Result.failure(
                                Exception(
                                    "LIRA no pudo reconocer el audio."
                                )
                            )
                        )
                    } else {
                        callback(
                            Result.success(
                                LiraTranscription(
                                    text = text,
                                    provider = response.optString(
                                        "provider",
                                        "groq"
                                    )
                                )
                            )
                        )
                    }
                },
                onFailure = { error ->
                    callback(Result.failure(error))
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

        authenticatedRequest(
            method = "POST",
            path = "/api/voice/speak",
            jsonBody = body
        ) { result ->
            result.fold(
                onSuccess = { response ->
                    val audio = response.audio

                    if (audio.isEmpty()) {
                        callback(
                            Result.failure(
                                Exception(
                                    "LIRA no recibió un audio válido."
                                )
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
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    private fun authenticatedRequest(
        method: String,
        path: String,
        audioBytes: ByteArray? = null,
        durationMs: Long? = null,
        jsonBody: JSONObject? = null,
        callback: (Result<Any>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val connection = URL(
                        "$BASE_URL$path"
                    ).openConnection() as HttpURLConnection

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
                                val seconds = String.format(
                                    Locale.US,
                                    "%.3f",
                                    it / 1000.0
                                )

                                connection.setRequestProperty(
                                    "X-Audio-Duration",
                                    seconds
                                )
                            }

                            connection.setFixedLengthStreamingMode(
                                audioBytes.size
                            )

                            connection.outputStream.use { output ->
                                output.write(audioBytes)
                                output.flush()
                            }
                        } else if (jsonBody != null) {
                            connection.doOutput = true

                            connection.setRequestProperty(
                                "Accept",
                                "audio/mpeg"
                            )

                            connection.setRequestProperty(
                                "Content-Type",
                                "application/json; charset=utf-8"
                            )

                            connection.outputStream.use { output ->
                                output.write(
                                    jsonBody.toString().toByteArray(
                                        Charsets.UTF_8
                                    )
                                )
                                output.flush()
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
                            val errorText = stream?.use {
                                BufferedReader(
                                    InputStreamReader(
                                        it,
                                        Charsets.UTF_8
                                    )
                                ).use { reader ->
                                    reader.readText()
                                }
                            } ?: ""

                            val message = try {
                                JSONObject(errorText).optString(
                                    "error",
                                    "No se pudo completar la solicitud de voz."
                                )
                            } catch (_: Exception) {
                                "Error HTTP $statusCode al conectar con LIRA."
                            }

                            throw Exception(message)
                        }

                        if (jsonBody != null) {
                            val contentType =
                                connection.contentType ?: "audio/mpeg"

                            if (!contentType.startsWith("audio/")) {
                                throw Exception(
                                    "El servidor no devolvió un archivo de audio."
                                )
                            }

                            val audio = stream?.use {
                                it.readBytes()
                            } ?: ByteArray(0)

                            if (
                                audio.isEmpty() ||
                                audio.size > MAX_SPEECH_BYTES
                            ) {
                                throw Exception(
                                    "El audio generado no es válido o supera el límite."
                                )
                            }

                            mainHandler.post {
                                callback(
                                    Result.success(
                                        LiraGeneratedSpeech(
                                            audio = audio,
                                            contentType = contentType
                                        )
                                    )
                                )
                            }
                        } else {
                            val responseText = stream?.use {
                                BufferedReader(
                                    InputStreamReader(
                                        it,
                                        Charsets.UTF_8
                                    )
                                ).use { reader ->
                                    reader.readText()
                                }
                            } ?: ""

                            val response = JSONObject(responseText)

                            if (!response.optBoolean("success", false)) {
                                throw Exception(
                                    response.optString(
                                        "error",
                                        "La solicitud de voz no pudo completarse."
                                    )
                                )
                            }

                            mainHandler.post {
                                callback(Result.success(response))
                            }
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
