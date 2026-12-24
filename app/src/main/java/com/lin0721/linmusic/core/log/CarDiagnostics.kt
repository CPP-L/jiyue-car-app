package com.lin0721.linmusic.core.log

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.lin0721.linmusic.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 极越 01 无 ADB 车机轻量诊断中心：
 * - 内存环形缓冲保存最近 200 条关键事件（小宇宙、PlayPermit、切歌防抖、Ducking、JamesDSP、播放错误），
 *   异步低频落盘到 `files/car_diag_events.log`；
 * - 汇总 FrameMetrics 掉帧统计（零外部依赖，区分冷启动前 3 秒与全局）；
 * - 记录 JamesDSP 处理耗时（avg/max µs）与最近采样率/降级原因；
 * - 全部操作严禁阻塞主线程或音频回调线程。
 */
object CarDiagnostics {
    private const val MAX_EVENTS = 200
    private const val LOG_FILE_NAME = "car_diag_events.log"
    private const val COLD_START_WINDOW_MS = 8_000L
    private const val JANK_THRESHOLD_NS = 20_000_000L
    private const val SEVERE_JANK_THRESHOLD_NS = 33_333_333L
    private const val FLUSH_DEBOUNCE_MS = 2_000L

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "car-diag-io").apply { isDaemon = true }
    }

    private val lock = Any()
    private val events = ArrayDeque<String>(MAX_EVENTS)
    private var appContext: Context? = null
    private val flushScheduled = AtomicBoolean(false)
    private val firstFrameMarked = AtomicBoolean(false)
    private val firstFrameGate = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    // FrameMetrics / Choreographer 统计（仅在 UI 诊断页读取快照）
    private val sessionStartElapsedMs = AtomicLong(0L)
    private val uiStartElapsedMs = AtomicLong(0L)
    private val totalFrames = AtomicLong(0L)
    private val jankyFrames = AtomicLong(0L)
    private val severeJankyFrames = AtomicLong(0L)
    private val frameBucketLe17 = AtomicLong(0L)
    private val frameBucket17To25 = AtomicLong(0L)
    private val frameBucket25To33 = AtomicLong(0L)
    private val frameBucketGt33 = AtomicLong(0L)
    private val maxFrameMsX10 = AtomicLong(0L)
    private val coldFrames = AtomicLong(0L)
    private val coldJankyFrames = AtomicLong(0L)
    private val coldMaxFrameMsX10 = AtomicLong(0L)
    private val coalescedSkips = AtomicLong(0L)

    // JamesDSP 性能观测（音频线程无锁原子累加）
    private val dspSamples = AtomicLong(0L)
    private val dspTotalUs = AtomicLong(0L)
    private val dspMaxUs = AtomicLong(0L)
    private val dspSlowBlocks = AtomicLong(0L)

    @Volatile
    private var displayRefreshRateHz: Float = 0f

    @Volatile
    private var dspLastSampleRateHz: Int = 0

    @Volatile
    private var dspLastChunkFrames: Int = 0

    @Volatile
    private var dspLastError: String? = null

    @Volatile
    private var dspLibLoaded: Boolean? = null

    @Volatile
    private var dspRuntimeFailed: Boolean = false

    @Volatile
    private var dspEnabled: Boolean = false

    @Volatile
    private var perfStatus: String = "未挂载"

    private val _eventVersion = MutableStateFlow(0L)
    val eventVersion: StateFlow<Long> = _eventVersion.asStateFlow()

    fun totalFrameCount(): Long = totalFrames.get()

    fun setDisplayRefreshRate(hz: Float) {
        if (hz.isFinite() && hz > 0f) {
            displayRefreshRateHz = hz
        }
    }

    fun setPerfStatus(status: String) {
        perfStatus = status
        record("PERF", status)
    }

    fun setDspStatus(loaded: Boolean, runtimeFailed: Boolean) {
        dspLibLoaded = loaded
        dspRuntimeFailed = runtimeFailed
    }

    fun setDspEnabled(enabled: Boolean) {
        dspEnabled = enabled
    }

    fun recordCoalescedSkip(delta: Int, targetIndex: Int) {
        val count = coalescedSkips.incrementAndGet()
        record("SKIP", "合并快切#$count delta=$delta -> idx=$targetIndex")
    }

    fun markUiLaunch() {
        uiStartElapsedMs.compareAndSet(0L, SystemClock.elapsedRealtime())
        markMilestone("Activity.attachBaseContext")
    }

    fun markMilestone(name: String) {
        val now = SystemClock.elapsedRealtime()
        val uiStart = uiStartElapsedMs.get()
        val procStart = sessionStartElapsedMs.get()
        val suffix = if (uiStart > 0L && name != "App.onCreate.end" && name != "Activity.attachBaseContext") {
            "ui+${now - uiStart}ms"
        } else if (procStart > 0L) {
            "+${now - procStart}ms"
        } else {
            "+0ms"
        }
        record("BOOT", "$name $suffix")
    }

    fun markFirstFrame() {
        if (firstFrameMarked.compareAndSet(false, true)) {
            markMilestone("FirstFrame")
        }
        firstFrameGate.complete(Unit)
    }

    /** 语音/PlayPermit 等无界面急迫路径调用，立即放行延后的观察任务。 */
    fun releaseStartupWait() {
        firstFrameGate.complete(Unit)
    }

    suspend fun awaitFirstFrameOrTimeout(maxWaitMs: Long) {
        if (firstFrameGate.isCompleted) return
        kotlinx.coroutines.withTimeoutOrNull(maxWaitMs) {
            firstFrameGate.await()
        }
    }

    fun init(context: Context) {
        val ctx = context.applicationContext
        if (appContext != null) return
        appContext = ctx
        ioExecutor.execute {
            runCatching {
                val file = File(ctx.filesDir, LOG_FILE_NAME)
                if (file.exists()) {
                    val lines = file.readLines().takeLast(MAX_EVENTS)
                    synchronized(lock) {
                        if (events.isEmpty()) {
                            lines.forEach { events.addLast(it) }
                        } else {
                            val existing = events.toList()
                            events.clear()
                            lines.forEach { events.addLast(it) }
                            existing.forEach { addLocked(it) }
                        }
                    }
                    _eventVersion.value = _eventVersion.value + 1L
                }
            }
        }
    }

    fun markAppColdStart() {
        sessionStartElapsedMs.compareAndSet(0L, SystemClock.elapsedRealtime())
        record("BOOT", "冷启动开始 v${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) API=${Build.VERSION.SDK_INT}")
    }

    fun record(category: String, message: String) {
        val ts = timeFormat.get()?.format(Date()).orEmpty()
        val line = "$ts [$category] $message"
        synchronized(lock) {
            addLocked(line)
        }
        _eventVersion.value = _eventVersion.value + 1L
        scheduleFlush()
    }

    fun recordFrameDurationNs(durationNs: Long) {
        if (durationNs <= 0L) return
        totalFrames.incrementAndGet()
        when {
            durationNs <= 17_000_000L -> frameBucketLe17.incrementAndGet()
            durationNs <= 25_000_000L -> frameBucket17To25.incrementAndGet()
            durationNs <= SEVERE_JANK_THRESHOLD_NS -> frameBucket25To33.incrementAndGet()
            else -> frameBucketGt33.incrementAndGet()
        }
        val isJank = durationNs > JANK_THRESHOLD_NS
        val isSevere = durationNs > SEVERE_JANK_THRESHOLD_NS
        if (isJank) jankyFrames.incrementAndGet()
        if (isSevere) severeJankyFrames.incrementAndGet()

        val msX10 = durationNs / 100_000L
        updateMax(maxFrameMsX10, msX10)

        val start = uiStartElapsedMs.get().takeIf { it > 0L } ?: sessionStartElapsedMs.get()
        if (start > 0L && (SystemClock.elapsedRealtime() - start) <= COLD_START_WINDOW_MS) {
            coldFrames.incrementAndGet()
            if (isJank) coldJankyFrames.incrementAndGet()
            updateMax(coldMaxFrameMsX10, msX10)
        }
    }

    fun recordDspTimingUs(elapsedUs: Long, sampleRateHz: Int, chunkFrames: Int) {
        dspLastSampleRateHz = sampleRateHz
        dspLastChunkFrames = chunkFrames
        if (elapsedUs < 0L) return
        dspSamples.incrementAndGet()
        dspTotalUs.addAndGet(elapsedUs)
        if (elapsedUs > 4_000L) dspSlowBlocks.incrementAndGet()
        updateMax(dspMaxUs, elapsedUs)
    }

    fun recordDspError(error: String) {
        dspLastError = error
        record("DSP", "异常降级: $error")
    }

    fun resetFrameStats() {
        totalFrames.set(0L)
        jankyFrames.set(0L)
        severeJankyFrames.set(0L)
        frameBucketLe17.set(0L)
        frameBucket17To25.set(0L)
        frameBucket25To33.set(0L)
        frameBucketGt33.set(0L)
        maxFrameMsX10.set(0L)
        coldFrames.set(0L)
        coldJankyFrames.set(0L)
        coldMaxFrameMsX10.set(0L)
        dspSamples.set(0L)
        dspTotalUs.set(0L)
        dspMaxUs.set(0L)
        dspSlowBlocks.set(0L)
    }

    fun snapshotEvents(): List<String> = synchronized(lock) {
        events.toList().asReversed()
    }

    fun clearEvents(context: Context? = null) {
        synchronized(lock) { events.clear() }
        resetFrameStats()
        _eventVersion.value = _eventVersion.value + 1L
        val ctx = context?.applicationContext ?: appContext
        if (ctx != null) {
            ioExecutor.execute {
                runCatching { File(ctx.filesDir, LOG_FILE_NAME).delete() }
            }
        }
    }

    fun buildSummaryText(): String {
        val total = totalFrames.get()
        val jank = jankyFrames.get()
        val severe = severeJankyFrames.get()
        val jankPct = if (total > 0L) (jank * 1000L / total) / 10.0 else 0.0
        val coldTotal = coldFrames.get()
        val coldJank = coldJankyFrames.get()
        val dspCount = dspSamples.get()
        val dspAvgUs = if (dspCount > 0L) dspTotalUs.get() / dspCount else 0L
        val hzText = if (displayRefreshRateHz > 0f) "${displayRefreshRateHz.toInt()}Hz" else "未知"
        val libText = when (dspLibLoaded) {
            true -> "已加载"
            false -> "加载失败"
            null -> "待加载"
        }
        return buildString {
            appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("版本: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("帧监控: $perfStatus | 刷新率: $hzText")
            appendLine("全局帧: $total | 掉帧(>20ms): $jank ($jankPct%) | 严重(>33.3ms): $severe | 最慢: ${maxFrameMsX10.get() / 10.0} ms")
            appendLine("分桶(ms): <=17:${frameBucketLe17.get()} | 17-25:${frameBucket17To25.get()} | 25-33:${frameBucket25To33.get()} | >33:${frameBucketGt33.get()}")
            appendLine("开屏8s: $coldTotal 帧 | 掉帧: $coldJank | 最慢: ${coldMaxFrameMsX10.get() / 10.0} ms | 快切合并: ${coalescedSkips.get()}次")
            appendLine("JamesDSP: lib=$libText 异常=${if (dspRuntimeFailed) "是" else "否"} 开关=${if (dspEnabled) "开" else "关"}")
            appendLine("DSP耗时: 采样率=${dspLastSampleRateHz}Hz chunk=$dspLastChunkFrames | 均值=${dspAvgUs}µs 峰值=${dspMaxUs.get()}µs (>4ms:${dspSlowBlocks.get()}次 n=$dspCount)")
            dspLastError?.let { appendLine("JamesDSP异常: $it") }
        }.trimEnd()
    }

    fun buildFullReport(context: Context): String {
        val crash = CrashHandler.peekLastPersistedCrash(context)
        val lines = snapshotEvents()
        return buildString {
            appendLine("=== Melodia 车机诊断报告 ===")
            appendLine(buildSummaryText())
            if (!crash.isNullOrBlank()) {
                appendLine()
                appendLine("=== 最近崩溃堆栈 ===")
                appendLine(crash)
            }
            appendLine()
            appendLine("=== 最近事件 (${lines.size}) ===")
            lines.forEach { appendLine(it) }
        }
    }

    private fun addLocked(line: String) {
        while (events.size >= MAX_EVENTS) {
            events.removeFirst()
        }
        events.addLast(line)
    }

    private fun updateMax(target: AtomicLong, candidate: Long) {
        while (true) {
            val prev = target.get()
            if (candidate <= prev || target.compareAndSet(prev, candidate)) return
        }
    }

    private fun scheduleFlush() {
        val ctx = appContext ?: return
        if (!flushScheduled.compareAndSet(false, true)) return
        ioExecutor.execute {
            try {
                Thread.sleep(FLUSH_DEBOUNCE_MS)
            } catch (_: InterruptedException) {
            } finally {
                flushScheduled.set(false)
            }
            val snapshot = synchronized(lock) { events.toList() }
            runCatching {
                val file = File(ctx.filesDir, LOG_FILE_NAME)
                file.writeText(snapshot.joinToString("\n"))
            }
        }
    }
}
