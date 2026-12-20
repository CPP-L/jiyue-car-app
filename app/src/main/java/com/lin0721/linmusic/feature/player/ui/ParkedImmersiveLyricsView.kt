package com.lin0721.linmusic.feature.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lin0721.linmusic.core.i18n.S
import com.lin0721.linmusic.core.player.PlayMode
import com.lin0721.linmusic.core.preferences.PlayerButtonLayout
import com.lin0721.linmusic.core.preferences.PlayerButtonLayoutConfig
import com.lin0721.linmusic.core.ui.components.MelodiaIconButton
import com.lin0721.linmusic.core.ui.icons.ChevronDown
import com.lin0721.linmusic.core.ui.icons.MelodiaIcons
import com.lin0721.linmusic.core.ui.icons.MoreVert
import com.lin0721.linmusic.core.ui.icons.Share
import com.lin0721.linmusic.core.ui.icons.Tune
import com.lin0721.linmusic.core.ui.interaction.pressable
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.ui.theme.MelodiaPress
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing

// 驻车沉浸歌词页安全留白：与极越 01 顶部状态栏（~72-80 raw dp）和底部 Dock（~110-124 raw dp）匹配；
// 注意在 carPlayerDensity(1.24x) 下，64dp ≈ 79 raw dp，92dp ≈ 114 raw dp，确保不遮挡且不过度留白
private val CarSafeTopFloor = 64.dp
private val CarSafeBottomFloor = 92.dp
private val ParkedCloseDragThresholdPx = 180f

/**
 * 极越 6K 横屏 / 宽屏专属“驻车沉浸歌词页”：
 * - 背景复用外层全出血模糊封面取色（PlayerBackdrop Immersive 模式）
 * - 顶部与底部保留极越状态栏及 Dock 安全间距，不隐藏系统栏
 * - 左侧展示大尺寸圆角封面 + 歌名歌手 + 56dp 盲操核心播控
 * - 右侧展示大号居中逐字/逐行平滑滚动歌词
 * - 支持点击返回胶囊、系统返回键或向下轻滑切回常规双栏界面
 */
