
package com.lira.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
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
}
