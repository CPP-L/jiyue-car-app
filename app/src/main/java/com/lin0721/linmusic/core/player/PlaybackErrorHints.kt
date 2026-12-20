package com.lin0721.linmusic.core.player

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import com.lin0721.linmusic.core.i18n.AppI18n
import java.net.URI

private val NETEASE_HOST_SUFFIXES = listOf("126.net", "163.com", "netease.com")
private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "::1", "[::1]")

private val CONNECTION_ERROR_CODES = setOf(
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
)

private val EXPIRED_HTTP_STATUS_CODES = setOf(403, 410)

// 插件/UNM 等第三方直链连不上时返回其域名，用于提示是音源服务器的问题；网易自家链接与本地代理返回 null
fun thirdPartySourceUnreachableHost(errorCode: Int, sourceUri: String?): String? {
    if (errorCode !in CONNECTION_ERROR_CODES) return null
    if (sourceUri.isNullOrBlank()) return null
    val uri = runCatching { URI(sourceUri) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    if (host in LOOPBACK_HOSTS) return null
    if (NETEASE_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }) return null
    return host
}

fun formatSourceUnreachableMessage(host: String): String =
    AppI18n.current.player.core.sourceUnreachableMessage(host)

/**
 * 从 PlaybackException 异常链中提取 HTTP 状态码（如 403 / 410）。
 */
fun extractHttpResponseCode(error: Throwable?): Int? {
    var cur = error
    var depth = 0
    while (cur != null && depth < 12) {
        if (cur is HttpDataSource.InvalidResponseCodeException) {
            return cur.responseCode
        }
        cur = cur.cause
        depth++
    }
    return null
}

/**
 * 判断播放错误是否属于外链/签名 URL 过期失效（HTTP 403 / 410）。
 */
fun isExpiredUrlError(errorCode: Int, httpStatusCode: Int?): Boolean {
    if (httpStatusCode in EXPIRED_HTTP_STATUS_CODES) return true
    return errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
        httpStatusCode in EXPIRED_HTTP_STATUS_CODES
}

/**
 * 判断是否属于网络断开/不可达/超时类播放错误（不含明确的 HTTP 403/410）。
 */
fun isNetworkErrorForRecovery(errorCode: Int, httpStatusCode: Int?): Boolean {
    if (httpStatusCode in EXPIRED_HTTP_STATUS_CODES) return false
    return errorCode in CONNECTION_ERROR_CODES ||
        errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
}

/**
 * 计算中途播放报错（如拉取后续 Range 时触发 403/410）的恢复进度：
 * 防止 ExoPlayer 在错误态返回 0ms 时覆盖 progress tracker 记录的真实播放位置导致跳回 00:00。
 */
fun resolveRecoveryPositionMs(
    controllerPositionMs: Long?,
    trackedPositionMs: Long
): Long {
    val controllerPos = controllerPositionMs ?: 0L
    if (controllerPos > 0L) return controllerPos
    return trackedPositionMs.coerceAtLeast(0L)
}

/**
 * 网络从断开恢复为可用时，是否允许自动续播。
 * 严格要求：
 * 1. 确实处于因网络异常挂起的待恢复态；
 * 2. 当前队列位置与曲目 ID 与挂起时一致（未被用户切歌或清空）；
 * 3. 当前播放器未在正常播放；
 * 4. 持有小宇宙 PlayPermit 或非小宇宙环境（严禁绕过 PlayPermit 强行出声）。
 */
fun shouldAutoResumeOnNetworkRecovery(
    hasPendingError: Boolean,
    pendingSongId: Long?,
    currentSongId: Long?,
    pendingIndex: Int,
    currentIndex: Int,
    isCurrentlyPlaying: Boolean,
    canAutoResumeByPermit: Boolean
): Boolean {
    if (!hasPendingError) return false
    if (!canAutoResumeByPermit) return false
    if (isCurrentlyPlaying) return false
    if (pendingSongId == null || pendingSongId != currentSongId) return false
    return pendingIndex >= 0 && pendingIndex == currentIndex
}
