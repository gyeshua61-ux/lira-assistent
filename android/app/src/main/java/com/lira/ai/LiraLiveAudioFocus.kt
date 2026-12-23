package com.lira.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Gestiona el enfoque de audio de LIRA LIVE.
 *
 * Permite que LIRA solicite prioridad de audio mientras
 * conversa y reacciona cuando otra aplicación o una
 * llamada telefónica necesita utilizar el audio.
 *
 * No captura micrófono ni reproduce audio directamente.
 */
class LiraLiveAudioFocus(
    context: Context,
    private val onFocusLost: () -> Unit = {},
    private val onFocusGained: () -> Unit = {},
    private val onFocusDucked: (Boolean) -> Unit = {}
) : AutoCloseable {

    private val audioManager =
        context.applicationContext.getSystemService(
            Context.AUDIO_SERVICE
        ) as AudioManager

    private val mainHandler =
        Handler(Looper.getMainLooper())

    private val lock = Any()

    @Volatile
    private var focusHeld = false

    @Volatile
    private var focusRequested = false

    @Volatile
    private var closed = false

    private var focusRequest: AudioFocusRequest? = null

    /**
     * Recibe los cambios de prioridad de audio del sistema.
     */
    private val focusChangeListener =
        AudioManager.OnAudioFocusChangeListener { change ->

            when (change) {

                AudioManager.AUDIOFOCUS_GAIN -> {
                    handleFocusGained()
                }

                AudioManager.AUDIOFOCUS_LOSS -> {
                    handlePermanentFocusLoss()
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    handleTransientFocusLoss()
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    handleFocusDucked()
                }
            }
        }

    /**
     * Solicita el enfoque de audio para la conversación.
     *
     * Devuelve true cuando el sistema concede el enfoque
     * inmediatamente.
     *
     * Si el sistema retrasa la concesión, el resultado
     * se notificará posteriormente mediante onFocusGained.
     */
    fun requestFocus(): Boolean {

        synchronized(lock) {

            if (closed) {
                return false
            }

            if (focusHeld) {
                return true
            }

            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                requestModernFocus()
            } else {
                requestLegacyFocus()
            }

            focusRequested =
                result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ||
                    result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED

            focusHeld =
                result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            return focusHeld
        }
    }

    /**
     * Solicita el enfoque mediante la API moderna de Android.
     */
    private fun requestModernFocus(): Int {

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val request = AudioFocusRequest.Builder(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        )
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(true)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(
                focusChangeListener,
                mainHandler
            )
            .build()

        focusRequest = request

        return audioManager.requestAudioFocus(request)
    }

    /**
     * Solicita el enfoque en versiones anteriores a Android 8.
     */
    @Suppress("DEPRECATION")
    private fun requestLegacyFocus(): Int {

        return audioManager.requestAudioFocus(
            focusChangeListener,
            AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        )
    }

    /**
     * Gestiona la recuperación del enfoque.
     */
    private fun handleFocusGained() {

        synchronized(lock) {

            if (closed) {
                return
            }

            focusHeld = true
            focusRequested = true
        }

        mainHandler.post {
            if (!closed) {
                onFocusDucked(false)
                onFocusGained()
            }
        }
    }

    /**
     * Gestiona una pérdida temporal de enfoque.
     *
     * LIRA debe detener temporalmente su reproducción
     * y conservar la posibilidad de continuar después.
     */
    private fun handleTransientFocusLoss() {

        synchronized(lock) {

            if (closed) {
                return
            }

            focusHeld = false
        }

        mainHandler.post {
            if (!closed) {
                onFocusLost()
            }
        }
    }

    /**
     * Gestiona una pérdida permanente de enfoque.
     *
     * La sesión deberá solicitar nuevamente el enfoque
     * cuando necesite reproducir audio.
     */
    private fun handlePermanentFocusLoss() {

        synchronized(lock) {

            if (closed) {
                return
            }

            focusHeld = false
            focusRequested = false
        }

        mainHandler.post {
            if (!closed) {
                onFocusDucked(false)
                onFocusLost()
            }
        }
    }

    /**
     * Gestiona la atenuación solicitada por Android.
     *
     * No modifica directamente el volumen del AudioTrack.
     * Informa al controlador para que aplique la atenuación.
     */
    private fun handleFocusDucked() {

        synchronized(lock) {

            if (closed) {
                return
            }
        }

        mainHandler.post {
            if (!closed) {
                onFocusDucked(true)
            }
        }
    }

    /**
     * Libera el enfoque de audio.
     *
     * Puede utilizarse cuando el usuario termina
     * la conversación LIVE.
     */
    fun abandonFocus() {

        synchronized(lock) {

            if (!focusRequested) {
                focusHeld = false
                return
            }

            focusRequested = false
            focusHeld = false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

                focusRequest?.let { request ->
                    audioManager.abandonAudioFocusRequest(request)
                }

                focusRequest = null

            } else {

                abandonLegacyFocus()
            }
        }

        mainHandler.post {
            if (!closed) {
                onFocusDucked(false)
            }
        }
    }

    /**
     * Libera el enfoque en versiones anteriores a Android 8.
     */
    @Suppress("DEPRECATION")
    private fun abandonLegacyFocus() {

        audioManager.abandonAudioFocus(
            focusChangeListener
        )
    }

    /**
     * Indica si LIRA tiene actualmente el enfoque.
     */
    fun hasFocus(): Boolean {
        return !closed && focusHeld
    }

    /**
     * Indica si existe una solicitud de enfoque activa
     * o pendiente de resolución.
     */
    fun isFocusRequested(): Boolean {
        return !closed && focusRequested
    }

    /**
     * Libera definitivamente los recursos.
     */
    override fun close() {

        synchronized(lock) {

            if (closed) {
                return
            }

            closed = true

            if (focusRequested) {

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

                    focusRequest?.let { request ->
                        audioManager.abandonAudioFocusRequest(request)
                    }

                    focusRequest = null

                } else {

                    abandonLegacyFocus()
                }
            }

            focusRequested = false
            focusHeld = false
        }

        mainHandler.removeCallbacksAndMessages(null)
    }
}
