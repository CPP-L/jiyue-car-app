package com.hchen.superlyricapi

import android.os.IBinder
import android.os.RemoteException
import android.os.SystemClock
import com.lin0721.linmusic.core.log.AppLogger

object SuperLyricHelper {
    private const val TAG = "SuperLyricHelper"
    private const val PROBE_RETRY_INTERVAL_MS = 60_000L

    @Volatile
    private var mManager: ISuperLyricManager? = null

    // 服务未挂载时限频重探，每次逐句发送都反射查询并刷日志没有意义
    private var lastProbeFailedAtMs = 0L

    @Volatile
    private var unavailableLogged = false

    private class ServiceUnavailableException(message: String, cause: Throwable? = null) :
        IllegalStateException(message, cause)

    val isAvailable: Boolean
        get() {
            return try {
                ensureManager()
                mManager != null
            } catch (_: Exception) {
                false
            }
        }

    fun sendLyric(data: SuperLyricData): Boolean {
        return try {
            ensureManager()
            ensurePublisherRegistered()
            mManager?.sendLyric(data)
            true
        } catch (e: Exception) {
            logFailure("sendLyric", e)
            false
        }
    }

    fun sendStop(data: SuperLyricData): Boolean {
        return try {
            ensureManager()
            ensurePublisherRegistered()
            mManager?.sendStop(data)
            true
        } catch (e: Exception) {
            logFailure("sendStop", e)
            false
        }
    }

    fun registerPublisher(): Boolean {
        return try {
            ensureManager()
            mManager?.registerPublisher()
            true
        } catch (e: Exception) {
            logFailure("registerPublisher", e)
            false
        }
    }

    fun unregisterPublisher(): Boolean {
        return try {
            ensureManager()
            mManager?.unregisterPublisher()
            true
        } catch (e: Exception) {
            logFailure("unregisterPublisher", e)
            false
        }
    }

    fun isPublisherRegistered(): Boolean {
        return try {
            ensureManager()
            mManager?.isPublisherRegistered ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun logFailure(action: String, e: Exception) {
        if (e !is ServiceUnavailableException) {
            AppLogger.w(TAG, "$action 失败: ${e.message}")
            return
        }
        if (unavailableLogged) return
        unavailableLogged = true
        AppLogger.w(TAG, "$action 失败: ${e.message}，服务恢复前不再记录")
    }

    @Synchronized
    private fun ensureManager() {
        if (mManager != null) return

        val now = SystemClock.elapsedRealtime()
        if (lastProbeFailedAtMs != 0L && now - lastProbeFailedAtMs < PROBE_RETRY_INTERVAL_MS) {
            throw ServiceUnavailableException("SuperLyric 服务未挂载")
        }

        try {
            val smClass = Class.forName("android.os.ServiceManager")
            val getServiceMethod = smClass.getMethod("getService", String::class.java)
            val iBinder = getServiceMethod.invoke(null, "super_lyric") as? IBinder
                ?: throw IllegalStateException("SuperLyric 服务未挂载")

            iBinder.linkToDeath({
                mManager = null
            }, 0)
            mManager = ISuperLyricManager.Stub.asInterface(iBinder)
            lastProbeFailedAtMs = 0L
            unavailableLogged = false
        } catch (e: Exception) {
            mManager = null
            lastProbeFailedAtMs = now
            throw ServiceUnavailableException("获取 SuperLyricManager 失败: ${e.message}", e)
        }
    }

    private fun ensurePublisherRegistered() {
        val registered = try {
            mManager?.isPublisherRegistered ?: false
        } catch (_: RemoteException) {
            false
        }
        if (!registered) {
            mManager?.registerPublisher()
        }
    }
}
