
package com.lira.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Gestiona el enfoque y el modo de comunicación de LIRA LIVE.
 *
 * LIRA LIVE utiliza el perfil de comunicación de Android,
 * en lugar del perfil multimedia convencional.
 *
 * El modo y el altavoz anteriores se restauran al finalizar.
 */
class LiraLiveAudioFocus(
    context: Context,
    private val onFocusLost: () -> Unit = {},
    private val onFocusGained: () -> Unit = {},
    private val onFocusDucked: (Boolean) -> Unit = {},
    private val onFocusTransientLost: () -> Unit = {}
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

    private var previousAudioMode: Int? = null
    private var previousSpeakerphoneState: Boolean? = null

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
     * Solicita prioridad de audio y activa el modo comunicación.
     */
    fun requestFocus(): Boolean {
        synchronized(lock) {
            if (closed) {
                return false
            }

            if (focusHeld) {
                return true
            }

            val result =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    requestModernFocus()
                } else {
                    requestLegacyFocus()
                }

            focusRequested =
                result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ||
                    result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED

            focusHeld =
                result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            if (focusHeld) {
                activateCommunicationMode()
            }

            return focusHeld
        }
    }

    /**
     * Solicita prioridad con atributos de comunicación de voz.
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
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(
                focusChangeListener,
                mainHandler
            )
            .build()

        focusRequest = request

        return audioManager.requestAudioFocus(request)
    }

    /**
     * Compatibilidad con versiones anteriores a Android 8.
     */
    @Suppress("DEPRECATION")
    private fun requestLegacyFocus(): Int {
        return audioManager.requestAudioFocus(
            focusChangeListener,
            AudioManager.STREAM_VOICE_CALL,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        )
    }

    /**
     * Activa el perfil de comunicación y conserva
     * la configuración que tenía el teléfono.
     */
    @Suppress("DEPRECATION")
    private fun activateCommunicationMode() {
        if (previousAudioMode == null) {
            previousAudioMode = audioManager.mode
            previousSpeakerphoneState =
                audioManager.isSpeakerphoneOn
        }

        try {
            audioManager.mode =
                AudioManager.MODE_IN_COMMUNICATION

            audioManager.isSpeakerphoneOn = true
        } catch (_: Exception) {
            // La sesión puede continuar si el dispositivo
            // no permite modificar alguna opción de audio.
        }
    }

    /**
     * Restaura el modo y el altavoz anteriores.
     */
    @Suppress("DEPRECATION")
    private fun restoreCommunicationMode() {
        val oldMode = previousAudioMode
        val oldSpeaker = previousSpeakerphoneState

        previousAudioMode = null
        previousSpeakerphoneState = null

        try {
            if (oldSpeaker != null) {
                audioManager.isSpeakerphoneOn = oldSpeaker
            }

            if (oldMode != null) {
                audioManager.mode = oldMode
            }
        } catch (_: Exception) {
            // Restauración defensiva.
        }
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
            activateCommunicationMode()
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
                onFocusTransientLost()
            }
        }
    }

    /**
     * Gestiona una pérdida permanente de enfoque.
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
     * Gestiona la atenuación de audio.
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
     * Libera el enfoque y restaura el audio del teléfono.
     */
    fun abandonFocus() {
        synchronized(lock) {
            if (focusRequested) {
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
            } else {
                focusHeld = false
            }

            restoreCommunicationMode()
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
        audioManager.abandonAudioFocus(focusChangeListener)
    }

    fun hasFocus(): Boolean {
        return !closed && focusHeld
    }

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

            restoreCommunicationMode()
        }

        mainHandler.removeCallbacksAndMessages(null)
    }
}
