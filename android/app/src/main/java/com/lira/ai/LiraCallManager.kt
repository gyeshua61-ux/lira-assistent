package com.lira.ai

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object LiraCallManager {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate
    )

    @Volatile
    private var currentRoom: Room? = null

    @Volatile
    private var connecting = false

    @Volatile
    private var microphoneEnabled = true

    @Volatile
    private var cameraEnabled = false

    fun isConnected(): Boolean {
        return currentRoom != null
    }

    fun isConnecting(): Boolean {
        return connecting
    }

    fun isMicrophoneEnabled(): Boolean {
        return microphoneEnabled
    }

    fun isCameraEnabled(): Boolean {
        return cameraEnabled
    }

    fun connect(
        context: Context,
        serverUrl: String,
        participantToken: String,
        callType: String,
        callback: (Result<Unit>) -> Unit
    ) {
        if (serverUrl.isBlank() || participantToken.isBlank()) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "Faltan los datos de conexión de LiveKit."
                    )
                )
            )
            return
        }

        if (callType !in listOf("audio", "video")) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El tipo de llamada no es válido."
                    )
                )
            )
            return
        }

        if (connecting || currentRoom != null) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "Ya existe una conexión de llamada activa."
                    )
                )
            )
            return
        }

        connecting = true

        scope.launch {
            var room: Room? = null

            try {
                room = LiveKit.create(context.applicationContext)

                room.connect(
                    url = serverUrl,
                    token = participantToken
                )

                room.localParticipant.setMicrophoneEnabled(true)

                if (callType == "video") {
                    room.localParticipant.setCameraEnabled(true)
                }

                currentRoom = room
                microphoneEnabled = true
                cameraEnabled = callType == "video"
                connecting = false

                callback(Result.success(Unit))

            } catch (error: Exception) {
                try {
                    room?.disconnect()
                } catch (_: Exception) {
                }

                currentRoom = null
                microphoneEnabled = false
                cameraEnabled = false
                connecting = false

                callback(Result.failure(error))
            }
        }
    }

    fun setMicrophoneEnabled(
        enabled: Boolean,
        callback: (Result<Unit>) -> Unit
    ) {
        val room = currentRoom

        if (room == null) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "No hay una llamada conectada."
                    )
                )
            )
            return
        }

        scope.launch {
            try {
                room.localParticipant.setMicrophoneEnabled(enabled)
                microphoneEnabled = enabled
                callback(Result.success(Unit))
            } catch (error: Exception) {
                callback(Result.failure(error))
            }
        }
    }

    fun setCameraEnabled(
        enabled: Boolean,
        callback: (Result<Unit>) -> Unit
    ) {
        val room = currentRoom

        if (room == null) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "No hay una llamada conectada."
                    )
                )
            )
            return
        }

        scope.launch {
            try {
                room.localParticipant.setCameraEnabled(enabled)
                cameraEnabled = enabled
                callback(Result.success(Unit))
            } catch (error: Exception) {
                callback(Result.failure(error))
            }
        }
    }

    fun disconnect(
        callback: (Result<Unit>) -> Unit = {}
    ) {
        val room = currentRoom

        if (room == null) {
            connecting = false
            microphoneEnabled = false
            cameraEnabled = false
            callback(Result.success(Unit))
            return
        }

        scope.launch {
            try {
                room.disconnect()
                callback(Result.success(Unit))
            } catch (error: Exception) {
                callback(Result.failure(error))
            } finally {
                currentRoom = null
                microphoneEnabled = false
                cameraEnabled = false
                connecting = false
            }
        }
    }
}
