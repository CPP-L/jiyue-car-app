package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.player.PlayMode
import com.lin0721.linmusic.core.player.PlaybackController
import com.lin0721.linmusic.desktop.platform.MediaSessionService
import com.lin0721.linmusic.desktop.player.DesktopPlaybackController
import com.lin0721.linmusic.desktop.ui.components.sizedCoverUrl
import com.lin0721.linmusic.feature.player.ui.PlayerViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private const val TAG = "MprisMediaSession"
private const val COVER_SIZE_PX = 300
private const val TIMELINE_TICK_MS = 1_000L
private const val SEEK_DETECT_THRESHOLD_MS = 1_500L

internal sealed interface MprisCommand {
    data object Play : MprisCommand
    data object Pause : MprisCommand
    data object PlayPause : MprisCommand
    data object Stop : MprisCommand
    data object Next : MprisCommand
    data object Previous : MprisCommand
    data class Seek(val offsetUs: Long) : MprisCommand
    data class SetPosition(val trackId: String, val positionUs: Long) : MprisCommand
    data class SetVolume(val volume: Double) : MprisCommand
    data class SetLoopStatus(val loopStatus: String) : MprisCommand
    data class SetShuffle(val shuffle: Boolean) : MprisCommand
}

// Linux MPRIS 媒体会话服务，暴露 org.mpris.MediaPlayer2 与 Player 接口
internal class MprisMediaSession : MediaSessionService {

    var onRaise: (() -> Unit)? = null
    var onQuit: (() -> Unit)? = null

    private var connection: DBusConnection? = null
    private var executor: ExecutorService? = null
    private var exportedObject: MprisObject? = null

    private val commands = MutableSharedFlow<MprisCommand>(extraBufferCapacity = 32)

    private val _available = MutableStateFlow(false)
    override val available: StateFlow<Boolean> = _available.asStateFlow()

    @Volatile private var enabled = true
    @Volatile private var playbackStatus = "Stopped"
    @Volatile private var loopStatus = "Playlist"
    @Volatile private var shuffle = false
    @Volatile private var volume = 1.0
    @Volatile private var metadata: MprisMetadataSnapshot? = null
    @Volatile private var positionUs = 0L
    @Volatile private var canPlay = false
    @Volatile private var canPause = false

