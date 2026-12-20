package com.lin0721.linmusic.feature.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lin0721.linmusic.R
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.lin0721.linmusic.core.player.NowPlaying
import com.lin0721.linmusic.core.ui.theme.LocalMelodiaNavigationBarConsumed
import com.lin0721.linmusic.core.ui.theme.LocalMelodiaStatusBarConsumed
import com.lin0721.linmusic.core.ui.theme.rememberMelodiaPlayerPanelWidth

// Expanded 断点下的播放器展开态：默认铺在固定宽度的常驻侧栏卡片里与内容区左右并排，
// 也可切换为铺满全屏的卡片（容器结构见 MelodiaApp.kt）。内容原样复用 FullPlayerScreen，onClose/onDragClose
// 改成收起面板回迷你播放条，不走手机端"关闭播放器+可能重新拉起"那套导航记账机制。
// 卡片顶部已避开状态栏；底部仅在未延伸至手势条时避开导航栏
@Composable
fun PlayerDockPanel(
    currentTrack: NowPlaying?,
    isPlaying: Boolean,
    currentPositionProvider: () -> Long,
    duration: Long,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onClose: () -> Unit,
    onDragClose: (Float, Float) -> Unit,
    onArtistClick: (Long) -> Unit,
    onAlbumClick: (Long) -> Unit,
    onKugouArtistClick: (String) -> Unit = {},
    onKugouAlbumClick: (String) -> Unit = {},
    onPlaylistClick: (Long) -> Unit = {},
    onPlaylistEntityClick: (String, Boolean) -> Unit = { _, _ -> },
    onRadioClick: (Long) -> Unit = {},
    onNavigateToProfile: (Long) -> Unit,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    // 侧栏→全屏的铺开进度（0~1）与全屏卡片的最终宽度
    fullscreenProgress: () -> Float,
    fullscreenWidth: Dp,
    isPlayerVisible: Boolean = true,
    edgeToEdgeCards: Boolean = false,
    onLyricsFullScreenChange: (Boolean) -> Unit = {},
    onNavigateToPrivateChat: (Long) -> Unit = {}
) {
    val outerNavBarConsumed = LocalMelodiaNavigationBarConsumed.current
    if (currentTrack == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MelodiaColors.ShellFill)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .clip(CircleShape)
                        .background(MelodiaColors.CanvasFill),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_notification),
                        contentDescription = null,
                        tint = MelodiaColors.TextSecondary,
                        modifier = Modifier.size(40.dp)
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = "等待播放",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MelodiaColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "点选右侧歌单或曲目开始播放",
                    style = MaterialTheme.typography.bodySmall,
                    color = MelodiaColors.TextSecondary
                )
            }
        }
        return
    }

    val panelWidth = rememberMelodiaPlayerPanelWidth()
    val consumedInsets = if (edgeToEdgeCards) {
        WindowInsets.statusBars
    } else {
        WindowInsets.statusBars.union(WindowInsets.navigationBars)
    }

    // 宽度由外层容器决定（侧栏宽或全屏宽）；侧栏态内容列按侧栏宽度排版，全屏排版的切换由 FullPlayerScreen 按铺开进度处理
    Box(
        modifier = Modifier
            .fillMaxSize()
            .consumeWindowInsets(consumedInsets)
    ) {
        CompositionLocalProvider(
            LocalMelodiaStatusBarConsumed provides true,
            LocalMelodiaNavigationBarConsumed provides (outerNavBarConsumed || !edgeToEdgeCards)
        ) {
            FullPlayerScreen(
                currentTrack = currentTrack,
                isPlaying = isPlaying,
                currentPositionProvider = currentPositionProvider,
                duration = duration,
                onTogglePlay = onTogglePlay,
                onSeek = onSeek,
                onClose = onClose,
                isPlayerOpen = true,
                isPlayerVisible = isPlayerVisible,
                onArtistClick = onArtistClick,
                onAlbumClick = onAlbumClick,
                onKugouArtistClick = onKugouArtistClick,
                onKugouAlbumClick = onKugouAlbumClick,
                onPlaylistClick = onPlaylistClick,
                onPlaylistEntityClick = onPlaylistEntityClick,
                onRadioClick = onRadioClick,
                onNavigateToProfile = onNavigateToProfile,
                onNavigateToPrivateChat = onNavigateToPrivateChat,
                onDragClose = onDragClose,
                fitCoverAboveNavigationBar = edgeToEdgeCards,
                fitCoverToViewport = true,
                contentMaxWidth = panelWidth,
                onToggleSidebarFullscreen = onToggleFullscreen,
                isSidebarFullscreen = isFullscreen,
                sidebarFullscreenProgress = fullscreenProgress,
                fullscreenContentWidth = fullscreenWidth,
                onLyricsFullScreenChange = onLyricsFullScreenChange
            )
        }
    }
}
