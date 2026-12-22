package com.lira.ai

import android.content.Context
import io.elevenlabs.ConversationClient
import io.elevenlabs.ConversationConfig
import io.elevenlabs.ConversationSession
import io.elevenlabs.models.ConversationStatus
import io.elevenlabs.models.DisconnectionDetails

/**
 * Administra la conversación de voz en tiempo real de LIRA.
 *
 * La identidad y el área de LIRA se validan en el backend.
 * Ninguna API key de ElevenLabs se almacena en Android.
 */
class LiraElevenLabsConversation(context: Context) {

    private val appContext = context.applicationContext

    @Volatile
    private var activeSession: ConversationSession? = null

    @Volatile
    private var connected: Boolean = false

    /**
     * Inicia una conversación usando los tokens efímeros del backend.
     * El retorno de esta función significa que el SDK creó la sesión,
     * no que la conexión de red ya esté establecida.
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

        val previous = activeSession
        activeSession = null
        connected = false

        if (previous != null) {
            runCatching { previous.endSession() }
        }

        val config = ConversationConfig(
            conversationToken = voiceSession.conversationToken,
            customLlmExtraBody = mapOf(
                "lira_voice_session_token" to voiceSession.voiceSessionToken
            ),
            textOnly = false,
            onStatusChange = { status ->
                connected = status == ConversationStatus.CONNECTED
                if (
                    status == ConversationStatus.DISCONNECTED ||
                    status == ConversationStatus.ERROR
                ) {
                    connected = false
                }
                onStatusChange?.invoke(status)
            },
            onDisconnect = { details ->
                connected = false
                when (details) {
                    is DisconnectionDetails.Error -> {
                        val exception = details.exception
                        val reason = exception.localizedMessage
                            ?.takeIf { it.isNotBlank() }
                            ?: exception.javaClass.simpleName
                        onError?.invoke(-1, "Fallo de conexión WebRTC/LiveKit: $reason")
                    }
                    DisconnectionDetails.Agent -> {
                        onError?.invoke(-1, "ElevenLabs o el agente cerró la sesión.")
                    }
                    DisconnectionDetails.User -> {
                        // Desconexión iniciada por la aplicación o por el usuario.
                    }
                }
            },
            onUserTranscriptEvent = { text, _ ->
                onUserTranscript?.invoke(text)
            },
            onAgentResponseEvent = { text, _ ->
                onAgentResponse?.invoke(text)
            },
            onError = { code, message ->
                connected = false
                onError?.invoke(code, message)
            }
        )

        val session = ConversationClient.startSession(config, appContext)
        activeSession = session
        return session
    }

    /**
     * Envía texto únicamente mientras el SDK informa conexión activa.
     */
    fun sendUserMessage(message: String): Boolean {
        val cleanMessage = message.trim()
        if (cleanMessage.isEmpty() || !connected) return false

        val session = activeSession ?: return false
        return try {
            session.sendUserMessage(cleanMessage)
            true
        } catch (_: Exception) {
            connected = false
            false
        }
    }

    /**
     * Cambia el estado del micrófono solo con una sesión conectada.
     */
    suspend fun setMicrophoneMuted(muted: Boolean): Boolean {
        if (!connected) return false
        val session = activeSession ?: return false

        return try {
            session.setMicMuted(muted)
            true
        } catch (_: Exception) {
            connected = false
            false
        }
    }

    /**
     * Cambia el volumen de reproducción de LIRA.
     */
    fun setVolume(volume: Float): Boolean {
        if (!connected) return false
        val session = activeSession ?: return false

        return try {
            session.setVolume(volume.coerceIn(0f, 1f))
            true
        } catch (_: Exception) {
            connected = false
            false
        }
    }

    fun getActiveSession(): ConversationSession? = activeSession

    /**
     * Finaliza la conversación y libera la sesión administrada.
     */
    suspend fun endSession() {
        val session = activeSession
        activeSession = null
        connected = false

        if (session != null) {
            session.endSession()
        }
    }

    fun hasActiveSession(): Boolean = connected && activeSession != null
}
