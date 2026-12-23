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
import android.util.Log

/**
 * Servicio en primer plano para mantener activa
 * la experiencia conversacional LIRA LIVE.
 *
 * No captura audio ni realiza transcripciones.
 * La captura y el reconocimiento pertenecen
 * a los controladores independientes de LIRA LIVE.
 */
class LiraLiveForegroundService : Service() {

    companion object {

        private const val TAG = "LiraLiveForeground"

        private const val CHANNEL_ID = "lira_live_channel"
        private const val NOTIFICATION_ID = 1901

        const val ACTION_START =
            "com.lira.ai.action.LIVE_START"

        const val ACTION_STOP =
            "com.lira.ai.action.LIVE_STOP"

        private const val CHANNEL_NAME = "LIRA LIVE"

        /**
         * Solicita iniciar el servicio desde una actividad visible.
         */
        fun start(context: Context) {
            val intent = Intent(
                context,
                LiraLiveForegroundService::class.java
            ).apply {
                action = ACTION_START
            }

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (error: Exception) {
                Log.e(TAG, "No se pudo iniciar LIRA LIVE", error)
            }
        }

        /**
         * Solicita detener el servicio.
         */
        fun stop(context: Context) {
            val intent = Intent(
                context,
                LiraLiveForegroundService::class.java
            ).apply {
                action = ACTION_STOP
            }

            try {
                context.startService(intent)
            } catch (error: Exception) {
                Log.e(TAG, "No se pudo detener LIRA LIVE", error)
            }
        }
    }

    @Volatile
    private var serviceStarted = false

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

            ACTION_STOP -> {
                stopLiveService()
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                if (!startForegroundSafely()) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
            }

            else -> {
                Log.w(TAG, "Acción de servicio desconocida")
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }

        return START_NOT_STICKY
    }

    /**
     * Inicia la notificación persistente y declara
     * el tipo de servicio correspondiente al micrófono.
     */
    private fun startForegroundSafely(): Boolean {

        if (serviceStarted) {
            return true
        }

        return try {

            val notification = buildNotification()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )

            } else {

                startForeground(
                    NOTIFICATION_ID,
                    notification
                )
            }

            serviceStarted = true
            true

        } catch (error: Exception) {

            Log.e(
                TAG,
                "No se pudo activar el servicio en primer plano",
                error
            )

            false
        }
    }

    /**
     * Construye la notificación visible de LIRA LIVE.
     */
    private fun buildNotification(): Notification {

        val openIntent = Intent(
            this,
            MainActivity::class.java
        ).apply {
            flags =
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("LIRA LIVE")
            .setContentText("Conversación en tiempo real activa")
            .setContentIntent(pendingIntent)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    /**
     * Crea el canal de notificaciones en Android 8 o superior.
     */
    private fun createNotificationChannel() {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }

        val manager = getSystemService(
            Context.NOTIFICATION_SERVICE
        ) as NotificationManager

        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description =
                "Notificación de la conversación en tiempo real de LIRA"
            setShowBadge(false)
        }

        manager.createNotificationChannel(channel)
    }

    /**
     * Detiene el servicio y retira su notificación.
     */
    private fun stopLiveService() {

        if (serviceStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            serviceStarted = false
        }

        stopSelf()
    }

    override fun onDestroy() {

        if (serviceStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            serviceStarted = false
        }

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
