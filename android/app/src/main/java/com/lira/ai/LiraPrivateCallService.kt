
package com.lira.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class LiraPrivateCallService : Service() {

    companion object {
        const val ACTION_START =
            "com.lira.ai.action.PRIVATE_CALL_START"

        const val ACTION_END =
            "com.lira.ai.action.PRIVATE_CALL_END"

        const val EXTRA_CALL_ID = "call_id"
        const val EXTRA_CALL_TYPE = "call_type"
        const val EXTRA_REJOIN = "rejoin_call"

        private const val CHANNEL_ID = "lira_private_calls"
        private const val NOTIFICATION_ID = 7301
        private const val CONTENT_REQUEST_CODE = 7302
        private const val END_REQUEST_CODE = 7303

        private const val PREFS_NAME = "lira_active_private_call"
        private const val PREF_CALL_ID = "call_id"
        private const val PREF_CALL_TYPE = "call_type"
        private const val PREF_CALL_PHASE = "call_phase"

        private const val PHASE_RINGING = "ringing"
        private const val PHASE_CONNECTING = "connecting"
        private const val PHASE_ACTIVE = "active"

        private fun preferences(context: Context) =
            context.applicationContext.getSharedPreferences(
                PREFS_NAME,
                Context.MODE_PRIVATE
            )

        /**
         * Guarda la llamada antes de iniciar o aceptar la conexión.
         * commit() se utiliza para que el dato quede escrito
         * inmediatamente antes de que Android pueda destruir el proceso.
         */
        fun saveActiveCall(
            context: Context,
            callId: String,
            callType: String,
            phase: String = PHASE_ACTIVE
        ) {
            require(callId.isNotBlank()) {
                "El identificador de llamada no puede estar vacío."
            }

            require(callType == "audio" || callType == "video") {
                "Tipo de llamada no válido."
            }

            require(
                phase in listOf(
                    PHASE_RINGING,
                    PHASE_CONNECTING,
                    PHASE_ACTIVE
                )
            ) {
                "Estado de llamada no válido."
            }

            preferences(context).edit()
                .putString(PREF_CALL_ID, callId)
                .putString(PREF_CALL_TYPE, callType)
                .putString(PREF_CALL_PHASE, phase)
                .commit()
        }

        /**
         * Elimina la llamada guardada.
         * Si se proporciona un ID, evita borrar una llamada
         * distinta que pudiera haberse guardado posteriormente.
         */
        fun clearActiveCall(
            context: Context,
            callId: String? = null
        ) {
            val prefs = preferences(context)
            val savedCallId = prefs.getString(PREF_CALL_ID, null)

            if (
                !callId.isNullOrBlank() &&
                savedCallId != callId
            ) {
                return
            }

            prefs.edit()
                .remove(PREF_CALL_ID)
                .remove(PREF_CALL_TYPE)
                .remove(PREF_CALL_PHASE)
                .commit()
        }

        private data class SavedCall(
            val callId: String,
            val callType: String,
            val phase: String
        )

        private fun readActiveCall(
            context: Context
        ): SavedCall? {
            val prefs = preferences(context)
            val callId = prefs.getString(PREF_CALL_ID, null)
                ?: return null

            val callType = prefs.getString(
                PREF_CALL_TYPE,
                "audio"
            ) ?: "audio"

            val phase = prefs.getString(
                PREF_CALL_PHASE,
                PHASE_ACTIVE
            ) ?: PHASE_ACTIVE

            if (
                callId.isBlank() ||
                callType !in listOf("audio", "video")
            ) {
                clearActiveCall(context)
                return null
            }

            return SavedCall(
                callId = callId,
                callType = callType,
                phase = phase
            )
        }

        fun start(
            context: Context,
            callId: String,
            callType: String
        ) {
            require(callId.isNotBlank()) {
                "El identificador de llamada no puede estar vacío."
            }

            require(callType == "audio" || callType == "video") {
                "Tipo de llamada no válido."
            }

            saveActiveCall(
                context = context,
                callId = callId,
                callType = callType,
                phase = PHASE_ACTIVE
            )

            val intent = Intent(
                context,
                LiraPrivateCallService::class.java
            ).apply {
                action = ACTION_START
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_CALL_TYPE, callType)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun end(
            context: Context,
            callId: String? = null
        ) {
            val intent = Intent(
                context,
                LiraPrivateCallService::class.java
            ).apply {
                action = ACTION_END

                if (!callId.isNullOrBlank()) {
                    putExtra(EXTRA_CALL_ID, callId)
                }
            }

            context.startService(intent)
        }
    }

    private var activeCallId: String? = null
    private var activeCallType: String = "audio"
    private var finishing = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        when (intent?.action) {
            ACTION_START -> {
                val callId =
                    intent.getStringExtra(EXTRA_CALL_ID)

                val callType =
                    intent.getStringExtra(EXTRA_CALL_TYPE)
                        ?: "audio"

                if (
                    callId.isNullOrBlank() ||
                    callType !in listOf("audio", "video")
                ) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }

                activeCallId = callId
                activeCallType = callType
                finishing = false

                saveActiveCall(
                    this,
                    callId,
                    callType,
                    PHASE_ACTIVE
                )

                startCallForeground(recovered = false)
                return START_STICKY
            }

            ACTION_END -> {
                val requestedCallId =
                    intent.getStringExtra(EXTRA_CALL_ID)

                if (!requestedCallId.isNullOrBlank()) {
                    activeCallId = requestedCallId
                } else if (activeCallId.isNullOrBlank()) {
                    activeCallId =
                        readActiveCall(this)?.callId
                }

                finishCall()
                return START_NOT_STICKY
            }

            null -> {
                /*
                 * Android puede recrear el servicio con intent null
                 * después de terminar el proceso de la aplicación.
                 *
                 * En ese caso solo se restaura la notificación.
                 * La reconexión a LiveKit se realizará desde la
                 * Activity, cuando el usuario vuelva a la llamada.
                 */
                val savedCall = readActiveCall(this)

                if (savedCall == null) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }

                activeCallId = savedCall.callId
                activeCallType = savedCall.callType
                finishing = false

                startCallForeground(recovered = true)
                return START_STICKY
            }

            else -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
    }

    private fun startCallForeground(
        recovered: Boolean
    ) {
        val notification = buildNotification(recovered)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            /*
             * Al recuperar el servicio no se declaran los tipos
             * microphone ni camera. Android no debe intentar
             * reactivar esos recursos desde segundo plano.
             */
            var serviceTypes =
                ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL

            if (!recovered) {
                serviceTypes =
                    serviceTypes or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

                if (activeCallType == "video") {
                    serviceTypes =
                        serviceTypes or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                }
            }

            startForeground(
                NOTIFICATION_ID,
                notification,
                serviceTypes
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
            )
        } else {
            startForeground(
                NOTIFICATION_ID,
                notification
            )
        }
    }

    private fun buildNotification(
        recovered: Boolean
    ): Notification {
        val callId = activeCallId.orEmpty()

        val returnIntent = Intent(
            this,
            PrivateCallActivity::class.java
        ).apply {
            putExtra(
                PrivateCallActivity.EXTRA_CALL_ID,
                callId
            )

            putExtra(
                PrivateCallActivity.EXTRA_CALL_TYPE,
                activeCallType
            )

            putExtra(
                PrivateCallActivity.EXTRA_OUTGOING,
                false
            )

            putExtra(EXTRA_REJOIN, true)

            flags =
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        val contentPendingIntent = PendingIntent.getActivity(
            this,
            CONTENT_REQUEST_CODE,
            returnIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val endIntent = Intent(
            this,
            LiraPrivateCallService::class.java
        ).apply {
            action = ACTION_END
            putExtra(EXTRA_CALL_ID, callId)
        }

        val endPendingIntent = PendingIntent.getService(
            this,
            END_REQUEST_CODE,
            endIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (activeCallType == "video") {
            "Videollamada privada"
        } else {
            "Llamada privada"
        }

        val message = if (recovered) {
            "LIRA · Toca para recuperar la llamada"
        } else {
            "LIRA · Llamada en curso"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(title)
            .setContentText(message)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Finalizar",
                endPendingIntent
            )
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Llamadas privadas",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description =
                "Notificaciones de llamadas privadas de LIRA"

            lockscreenVisibility =
                Notification.VISIBILITY_PUBLIC
        }

        val manager = getSystemService(
            NotificationManager::class.java
        )

        manager.createNotificationChannel(channel)
    }

    private fun finishCall() {
        if (finishing) return

        finishing = true

        val callId = activeCallId

        LiraCallManager.disconnect {
            if (!callId.isNullOrBlank()) {
                LiraPrivateCallApi.endCall(
                    callId = callId,
                    action = "end"
                ) {
                    stopCallService()
                }
            } else {
                stopCallService()
            }
        }
    }

    private fun stopCallService() {
        val callId = activeCallId

        if (!callId.isNullOrBlank()) {
            clearActiveCall(
                context = this,
                callId = callId
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }

        activeCallId = null
        activeCallType = "audio"
        finishing = false

        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
