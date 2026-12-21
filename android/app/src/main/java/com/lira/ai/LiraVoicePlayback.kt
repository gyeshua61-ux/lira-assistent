package com.lira.ai

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.io.File

object LiraVoicePlayback {

    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaPlayer: MediaPlayer? = null
    private var audioFile: File? = null

    @Synchronized
    fun play(
        context: Context,
        speech: LiraGeneratedSpeech,
        onStarted: () -> Unit = {},
        onCompleted: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        stop()

        if (speech.audio.isEmpty()) {
            onError("LIRA no recibió audio para reproducir.")
            return
        }

        if (!speech.contentType.startsWith("audio/")) {
            onError("El formato de audio recibido no es compatible.")
            return
        }

        val file = File(
            context.cacheDir,
            "lira_voice_${System.currentTimeMillis()}.mp3"
        )

        try {
            file.writeBytes(speech.audio)
            audioFile = file

            val player = MediaPlayer()
            mediaPlayer = player

            player.setOnPreparedListener { prepared ->
                try {
                    prepared.start()
                    onStarted()
                } catch (error: Exception) {
                    stop()
                    onError(
                        error.localizedMessage
                            ?: "No se pudo reproducir la voz de LIRA."
                    )
                }
            }

            player.setOnCompletionListener {
                stop()
                onCompleted()
            }

            player.setOnErrorListener { _, _, _ ->
                stop()
                onError("Ocurrió un error al reproducir la voz de LIRA.")
                true
            }

            player.setDataSource(file.absolutePath)
            player.prepareAsync()

        } catch (error: Exception) {
            stop()
            onError(
                error.localizedMessage
                    ?: "No se pudo preparar el audio de LIRA."
            )
        }
    }

    @Synchronized
    fun stop() {
        val player = mediaPlayer
        mediaPlayer = null

        if (player != null) {
            try {
                player.setOnPreparedListener(null)
                player.setOnCompletionListener(null)
                player.setOnErrorListener(null)
                player.stop()
            } catch (_: Exception) {
            }

            try {
                player.reset()
                player.release()
            } catch (_: Exception) {
            }
        }

        audioFile?.let { file ->
            try {
                file.delete()
            } catch (_: Exception) {
            }
        }

        audioFile = null
    }

    fun isPlaying(): Boolean {
        return try {
            mediaPlayer?.isPlaying == true
        } catch (_: Exception) {
            false
        }
    }
}
