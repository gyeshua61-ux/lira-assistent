package com.lira.ai

import android.content.Context
import io.elevenlabs.ConversationClient
import io.elevenlabs.ConversationConfig
import io.elevenlabs.ConversationSession
import io.elevenlabs.models.ConversationStatus

/**
 * Administra la conversación de voz en tiempo real de LIRA.
 *
 * La identidad y el área de LIRA se validan en el backend.
 * Ninguna API key de ElevenLabs se almacena en Android.
 */
class LiraElevenLabsConversation(
    context: Context
) {

    private val appContext = context.applicationContext

    @Volatile
    private var activeSession: ConversationSession? = null

    /**
     * Inicia una conversación de voz usando los tokens
     * efímeros emitidos por el backend de LIRA.
     */
    suspend fun start(
        voiceSession: LiraVoiceSession,
        onStatusChange: ((ConversationStatus) -> Unit)? = null,
        onUserTranscript: ((String) -> Unit)? = null,
        onAgentResponse: ((String) -> Unit)? = null,
        onError: ((Int, String?) -> Unit)? = null
    ): ConversationSession {

        require(voiceSession.conversationToken.isNotBlank()) {
            "El token de conversación de ElevenLabs está vacío."
        }

        require(voiceSession.voiceSessionToken.isNotBlank()) {
            "El token interno de sesión de LIRA está vacío."
        }

        activeSession?.let { previousSession ->
            runCatching {
                previousSession.endSession()
            }
        }

        activeSession = null

        val config = ConversationConfig(
            conversationToken = voiceSession.conversationToken,

            customLlmExtraBody = mapOf(
                "lira_voice_session_token" to
                    voiceSession.voiceSessionToken
            ),

            textOnly = false,

            onStatusChange = { status ->
                onStatusChange?.invoke(status)
            },

            onUserTranscriptEvent = { text, _ ->
                onUserTranscript?.invoke(text)
            },

            onAgentResponseEvent = { text, _ ->
                onAgentResponse?.invoke(text)
            },

            onError = { code, message ->
                onError?.invoke(code, message)
            }
        )

        val session = ConversationClient.startSession(
            config,
            appContext
        )

        activeSession = session

        return session
    }

    /**
     * Envía un mensaje de texto durante la conversación.
     */
    fun sendUserMessage(message: String): Boolean {
        val cleanMessage = message.trim()

        if (cleanMessage.isEmpty()) {
            return false
        }

        val session = activeSession ?: return false

        session.sendUserMessage(cleanMessage)

        return true
    }

    /**
     * Activa o desactiva el micrófono.
     */
    suspend fun setMicrophoneMuted(
        muted: Boolean
    ): Boolean {
        val session = activeSession ?: return false

        session.setMicMuted(muted)

        return true
    }

    /**
     * Cambia el volumen de reproducción de LIRA.
     */
    fun setVolume(volume: Float): Boolean {
        val session = activeSession ?: return false

        session.setVolume(
            volume.coerceIn(0f, 1f)
        )

        return true
    }

    /**
     * Devuelve la sesión activa, si existe.
     */
    fun getActiveSession(): ConversationSession? {
        return activeSession
    }

    /**
     * Finaliza la conversación y libera la sesión.
     */
    suspend fun endSession() {
        val session = activeSession ?: return

        activeSession = null

        session.endSession()
    }

    /**
     * Indica si existe una sesión administrada por esta clase.
     */
    fun hasActiveSession(): Boolean {
        return activeSession != null
    }
}
