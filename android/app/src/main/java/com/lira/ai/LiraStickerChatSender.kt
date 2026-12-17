package com.lira.ai

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.firebase.auth.FirebaseAuth
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object LiraStickerChatSender {

    private const val MAX_STICKER_BYTES =
        100L * 1024L * 1024L

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun sendSticker(
        context: Context,
        conversationId: String,
        stickerId: String,
        callback: (Result<LiraPrivateMessage>) -> Unit
    ) {
        if (!Regex("^[a-f0-9]{64}$").matches(conversationId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "La conversación no es válida."
                    )
                )
            )
            return
        }

        if (stickerId.isBlank()) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "No se seleccionó un sticker válido."
                    )
                )
            )
            return
        }

        if (LiraSavedStickerStore.isSavedStickerId(stickerId)) {
            val userId = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            val savedSticker = LiraSavedStickerStore.find(
                context = context,
                userId = userId,
                stickerId = stickerId
            )

            if (savedSticker == null) {
                callback(
                    Result.failure(
                        IllegalStateException(
                            "Este sticker guardado ya no está disponible."
                        )
                    )
                )
                return
            }

            sendReceivedSticker(
                conversationId = conversationId,
                savedSticker = savedSticker,
                callback = callback
            )
            return
        }

        LiraStickerApi.getJob(stickerId) { jobResult ->
            val job = jobResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getJob
            }

            if (
                job.state.uppercase() in setOf(
                    "DELETED",
                    "DELETING",
                    "FAILED",
                    "REJECTED"
                )
            ) {
                callback(
                    Result.failure(
                        IllegalStateException(
                            "Este sticker ya no está disponible."
                        )
                    )
                )
                return@getJob
            }

            val contentType = job.contentType
                ?.substringBefore(";")
                ?.trim()
                ?.lowercase()
                ?: "video/mp4"

            if (!contentType.startsWith("video/")) {
                callback(
                    Result.failure(
                        IllegalArgumentException(
                            "El sticker guardado no es un vídeo."
                        )
                    )
                )
                return@getJob
            }

            if (
                job.sizeBytes <= 0L ||
                job.sizeBytes > MAX_STICKER_BYTES
            ) {
                callback(
                    Result.failure(
                        IllegalArgumentException(
                            "El tamaño del sticker no es válido."
                        )
                    )
                )
                return@getJob
            }

            LiraStickerApi.downloadOriginalMedia(
                context = context.applicationContext,
                jobId = job.id,
                expectedSha256 = job.sha256,
                expectedSizeBytes = job.sizeBytes
            ) { downloadResult ->

                val file = downloadResult.getOrElse { error ->
                    callback(Result.failure(error))
                    return@downloadOriginalMedia
                }

                executor.execute {
                    val bytesResult = runCatching {
                        if (
                            !file.exists() ||
                            !file.isFile ||
                            !file.canRead()
                        ) {
                            throw IllegalStateException(
                                "No se pudo leer el sticker descargado."
                            )
                        }

                        if (
                            file.length() <= 0L ||
                            file.length() > MAX_STICKER_BYTES
                        ) {
                            throw IllegalArgumentException(
                                "El tamaño del sticker no es válido."
                            )
                        }

                        file.readBytes()
                    }

                    val bytes = bytesResult.getOrElse { error ->
                        mainHandler.post {
                            callback(Result.failure(error))
                        }
                        return@execute
                    }

                    LiraPrivateChatMediaApi.uploadMedia(
                        conversationId = conversationId,
                        fileBytes = bytes,
                        contentType = contentType,
                        messageType = "sticker"
                    ) { sendResult ->
                        callback(sendResult)
                    }
                }
            }
        }
    }

    private fun sendReceivedSticker(
        conversationId: String,
        savedSticker: LiraSavedSticker,
        callback: (Result<LiraPrivateMessage>) -> Unit
    ) {
        val contentType = savedSticker.contentType
            .substringBefore(";")
            .trim()
            .lowercase()

        if (
            contentType !in setOf(
                "video/mp4",
                "video/quicktime",
                "video/webm",
                "video/3gpp"
            )
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El formato del sticker guardado no es válido."
                    )
                )
            )
            return
        }

        executor.execute {
            val bytesResult = runCatching {
                downloadSavedSticker(
                    mediaUrl = savedSticker.mediaUrl,
                    expectedContentType = contentType
                )
            }

            val bytes = bytesResult.getOrElse { error ->
                mainHandler.post {
                    callback(Result.failure(error))
                }
                return@execute
            }

            LiraPrivateChatMediaApi.uploadMedia(
                conversationId = conversationId,
                fileBytes = bytes,
                contentType = contentType,
                messageType = "sticker"
            ) { result ->
                callback(result)
            }
        }
    }

    private fun downloadSavedSticker(
        mediaUrl: String,
        expectedContentType: String
    ): ByteArray {
        val uri = Uri.parse(mediaUrl)
        val host = uri.host.orEmpty().lowercase()

        if (
            !uri.scheme.equals("https", ignoreCase = true) ||
            host != "res.cloudinary.com" ||
            uri.userInfo != null
        ) {
            throw IllegalArgumentException(
                "La dirección del sticker guardado no es segura."
            )
        }

        val connection = URL(mediaUrl)
            .openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 30000
            connection.readTimeout = 180000
            connection.instanceFollowRedirects = false

            connection.setRequestProperty(
                "Accept",
                expectedContentType
            )

            val statusCode = connection.responseCode

            if (statusCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException(
                    "No se pudo descargar el sticker guardado (HTTP $statusCode)."
                )
            }

            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var totalBytes = 0L

            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)

                    if (read < 0) {
                        break
                    }

                    if (read == 0) {
                        continue
                    }

                    totalBytes += read

                    if (totalBytes > MAX_STICKER_BYTES) {
                        throw IllegalArgumentException(
                            "El sticker no puede superar los 100 MB."
                        )
                    }

                    output.write(buffer, 0, read)
                }
            }

            if (totalBytes < 12L) {
                throw IllegalStateException(
                    "El archivo descargado no es un vídeo válido."
                )
            }

            return output.toByteArray()
        } finally {
            connection.disconnect()
        }
    }
}
