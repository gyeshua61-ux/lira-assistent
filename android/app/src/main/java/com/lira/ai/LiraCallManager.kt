
package com.lira.ai

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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

    @Volatile
    private var cameraPosition = CameraPosition.FRONT

    private var roomEventsJob: Job? = null

    private val videoTrackListeners =
        CopyOnWriteArraySet<() -> Unit>()

    private fun notifyVideoTrackListeners() {
        videoTrackListeners.forEach { listener ->
            try {
                listener()
            } catch (_: Exception) {
                // Un listener no debe interrumpir los demás.
            }
        }
    }

    fun addVideoTrackListener(
        listener: () -> Unit
    ): () -> Unit {
        videoTrackListeners.add(listener)

        try {
            listener()
        } catch (_: Exception) {
            // La conexión no depende del listener.
        }

        return {
            videoTrackListeners.remove(listener)
        }
    }

    fun getRoom(): Room? {
        return currentRoom
    }

    fun getLocalVideoTrack(): LocalVideoTrack? {
        val room = currentRoom ?: return null

        return room.localParticipant
            .getTrackPublication(Track.Source.CAMERA)
            ?.track as? LocalVideoTrack
    }

    fun getRemoteVideoTrack(): VideoTrack? {
        val room = currentRoom ?: return null

        return room.remoteParticipants.values
            .firstOrNull()
            ?.getTrackPublication(Track.Source.CAMERA)
            ?.track as? VideoTrack
    }

    fun isFrontCamera(): Boolean {
        return cameraPosition == CameraPosition.FRONT
    }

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

                roomEventsJob?.cancel()
                roomEventsJob = scope.launch {
                    room.events.collect {
                        notifyVideoTrackListeners()
                    }
                }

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
                cameraPosition = CameraPosition.FRONT
                connecting = false

                notifyVideoTrackListeners()
                callback(Result.success(Unit))

            } catch (error: Exception) {
                roomEventsJob?.cancel()
                roomEventsJob = null

                try {
                    room?.disconnect()
                } catch (_: Exception) {
                }

                currentRoom = null
                microphoneEnabled = false
                cameraEnabled = false
                connecting = false

                notifyVideoTrackListeners()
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

                notifyVideoTrackListeners()
                callback(Result.success(Unit))
            } catch (error: Exception) {
                callback(Result.failure(error))
            }
        }
    }

    fun switchCamera(
        callback: (Result<Unit>) -> Unit
    ) {
        if (!cameraEnabled) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "La cámara está desactivada."
                    )
                )
            )
            return
        }

        val localTrack = getLocalVideoTrack()

        if (localTrack == null) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "No se encontró la pista de vídeo local."
                    )
                )
            )
            return
        }

        scope.launch {
            try {
                val nextPosition =
                    if (cameraPosition == CameraPosition.FRONT) {
                        CameraPosition.BACK
                    } else {
                        CameraPosition.FRONT
                    }

                localTrack.switchCamera(
                    position = nextPosition
                )

                cameraPosition = nextPosition
                notifyVideoTrackListeners()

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
            roomEventsJob?.cancel()
            roomEventsJob = null

            connecting = false
            microphoneEnabled = false
            cameraEnabled = false

            notifyVideoTrackListeners()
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
                roomEventsJob?.cancel()
                roomEventsJob = null

                currentRoom = null
                microphoneEnabled = false
                cameraEnabled = false
                connecting = false
                cameraPosition = CameraPosition.FRONT

                notifyVideoTrackListeners()
            }
        }
    }
}
 