    override fun start(): Boolean {
        if (connection != null) return true
        val conn = try {
            DBusConnectionBuilder.forSessionBus().build()
        } catch (e: Exception) {
            AppLogger.w(TAG, "无法连接 D-Bus 会话总线，MPRIS 不可用", e)
            return false
        }
        val obj = MprisObject()
        val ok = try {
            conn.exportObject(MPRIS_OBJECT_PATH, obj)
            conn.requestBusName(MPRIS_BUS_NAME)
            true
        } catch (e: Exception) {
            AppLogger.w(TAG, "MPRIS 注册失败", e)
            runCatching { conn.unExportObject(MPRIS_OBJECT_PATH) }
            runCatching { conn.close() }
            false
        }
        if (!ok) return false
        connection = conn
        exportedObject = obj
        executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "mpris-dbus").apply { isDaemon = true }
        }
        _available.value = true
        return true
    }

    override fun setEnabled(value: Boolean) {
        enabled = value
    }

    override fun shutdown() {
        val conn = connection ?: return
        val worker = executor
        connection = null
        exportedObject = null
        executor = null
        _available.value = false
        runCatching { conn.unExportObject(MPRIS_OBJECT_PATH) }
        runCatching { conn.releaseBusName(MPRIS_BUS_NAME) }
        runCatching { conn.close() }
        worker?.shutdown()
        runCatching { worker?.awaitTermination(1, TimeUnit.SECONDS) }
    }

    override suspend fun bind(controller: PlaybackController, playerViewModel: PlayerViewModel): Unit = coroutineScope {
        if (connection == null) return@coroutineScope

        val desktopController = controller as? DesktopPlaybackController
        if (desktopController != null) {
            launch {
                desktopController.volume.collect { percent ->
                    val next = volumePercentToMpris(percent)
                    if (next != volume) {
                        volume = next
                        emitPropertiesChanged(MPRIS_PLAYER_INTERFACE, mapOf("Volume" to Variant(next)))
                    }
                }
            }
        }

        launch {
            combine(
                controller.nowPlaying,
                playerViewModel.songDetailState,
                controller.duration
            ) { track, detail, durationMs ->
                track?.let {
                    val album = detail.songDetail?.takeIf { song -> song.id == it.songId }?.al?.name.orEmpty()
                    MprisMetadataSnapshot(
                        trackId = formatMprisTrackId(it.mediaId),
                        title = it.title,
                        artist = it.artist,
                        album = album,
                        artUrl = sizedCoverUrl(it.artworkUri, COVER_SIZE_PX).orEmpty(),
                        durationMs = durationMs
                    )
                }
            }.distinctUntilChanged().collect { nextMeta ->
                metadata = nextMeta
                val hasTrack = nextMeta != null
                canPlay = hasTrack
                canPause = hasTrack
                val changed = mapOf(
                    "Metadata" to Variant(buildMprisMetadata(nextMeta), "a{sv}"),
                    "CanPlay" to Variant(canPlay),
                    "CanPause" to Variant(canPause),
                    "CanSeek" to Variant(hasTrack && (nextMeta?.durationMs ?: 0L) > 0L)
                )
                emitPropertiesChanged(MPRIS_PLAYER_INTERFACE, changed)
            }
        }

        launch {
            combine(controller.nowPlaying, controller.playWhenReady) { track, playing ->
                val hasTrack = track != null
                Triple(mprisPlaybackStatus(hasTrack, playing), hasTrack, hasTrack)
            }.distinctUntilChanged().collect { (status, playFlag, pauseFlag) ->
                playbackStatus = status
                canPlay = playFlag
                canPause = pauseFlag
                emitPropertiesChanged(
                    MPRIS_PLAYER_INTERFACE,
                    mapOf(
                        "PlaybackStatus" to Variant(status),
                        "CanPlay" to Variant(playFlag),
                        "CanPause" to Variant(pauseFlag)
                    )
                )
            }
        }

        launch {
            controller.playMode.collect { mode ->
                val nextLoop = mprisLoopStatus(mode)
                val nextShuffle = mprisShuffle(mode)
                loopStatus = nextLoop
                shuffle = nextShuffle
                emitPropertiesChanged(
                    MPRIS_PLAYER_INTERFACE,
                    mapOf(
                        "LoopStatus" to Variant(nextLoop),
                        "Shuffle" to Variant(nextShuffle)
                    )
                )
            }
        }

        launch { syncTimeline(controller) }

        launch {
            commands.collect { command -> handleCommand(controller, desktopController, command) }
        }
    }

    private suspend fun syncTimeline(controller: PlaybackController) {
        var lastPosition = -1L
        var lastPlaying = false
        var lastSentAt = 0L
        while (true) {
            delay(TIMELINE_TICK_MS)
            val position = controller.currentPosition.value
            val playing = controller.playWhenReady.value
            positionUs = msToMicros(position)
            val now = System.currentTimeMillis()
            val expected = if (lastPlaying) lastPosition + (now - lastSentAt) else lastPosition
            val jumped = lastPosition >= 0L && abs(position - expected) > SEEK_DETECT_THRESHOLD_MS
            lastPosition = position
            lastPlaying = playing
            lastSentAt = now
            if (jumped) emitSeeked(positionUs)
        }
    }

    private fun handleCommand(
        controller: PlaybackController,
        desktopController: DesktopPlaybackController?,
        command: MprisCommand
    ) {
        if (!enabled) return
        when (command) {
            MprisCommand.Play -> controller.resume()
            MprisCommand.Pause -> controller.pause()
            MprisCommand.PlayPause -> controller.togglePlayPause()
            MprisCommand.Stop -> controller.pause()
            MprisCommand.Next -> controller.playNext()
            MprisCommand.Previous -> controller.skipToPrevious()
            is MprisCommand.Seek -> {
                val targetMs = clampSeekTargetMs(
                    controller.currentPosition.value + microsToMs(command.offsetUs),
                    controller.duration.value
                )
                controller.seekTo(targetMs)
                positionUs = msToMicros(targetMs)
                emitSeeked(positionUs)
            }
            is MprisCommand.SetPosition -> {
                val currentId = metadata?.trackId ?: return
                if (command.trackId != currentId) return
                val targetMs = clampSeekTargetMs(microsToMs(command.positionUs), controller.duration.value)
                controller.seekTo(targetMs)
                positionUs = msToMicros(targetMs)
                emitSeeked(positionUs)
            }
            is MprisCommand.SetVolume -> {
                val dc = desktopController ?: return
                val percent = mprisVolumeToPercent(command.volume)
                dc.setVolume(percent)
                volume = volumePercentToMpris(percent)
                emitPropertiesChanged(MPRIS_PLAYER_INTERFACE, mapOf("Volume" to Variant(volume)))
            }
            is MprisCommand.SetLoopStatus -> {
                val wantSingle = command.loopStatus == "Track"
                if (wantSingle != (controller.playMode.value == PlayMode.SINGLE_LOOP)) {
                    controller.toggleRepeat()
                }
                val actual = mprisLoopStatus(controller.playMode.value)
                loopStatus = actual
                emitPropertiesChanged(MPRIS_PLAYER_INTERFACE, mapOf("LoopStatus" to Variant(actual)))
            }
            is MprisCommand.SetShuffle -> {
                if (command.shuffle != (controller.playMode.value == PlayMode.SHUFFLE)) {
                    controller.toggleShuffle()
                }
                val actual = mprisShuffle(controller.playMode.value)
                shuffle = actual
                emitPropertiesChanged(MPRIS_PLAYER_INTERFACE, mapOf("Shuffle" to Variant(actual)))
            }
        }
    }

    private fun emitPropertiesChanged(interfaceName: String, changed: Map<String, Variant<*>>) {
        val conn = connection ?: return
        val worker = executor ?: return
        if (changed.isEmpty()) return
        runCatching {
            worker.execute {
                runCatching {
                    conn.sendMessage(
                        Properties.PropertiesChanged(
                            MPRIS_OBJECT_PATH,
                            interfaceName,
                            changed,
                            emptyList()
                        )
                    )
                }.onFailure { AppLogger.w(TAG, "发送 MPRIS PropertiesChanged 失败", it) }
            }
        }
    }

    private fun emitSeeked(positionUs: Long) {
        val conn = connection ?: return
        val worker = executor ?: return
        runCatching {
            worker.execute {
                runCatching {
                    conn.sendMessage(MprisPlayer.Seeked(MPRIS_OBJECT_PATH, positionUs))
                }.onFailure { AppLogger.w(TAG, "发送 MPRIS Seeked 失败", it) }
            }
        }
    }

    private fun rootProperties(): Map<String, Variant<*>> = mapOf(
        "CanQuit" to Variant(true),
        "CanRaise" to Variant(true),
        "HasTrackList" to Variant(false),
        "Identity" to Variant("Melodia"),
        "DesktopEntry" to Variant("melodia"),
        "SupportedUriSchemes" to Variant(emptyList<String>(), "as"),
        "SupportedMimeTypes" to Variant(emptyList<String>(), "as")
    )

    private fun playerProperties(): Map<String, Variant<*>> = mapOf(
        "PlaybackStatus" to Variant(playbackStatus),
        "LoopStatus" to Variant(loopStatus),
        "Rate" to Variant(1.0),
        "Shuffle" to Variant(shuffle),
        "Metadata" to Variant(buildMprisMetadata(metadata), "a{sv}"),
        "Volume" to Variant(volume),
        "Position" to Variant(positionUs),
        "MinimumRate" to Variant(1.0),
        "MaximumRate" to Variant(1.0),
        "CanGoNext" to Variant(true),
        "CanGoPrevious" to Variant(true),
        "CanPlay" to Variant(canPlay),
        "CanPause" to Variant(canPause),
        "CanSeek" to Variant(canPlay && (metadata?.durationMs ?: 0L) > 0L),
        "CanControl" to Variant(true)
    )

    private inner class MprisObject : MprisMediaPlayer2, MprisPlayer, Properties {
        override fun getObjectPath(): String = MPRIS_OBJECT_PATH
        override fun isRemote(): Boolean = false

        override fun Raise() {
            onRaise?.invoke()
        }

        override fun Quit() {
            onQuit?.invoke()
        }

        override fun Next() {
            commands.tryEmit(MprisCommand.Next)
        }

        override fun Previous() {
            commands.tryEmit(MprisCommand.Previous)
        }

        override fun Pause() {
            commands.tryEmit(MprisCommand.Pause)
        }

        override fun PlayPause() {
            commands.tryEmit(MprisCommand.PlayPause)
        }

        override fun Stop() {
            commands.tryEmit(MprisCommand.Stop)
        }

        override fun Play() {
            commands.tryEmit(MprisCommand.Play)
        }

        override fun Seek(offset: Long) {
            commands.tryEmit(MprisCommand.Seek(offset))
        }

        override fun SetPosition(trackId: DBusPath, position: Long) {
            commands.tryEmit(MprisCommand.SetPosition(trackId.path, position))
        }

        override fun OpenUri(uri: String) = Unit

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            val props = GetAll(interfaceName)
            val variant = props[propertyName]
                ?: throw IllegalArgumentException("未知属性: $interfaceName.$propertyName")
            // 原样返回带签名的 Variant，拆包后集合类型无法推导签名
            return variant as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {
            if (interfaceName != MPRIS_PLAYER_INTERFACE) return
            val unwrapped = unwrapVariant(value)
            when (propertyName) {
                "Volume" -> (unwrapped as? Number)?.toDouble()?.let {
                    commands.tryEmit(MprisCommand.SetVolume(it))
                }
                "LoopStatus" -> (unwrapped as? String)?.let {
                    commands.tryEmit(MprisCommand.SetLoopStatus(it))
                }
                "Shuffle" -> (unwrapped as? Boolean)?.let {
                    commands.tryEmit(MprisCommand.SetShuffle(it))
                }
            }
        }

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> = when (interfaceName) {
            MPRIS_ROOT_INTERFACE -> rootProperties()
            MPRIS_PLAYER_INTERFACE -> playerProperties()
            else -> emptyMap()
        }
    }
}