@Composable
internal fun ParkedImmersiveLyricsView(
    title: String,
    artist: String,
    coverUrl: String,
    isPlaying: Boolean,
    currentPositionProvider: () -> Long,
    duration: Long,
    playMode: PlayMode,
    isLiked: Boolean,
    chorusStartMs: Long?,
    isPersonalFm: Boolean,
    playerButtonLayout: PlayerButtonLayoutConfig = PlayerButtonLayout.DEFAULT,
    secondaryMode: String,
    hasTranslation: Boolean,
    hasRoma: Boolean,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPlayNext: () -> Unit,
    onPlayPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onTrashFm: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleSecondaryMode: () -> Unit,
    onShareLyrics: () -> Unit,
    onLyricsSettingsClick: () -> Unit,
    onMoreClick: () -> Unit,
    lyricsList: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)

    val context = LocalContext.current
    val isCarEnv = remember(context) {
        val pm = context.packageManager
        val hasAuto = pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_AUTOMOTIVE)
        val hasSimo = runCatching {
            pm.getPackageInfo("com.jidu.media.universe", 0)
            true
        }.getOrDefault(false)
        hasAuto || hasSimo
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val safeTopPadding = if (isCarEnv) maxOf(statusBarTop, CarSafeTopFloor) else maxOf(statusBarTop, 16.dp)
    val safeBottomPadding = if (isCarEnv) maxOf(navBarBottom, CarSafeBottomFloor) else maxOf(navBarBottom, 20.dp)

    var verticalDragAccumulated by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(
                top = safeTopPadding,
                bottom = safeBottomPadding,
                start = 28.dp,
                end = 28.dp
            )
    ) {
        // 顶部返回与歌词快捷操作栏（>= 56dp 触控热区）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(onClose) {
                    detectVerticalDragGestures(
                        onDragStart = { verticalDragAccumulated = 0f },
                        onDragCancel = { verticalDragAccumulated = 0f },
                        onDragEnd = {
                            if (verticalDragAccumulated >= ParkedCloseDragThresholdPx) {
                                onClose()
                            }
                            verticalDragAccumulated = 0f
                        },
                        onVerticalDrag = { _, dragAmount ->
                            if (dragAmount > 0f) {
                                verticalDragAccumulated += dragAmount
                            }
                        }
                    )
                }
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = MelodiaColors.Overlay.copy(alpha = 0.14f),
                shape = CircleShape,
                modifier = Modifier
                    .height(56.dp)
                    .pressable(MelodiaPress.Pill, shape = CircleShape, onClick = onClose)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = MelodiaIcons.ChevronDown,
                        contentDescription = null,
                        tint = MelodiaColors.TextPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = "返回双栏",
                        color = MelodiaColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (hasTranslation || hasRoma) {
                    val lyricsStrings = S.player.lyrics
                    val label = when (secondaryMode) {
                        "roma" -> lyricsStrings.badgeRomaPrimary
                        "none" -> "关"
                        else -> lyricsStrings.badgeTranslationPrimary
                    }
                    Surface(
                        color = MelodiaColors.Overlay.copy(alpha = if (secondaryMode == "none") 0.08f else 0.18f),
                        shape = CircleShape,
                        modifier = Modifier
                            .size(56.dp)
                            .pressable(MelodiaPress.Icon, shape = CircleShape, onClick = onToggleSecondaryMode)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                color = if (secondaryMode == "none") {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MelodiaColors.TextPrimary
                                },
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                MelodiaIconButton(
                    onClick = onShareLyrics,
                    containerColor = MelodiaColors.Overlay.copy(alpha = 0.12f),
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        imageVector = MelodiaIcons.Share,
                        contentDescription = S.player.core.shareDesc,
                        tint = MelodiaColors.TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                MelodiaIconButton(
                    onClick = onLyricsSettingsClick,
                    containerColor = MelodiaColors.Overlay.copy(alpha = 0.12f),
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        imageVector = MelodiaIcons.Tune,
                        contentDescription = S.player.lyrics.lyricSettingsDesc,
                        tint = MelodiaColors.TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                MelodiaIconButton(
                    onClick = onMoreClick,
                    containerColor = MelodiaColors.Overlay.copy(alpha = 0.12f),
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        imageVector = MelodiaIcons.MoreVert,
                        contentDescription = S.player.core.moreDesc,
                        tint = MelodiaColors.TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        // 主体左右双栏：左侧大封面+播控（40%），右侧大号居中逐字/逐行歌词（60%）
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val coverMaxByHeight = (maxHeight * 0.56f).coerceAtLeast(160.dp)
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(40.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(0.40f)
                        .fillMaxHeight()
                        .widthIn(max = 460.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    // 大尺寸圆角封面
                    Box(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .widthIn(max = coverMaxByHeight)
                            .aspectRatio(1f, matchHeightConstraintsFirst = true)
                            .shadow(24.dp, RoundedCornerShape(24.dp), clip = false)
                            .clip(RoundedCornerShape(24.dp))
                            .background(MelodiaColors.Surface)
                    ) {
                        if (coverUrl.isNotBlank()) {
                            AsyncImage(
                                model = coverUrl,
                                contentDescription = title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    // 歌名与歌手
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MelodiaSpacing.lg),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = title,
                            color = MelodiaColors.TextPrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee()
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = artist,
                            color = MelodiaColors.TextPrimary.copy(alpha = 0.78f),
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // 56dp 热区 + Draw 阶段读取进度条
                    ProgressSection(
                        currentPositionProvider = currentPositionProvider,
                        duration = duration,
                        onSeek = onSeek,
                        chorusStartMs = chorusStartMs
                    )

                    // >= 56dp 盲操主控制行
                    PlaybackControls(
                        isPlaying = isPlaying,
                        onTogglePlay = onTogglePlay,
                        onPlayNext = onPlayNext,
                        onPlayPrevious = onPlayPrevious,
                        onToggleShuffle = onToggleShuffle,
                        onToggleRepeat = onToggleRepeat,
                        playMode = playMode,
                        isPersonalFm = isPersonalFm,
                        onTrashFm = onTrashFm,
                        playerButtonLayout = playerButtonLayout,
                        isLiked = isLiked,
                        onToggleLike = onToggleLike
                    )
                }

                // 右侧：大号居中平滑滚动歌词区
                Box(
                    modifier = Modifier
                        .weight(0.60f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    lyricsList(Modifier.fillMaxSize())
                }
            }
        }
    }
}
