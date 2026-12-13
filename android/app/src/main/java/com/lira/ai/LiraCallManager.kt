package com.lira.ai

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object LiraCallManager {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate
    )

    @Volatile
    private var currentRoom: Room? = null

    @Volatile
    private var pendingRoom: Room? = null

    @Volatile
    private var connecting = false

    @Volatile
    private var disconnecting = false

    @Volatile
    private var microphoneEnabled = true

    @Volatile
    private var cameraEnabled = false

    @Volatile
    private var cameraPosition = CameraPosition.FRONT

    private var connectionJob: Job? = null

    private var connectionAttemptId = 0L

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

        if (connecting || disconnecting || currentRoom != null) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "Ya existe una conexión de llamada activa o en proceso de desconexión."
                    )
                )
            )
            return
        }

        connectionAttemptId++
        val attemptId = connectionAttemptId

        connecting = true

        val job = scope.launch(
            start = CoroutineStart.LAZY
        ) {
            var room: Room? = null

            try {
                room = LiveKit.create(
                    context.applicationContext
                )

                if (attemptId != connectionAttemptId) {
                    throw CancellationException(
                        "La conexión fue cancelada."
                    )
                }

                pendingRoom = room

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

                currentCoroutineContext().ensureActive()

                if (attemptId != connectionAttemptId) {
                    throw CancellationException(
                        "La conexión fue cancelada."
                    )
                }

                room.localParticipant.setMicrophoneEnabled(true)

                currentCoroutineContext().ensureActive()

                if (callType == "video") {
                    room.localParticipant.setCameraEnabled(true)
                }

                currentCoroutineContext().ensureActive()

                if (attemptId != connectionAttemptId) {
                    throw CancellationException(
                        "La conexión fue cancelada."
                    )
                }

                currentRoom = room
                pendingRoom = null

                microphoneEnabled = true
                cameraEnabled = callType == "video"
                cameraPosition = CameraPosition.FRONT
                connecting = false

                notifyVideoTrackListeners()
                callback(Result.success(Unit))

            } catch (error: Exception) {
                withContext(NonCancellable) {
                    if (attemptId == connectionAttemptId) {
                        roomEventsJob?.cancel()
                        roomEventsJob = null
                    }

                    try {
                        room?.disconnect()
                    } catch (_: Exception) {
                        // La limpieza continúa aunque falle disconnect.
                    }

                    if (attemptId == connectionAttemptId) {
                        currentRoom = null
                        pendingRoom = null
                        microphoneEnabled = false
                        cameraEnabled = false
                        connecting = false

                        notifyVideoTrackListeners()

                        if (error !is CancellationException) {
                            callback(Result.failure(error))
                        }
                    }
                }

            } finally {
                if (attemptId == connectionAttemptId) {
                    pendingRoom = null
                    connecting = false
                    connectionJob = null
                }
            }
        }

        connectionJob = job
        job.start()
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

                if (currentRoom === room) {
                    microphoneEnabled = enabled
                }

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

                if (currentRoom === room) {
                    cameraEnabled = enabled
                    notifyVideoTrackListeners()
                }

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

                if (currentRoom === room) {
                    cameraPosition = nextPosition
                    notifyVideoTrackListeners()
                }

                callback(Result.success(Unit))

            } catch (error: Exception) {
                callback(Result.failure(error))
            }
        }
    }
        fun disconnect(
        callback: (Result<Unit>) -> Unit = {}
    ) {
        if (disconnecting) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "La llamada ya se está desconectando."
                    )
                )
            )
            return
        }

        val job = connectionJob
        val connectedRoom = currentRoom

        disconnecting = true

        // Invalidar cualquier intento de conexión anterior.
        connectionAttemptId++
        connecting = false
        currentRoom = null

        if (job != null) {
            job.cancel()

            scope.launch {
                var result: Result<Unit> = Result.success(Unit)

                try {
                    // Esperar a que termine la limpieza de connect().
                    job.cancelAndJoin()

                    // La conexión pudo completarse justo antes
                    // de que se solicitara la desconexión.
                    connectedRoom?.disconnect()

                } catch (error: Exception) {
                    result = Result.failure(error)

                } finally {
                    if (connectionJob === job) {
                        connectionJob = null
                    }

                    roomEventsJob?.cancel()
                    roomEventsJob = null

                    pendingRoom = null
                    currentRoom = null
                    microphoneEnabled = false
                    cameraEnabled = false
                    cameraPosition = CameraPosition.FRONT
                    connecting = false
                    disconnecting = false

                    notifyVideoTrackListeners()
                }

                callback(result)
            }

            return
        }

        if (connectedRoom == null) {
            roomEventsJob?.cancel()
            roomEventsJob = null

            pendingRoom = null
            microphoneEnabled = false
            cameraEnabled = false
            cameraPosition = CameraPosition.FRONT
            connecting = false
            disconnecting = false

            notifyVideoTrackListeners()
            callback(Result.success(Unit))
            return
        }

        scope.launch {
            var result: Result<Unit> = Result.success(Unit)

            try {
                connectedRoom.disconnect()

            } catch (error: Exception) {
                result = Result.failure(error)

            } finally {
                roomEventsJob?.cancel()
                roomEventsJob = null

                pendingRoom = null
                currentRoom = null
                microphoneEnabled = false
                cameraEnabled = false
                cameraPosition = CameraPosition.FRONT
                connecting = false
                disconnecting = false

                notifyVideoTrackListeners()
            }

            callback(result)
        }
    }
}
