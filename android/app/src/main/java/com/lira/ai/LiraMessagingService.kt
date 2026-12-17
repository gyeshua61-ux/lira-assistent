package com.lira.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.net.URL
import javax.net.ssl.HttpsURLConnection

class LiraMessagingService : FirebaseMessagingService() {

    companion object {
        private const val CHANNEL_ID = "lira_incoming_calls"

        private const val EXTRA_CALL_ACTION = "call_action"
        private const val EXTRA_CALLER_NAME = "caller_name"
        private const val EXTRA_CALLER_LIRA_ID = "caller_lira_id"
        private const val EXTRA_CALLER_PHOTO_URL = "caller_photo_url"

        private const val ACTION_ACCEPT = "accept"
        private const val ACTION_REJECT = "reject"
        private const val ACTION_OPEN = "open"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerCurrentToken()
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
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return

        val callType = data["callType"]
            ?.takeIf { it == "audio" || it == "video" }
            ?: "audio"

        val callerName = data["callerName"]
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "Contacto LIRA"

        val callerLiraId = data["callerLiraId"]
            ?.trim()
            .orEmpty()

        val callerPhotoUrl = data["callerPhotoUrl"]
            ?.trim()
            .orEmpty()

        showIncomingCallNotification(
            callId = callId,
            callType = callType,
            callerName = callerName,
            callerLiraId = callerLiraId,
            callerPhotoUrl = callerPhotoUrl
        )
    }

    private fun registerCurrentToken() {
        FirebaseMessaging.getInstance().token
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    task.result?.let { token ->
                        if (token.isNotBlank()) {
                            registerToken(token)
                        }
                    }
                } else {
                    android.util.Log.e(
                        "LiraMessagingService",
                        "No se pudo obtener el token FCM",
                        task.exception
                    )
                }
            }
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
        callType: String,
        callerName: String,
        callerLiraId: String,
        callerPhotoUrl: String
    ) {
        createNotificationChannel()

        val notificationId = callId.hashCode()

        val openPendingIntent = createCallPendingIntent(
            callId = callId,
            callType = callType,
            callerName = callerName,
            callerLiraId = callerLiraId,
            callerPhotoUrl = callerPhotoUrl,
            action = ACTION_OPEN,
            requestCode = notificationId
        )

        val acceptPendingIntent = createCallPendingIntent(
            callId = callId,
            callType = callType,
            callerName = callerName,
            callerLiraId = callerLiraId,
            callerPhotoUrl = callerPhotoUrl,
            action = ACTION_ACCEPT,
            requestCode = notificationId + 1
        )

        val rejectPendingIntent = createCallPendingIntent(
            callId = callId,
            callType = callType,
            callerName = callerName,
            callerLiraId = callerLiraId,
            callerPhotoUrl = callerPhotoUrl,
            action = ACTION_REJECT,
            requestCode = notificationId + 2
        )

        val title = if (callType == "video") {
            "Videollamada entrante"
        } else {
            "Llamada entrante"
        }

        val detail = buildString {
            append(callerName)

            if (callerLiraId.isNotBlank()) {
                append(" · @")
                append(callerLiraId.removePrefix("@"))
            }
        }

        val notification = buildIncomingNotification(
            title = title,
            detail = detail,
            contentIntent = openPendingIntent,
            acceptIntent = acceptPendingIntent,
            rejectIntent = rejectPendingIntent,
            largeIcon = null
        )

        try {
            NotificationManagerCompat
                .from(this)
                .notify(notificationId, notification)
        } catch (error: SecurityException) {
            android.util.Log.e(
                "LiraMessagingService",
                "No hay permiso para mostrar notificaciones",
                error
            )
            return
        }

        if (callerPhotoUrl.startsWith("https://")) {
            loadCallerPhotoAsync(
                photoUrl = callerPhotoUrl,
                notificationId = notificationId,
                title = title,
                detail = detail,
                openIntent = openPendingIntent,
                acceptIntent = acceptPendingIntent,
                rejectIntent = rejectPendingIntent
            )
        }
    }

    private fun createCallPendingIntent(
        callId: String,
        callType: String,
        callerName: String,
        callerLiraId: String,
        callerPhotoUrl: String,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(
            this,
            PrivateCallActivity::class.java
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP

            putExtra(
                PrivateCallActivity.EXTRA_CALL_ID,
                callId
            )

            putExtra(
                PrivateCallActivity.EXTRA_CALL_TYPE,
                callType
            )

            putExtra(
                PrivateCallActivity.EXTRA_OUTGOING,
                false
            )

            putExtra(EXTRA_CALL_ACTION, action)
            putExtra(EXTRA_CALLER_NAME, callerName)
            putExtra(EXTRA_CALLER_LIRA_ID, callerLiraId)
            putExtra(EXTRA_CALLER_PHOTO_URL, callerPhotoUrl)
        }

        return PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )
    }
        private fun buildIncomingNotification(
        title: String,
        detail: String,
        contentIntent: PendingIntent,
        acceptIntent: PendingIntent,
        rejectIntent: PendingIntent,
        largeIcon: Bitmap?
    ): android.app.Notification {
        val builder = NotificationCompat.Builder(
            this,
            CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$detail\nLlamada privada de LIRA")
            )
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(false)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .setFullScreenIntent(contentIntent, true)
            .addAction(
                android.R.drawable.sym_action_call,
                "Contestar",
                acceptIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Rechazar",
                rejectIntent
            )

        if (largeIcon != null) {
            builder.setLargeIcon(largeIcon)
        }

        return builder.build()
    }

    private fun loadCallerPhotoAsync(
        photoUrl: String,
        notificationId: Int,
        title: String,
        detail: String,
        openIntent: PendingIntent,
        acceptIntent: PendingIntent,
        rejectIntent: PendingIntent
    ) {
        Thread({
            var connection: HttpsURLConnection? = null

            try {
                connection = URL(photoUrl)
                    .openConnection() as HttpsURLConnection

                connection.connectTimeout = 5000
                connection.readTimeout = 5000
                connection.instanceFollowRedirects = true
                connection.connect()

                val bitmap = connection.inputStream.use {
                    BitmapFactory.decodeStream(it)
                } ?: return@Thread

                val updatedNotification =
                    buildIncomingNotification(
                        title = title,
                        detail = detail,
                        contentIntent = openIntent,
                        acceptIntent = acceptIntent,
                        rejectIntent = rejectIntent,
                        largeIcon = bitmap
                    )

                NotificationManagerCompat
                    .from(this)
                    .notify(
                        notificationId,
                        updatedNotification
                    )

            } catch (error: Exception) {
                android.util.Log.w(
                    "LiraMessagingService",
                    "No se pudo cargar la foto del contacto",
                    error
                )
            } finally {
                connection?.disconnect()
            }
        }, "LiraCallPhotoLoader").apply {
            isDaemon = true
            start()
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
            description =
                "Notificaciones de llamadas privadas de LIRA"

            lockscreenVisibility =
                android.app.Notification.VISIBILITY_PUBLIC
        }

        val manager = getSystemService(
            Context.NOTIFICATION_SERVICE
        ) as NotificationManager

        manager.createNotificationChannel(channel)
    }
}
