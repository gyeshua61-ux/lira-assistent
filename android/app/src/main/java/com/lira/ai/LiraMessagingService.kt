package com.lira.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class LiraMessagingService : FirebaseMessagingService() {

    companion object {
        private const val CHANNEL_ID = "lira_incoming_calls"
        private const val NOTIFICATION_ID = 7401

        const val EXTRA_INCOMING_CALL = "lira_incoming_call"
        const val EXTRA_CALL_ID = "call_id"
        const val EXTRA_CALL_TYPE = "call_type"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        registerToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        val data = message.data

        if (data["type"] != "private_call") {
            return
        }

        val callId = data["callId"]
            ?.takeIf { it.isNotBlank() }
            ?: return

        val callType = data["callType"]
            ?.takeIf { it == "audio" || it == "video" }
            ?: "audio"

        showIncomingCallNotification(
            callId = callId,
            callType = callType
        )
    }

    private fun registerToken(token: String) {
        LiraPrivateCallApi.registerDevice(token) { result ->
            result.onFailure { error ->
                android.util.Log.e(
                    "LiraMessagingService",
                    "No se pudo registrar el dispositivo FCM",
                    error
                )
            }
        }
    }

    private fun showIncomingCallNotification(
        callId: String,
        callType: String
    ) {
        createNotificationChannel()

        val openIntent = Intent(
            this,
            MainActivity::class.java
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP

            putExtra(EXTRA_INCOMING_CALL, true)
            putExtra(EXTRA_CALL_ID, callId)
            putExtra(EXTRA_CALL_TYPE, callType)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            callId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (callType == "video") {
            "Videollamada entrante"
        } else {
            "Llamada entrante"
        }

        val notification = NotificationCompat.Builder(
            this,
            CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(title)
            .setContentText("LIRA · Tienes una llamada privada")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat
                .from(this)
                .notify(NOTIFICATION_ID, notification)
        } catch (error: SecurityException) {
            android.util.Log.e(
                "LiraMessagingService",
                "No hay permiso para mostrar notificaciones",
                error
            )
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Llamadas entrantes",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notificaciones de llamadas privadas de LIRA"
            lockscreenVisibility =
                android.app.Notification.VISIBILITY_PUBLIC
        }

        val manager = getSystemService(
            Context.NOTIFICATION_SERVICE
        ) as NotificationManager

        manager.createNotificationChannel(channel)
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        FirebaseMessaging.getInstance().token
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    task.result?.let { token ->
                        registerToken(token)
                    }
                } else {
                    android.util.Log.e(
                        "LiraMessagingService",
                        "No se pudo obtener el token FCM",
                        task.exception
                    )
                }
            }

        return super.onStartCommand(
            intent,
            flags,
            startId
        )
    }
}
