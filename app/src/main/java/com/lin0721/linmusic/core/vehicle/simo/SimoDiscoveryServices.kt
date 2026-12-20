package com.lin0721.linmusic.core.vehicle.simo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.lin0721.linmusic.R
import com.lin0721.linmusic.core.log.AppLogger

private const val TAG = "SimoDiscovery"
private const val BOOTSTRAP_CHANNEL_ID = "simo_playback_bootstrap"
private const val BOOTSTRAP_NOTIFICATION_ID = 49102

/**
 * 小宇宙外观适配发现服务（kmp.buquee.simo.companion.adapter.DISCOVER）。
 */
class SimoAdapterDiscoveryService : Service() {
    override fun onBind(intent: Intent?): IBinder? {
        runCatching { SimoCompanionManager.ensureStarted(applicationContext) }
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLogger.i(TAG, "SimoAdapterDiscoveryService started action=${intent?.action}")
        runCatching { SimoCompanionManager.ensureStarted(applicationContext) }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}

/**
 * 小宇宙播放引导发现服务（kmp.buquee.simo.companion.playback.DISCOVER）。
 *
 * 注意：小宇宙 Host 可能通过 startForegroundService() 拉起本服务，
 * 因此在 onStartCommand 中必须先调用 startForeground() 再 stopSelf()，
 * 避免 Android 12+ 抛出 ForegroundServiceDidNotStartInTimeException 导致闪退。
 */
class SimoPlaybackBootstrapService : Service() {
    override fun onBind(intent: Intent?): IBinder? {
        runCatching { SimoCompanionManager.ensureStarted(applicationContext) }
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLogger.i(TAG, "SimoPlaybackBootstrapService started action=${intent?.action}")
        promoteForegroundSafely()
        runCatching { SimoCompanionManager.ensureStarted(applicationContext) }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun promoteForegroundSafely() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(NotificationManager::class.java)
                if (nm != null && nm.getNotificationChannel(BOOTSTRAP_CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        BOOTSTRAP_CHANNEL_ID,
                        "车机媒体同步",
                        NotificationManager.IMPORTANCE_MIN
                    ).apply {
                        setShowBadge(false)
                        setSound(null, null)
                    }
                    nm.createNotificationChannel(channel)
                }
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, BOOTSTRAP_CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val notification = builder
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Melodia车机版")
                .setContentText("正在连接车机媒体服务")
                .setOngoing(true)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    BOOTSTRAP_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(BOOTSTRAP_NOTIFICATION_ID, notification)
            }
        }.onFailure {
            AppLogger.w(TAG, "SimoPlaybackBootstrapService startForeground 跳过", it)
        }
    }
}
