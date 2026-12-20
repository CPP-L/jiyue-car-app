package com.lin0721.linmusic.core.log

import android.content.Context
import android.os.Build
import com.lin0721.linmusic.BuildConfig

object CrashHandler : Thread.UncaughtExceptionHandler {
    private const val TAG = "CrashHandler"
    private const val PREFS_NAME = "melodia_crash_report"
    private const val KEY_LAST_CRASH = "last_crash_stack"
    private var defaultHandler: Thread.UncaughtExceptionHandler? = null
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    fun readAndClearLastCrash(context: Context): String? {
        return runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val text = prefs.getString(KEY_LAST_CRASH, null)
            if (!text.isNullOrBlank()) {
                prefs.edit().remove(KEY_LAST_CRASH).commit()
            }
            text?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            val deviceInfo = """
                |=== 应用崩溃报告 ===
                |版本: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})
                |Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})
                |设备: ${Build.MANUFACTURER} ${Build.MODEL}
                |线程: ${thread.name}
            """.trimIndent()

            val stack = android.util.Log.getStackTraceString(throwable)
            val report = "$deviceInfo\n\n$stack"

            // 同步写入 SharedPreferences，下次启动直接弹窗显示（无需文件管理器即可定位闪退）
            runCatching {
                appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    ?.edit()
                    ?.putString(KEY_LAST_CRASH, report.take(4000))
                    ?.commit()
            }

            AppLogger.e(TAG, "$deviceInfo\n异常崩溃堆栈信息:", throwable)
            runCatching {
                val dir = appContext?.getExternalFilesDir("crash")
                if (dir != null) {
                    dir.mkdirs()
                    val file = java.io.File(dir, "crash_${System.currentTimeMillis()}.txt")
                    file.writeText(report)
                }
            }

            Thread.sleep(400)
        } catch (_: Throwable) {
        } finally {
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }
}
