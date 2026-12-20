package com.lin0721.linmusic.core.log

import android.content.Context
import com.lin0721.linmusic.core.AppEnvironment
import java.io.File

fun AppLogger.init(context: Context) {
    val initialLevel = if (AppEnvironment.isDebug) AppLogger.LogLevel.DEBUG.name else AppLogger.LogLevel.WARN.name
    init(File(context.cacheDir, "logs")) { initialLevel }
}
