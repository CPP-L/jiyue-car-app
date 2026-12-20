package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.log.AppLogger
import com.sun.jna.Library
import com.sun.jna.Native

private const val TAG = "LinuxMallocTuning"
private const val M_ARENA_MAX = -8
private const val ARENA_MAX = 2

@Suppress("FunctionName")
private interface LibC : Library {
    fun mallopt(param: Int, value: Int): Int
    fun malloc_trim(pad: Long): Int
}

// glibc 默认按线程数开内存池，百来个线程会囤数百 MB 原生内存
internal object LinuxMallocTuning {
    @Volatile
    private var libc: LibC? = null

    fun apply(osName: String) {
        if (!osName.startsWith("Linux", ignoreCase = true)) return
        val lib = runCatching { Native.load("c", LibC::class.java) }
            .onFailure { AppLogger.w(TAG, "加载 libc 失败", it) }
            .getOrNull() ?: return
        libc = lib
        // 用户显式设置时以环境变量为准
        if (!System.getenv("MALLOC_ARENA_MAX").isNullOrBlank()) return
        runCatching {
            val ok = lib.mallopt(M_ARENA_MAX, ARENA_MAX)
            if (ok != 1) AppLogger.w(TAG, "mallopt(M_ARENA_MAX) 返回 $ok")
        }.onFailure {
            // 非 glibc（如 musl）没有该参数
            AppLogger.w(TAG, "限制 malloc 内存池失败", it)
        }
    }

    // 把各内存池里的空闲页归还系统，后台释放缓存之后调用
    fun trim() {
        val lib = libc ?: return
        runCatching { lib.malloc_trim(0) }
            .onFailure {
                AppLogger.w(TAG, "malloc_trim 失败", it)
                libc = null
            }
    }
}
