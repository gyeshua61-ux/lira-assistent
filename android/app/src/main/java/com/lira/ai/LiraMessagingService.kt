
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

        private const val CHANNEL_ID = "lira_private_calls"
        private const val NOTIFICATION_ID = 7301

        fun start(
            context: Context,
            callId: String,
            callType: String
        ) {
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

        fun end(context: Context) {
            val intent = Intent(
                context,
                LiraPrivateCallService::class.java
            ).apply {
                action = ACTION_END
            }

            context.startService(intent)
        }
    }

    private var activeCallId: String? = null
    private var activeCallType: String = "audio"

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
                val callId = intent.getStringExtra(EXTRA_CALL_ID)
                val callType = intent.getStringExtra(EXTRA_CALL_TYPE)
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

                startCallForeground()
            }

            ACTION_END -> {
                finishCall()
            }

            else -> {
                stopSelf(startId)
            }
        }

        return START_NOT_STICKY
    }

    private fun startCallForeground() {
        val notification = buildNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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

    private fun buildNotification(): Notification {
        val endIntent = Intent(
            this,
            LiraPrivateCallService::class.java
        ).apply {
            action = ACTION_END
        }

        val endPendingIntent = PendingIntent.getService(
            this,
            7302,
            endIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (activeCallType == "video") {
            "Videollamada privada"
        } else {
            "Llamada privada"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(title)
            .setContentText("LIRA · Llamada en curso")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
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
            description = "Notificaciones de llamadas privadas de LIRA"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val manager = getSystemService(
            NotificationManager::class.java
        )

        manager.createNotificationChannel(channel)
    }

    private fun finishCall() {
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }

        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
