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

    private const val MAX_REDIRECTS = 0

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val allowedVideoTypes = setOf(
        "video/mp4",
        "video/quicktime",
        "video/webm",
        "video/3gpp"
    )

    private val sha256Pattern = Regex("^[a-f0-9]{64}$")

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

        val appContext = context.applicationContext

        if (LiraSavedStickerStore.isSavedStickerId(stickerId)) {
            sendReceivedSticker(
                context = appContext,
                conversationId = conversationId,
                stickerId = stickerId,
                callback = callback
            )
            return
        }

        sendDraftSticker(
            context = appContext,
            conversationId = conversationId,
            stickerId = stickerId,
            callback = callback
        )
    }

    private fun sendDraftSticker(
        context: Context,
        conversationId: String,
        stickerId: String,
        callback: (Result<LiraPrivateMessage>) -> Unit
    ) {
        LiraStickerApi.getJob(stickerId) { jobResult ->

            val job = jobResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getJob
            }

            if (job.id != stickerId) {
                callback(
                    Result.failure(
                        IllegalStateException(
                            "El servidor devolvió otro sticker."
                        )
                    )
                )
                return@getJob
            }

            if (job.state.uppercase() != "DRAFT") {
                callback(
                    Result.failure(
                        IllegalStateException(
                            "Este sticker no está disponible para enviarse."
                        )
                    )
                )
                return@getJob
            }

            val contentType = job.contentType
                ?.substringBefore(";")
                ?.trim()
                ?.lowercase()
                ?: ""

            if (contentType !in allowedVideoTypes) {
                callback(
                    Result.failure(
                        IllegalArgumentException(
                            "El formato del sticker no está permitido."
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

            val expectedHash = job.sha256.orEmpty()

            if (!sha256Pattern.matches(expectedHash)) {
                callback(
                    Result.failure(
                        IllegalStateException(
                            "El sticker no tiene una firma de integridad válida."
                        )
                    )
                )
                return@getJob
            }

            LiraStickerApi.downloadOriginalMedia(
                context = context,
                jobId = job.id,
                expectedSha256 = expectedHash,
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

                        val actualSize = file.length()

                        if (
                            actualSize <= 0L ||
                            actualSize > MAX_STICKER_BYTES
                        ) {
                            throw IllegalArgumentException(
                                "El tamaño del sticker no es válido."
                            )
                        }

                        if (actualSize != job.sizeBytes) {
                            throw IllegalStateException(
                                "El tamaño del sticker no coincide con el original."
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

                    if (bytes.size.toLong() != job.sizeBytes) {
                        mainHandler.post {
                            callback(
                                Result.failure(
                                    IllegalStateException(
                                        "El archivo descargado está incompleto."
                                    )
                                )
                            )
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
        context: Context,
        conversationId: String,
        stickerId: String,
        callback: (Result<LiraPrivateMessage>) -> Unit
    ) {
        val userId = FirebaseAuth
            .getInstance()
            .currentUser
            ?.uid
            .orEmpty()

        if (userId.isBlank()) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "Debes iniciar sesión para enviar stickers."
                    )
                )
            )
            return
        }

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

        val contentType = savedSticker.contentType
            .substringBefore(";")
            .trim()
            .lowercase()

        if (contentType !in allowedVideoTypes) {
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

        val host = uri.host
            .orEmpty()
            .lowercase()

        if (
            !uri.scheme.equals("https", ignoreCase = true) ||
            host != "res.cloudinary.com" ||
            uri.userInfo != null ||
            uri.port != -1 ||
            uri.path.isNullOrBlank()
        ) {
            throw IllegalArgumentException(
                "La dirección del sticker guardado no es segura."
            )
        }

        if (expectedContentType !in allowedVideoTypes) {
            throw IllegalArgumentException(
                "El formato del sticker no está permitido."
            )
        }

        val connection = URL(mediaUrl)
            .openConnection() as HttpURLConnection

        try {

            connection.requestMethod = "GET"

            connection.connectTimeout = 30000
            connection.readTimeout = 180000

            connection.instanceFollowRedirects =
                MAX_REDIRECTS > 0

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

            val declaredLength = connection.contentLengthLong

            if (
                declaredLength > MAX_STICKER_BYTES
            ) {
                throw IllegalArgumentException(
                    "El sticker no puede superar los 100 MB."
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

                    output.write(
                        buffer,
                        0,
                        read
                    )
                }
            }

            if (totalBytes < 12L) {
                throw IllegalStateException(
                    "El archivo descargado no es un vídeo válido."
                )
            }

            if (
                declaredLength >= 0L &&
                totalBytes != declaredLength
            ) {
                throw IllegalStateException(
                    "La descarga del sticker está incompleta."
                )
            }

            return output.toByteArray()

        } finally {

            connection.disconnect()
        }
    }
}
