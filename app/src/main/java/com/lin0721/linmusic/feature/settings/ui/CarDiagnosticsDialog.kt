package com.lin0721.linmusic.feature.settings.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lin0721.linmusic.core.log.CarDiagnostics
import com.lin0721.linmusic.core.log.CrashHandler
import com.lin0721.linmusic.core.ui.components.ToastManager
import com.lin0721.linmusic.core.ui.theme.MelodiaColors

/**
 * 无 ADB 车机实时诊断弹窗：
 * 展示 FrameMetrics 掉帧统计、JamesDSP 耗时/状态、持久化崩溃堆栈和最近 200 条关键事件，
 * 便于实车直接拍照或复制排查。
 */
@Composable
fun CarDiagnosticsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val eventVersion by CarDiagnostics.eventVersion.collectAsStateWithLifecycle()
    val refreshTick = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val summary = remember(eventVersion, refreshTick.intValue) { CarDiagnostics.buildSummaryText() }
    val events = remember(eventVersion, refreshTick.intValue) { CarDiagnostics.snapshotEvents() }
    val lastCrash = remember(eventVersion, refreshTick.intValue) { CrashHandler.peekLastPersistedCrash(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "车机实时诊断日志",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MelodiaColors.Overlay.copy(alpha = 0.06f))
                        .padding(10.dp)
                ) {
                    Text(
                        text = "性能与音效状态",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = summary,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp
                    )
                }

                if (!lastCrash.isNullOrBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = "最近崩溃记录（手动清空前保留）",
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = lastCrash,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 14.sp
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MelodiaColors.Overlay.copy(alpha = 0.04f))
                        .padding(10.dp)
                ) {
                    Text(
                        text = "关键事件（最新在前，共 ${events.size} 条）",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    if (events.isEmpty()) {
                        Text(
                            text = "暂无事件记录",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.5.sp
                        )
                    } else {
                        Text(
                            text = events.joinToString("\n"),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 14.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(
                    modifier = Modifier.heightIn(min = 56.dp),
                    onClick = { refreshTick.intValue++ }
                ) { Text("刷新") }
                TextButton(
                    modifier = Modifier.heightIn(min = 56.dp),
                    onClick = {
                        val report = CarDiagnostics.buildFullReport(context)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("MelodiaDiagnostics", report))
                        ToastManager.showToast("已复制诊断报告")
                    }
                ) { Text("复制") }
                TextButton(
                    modifier = Modifier.heightIn(min = 56.dp),
                    onClick = {
                        CarDiagnostics.clearEvents(context)
                        CrashHandler.clearPersistedCrash(context)
                        refreshTick.intValue++
                        ToastManager.showToast("已清空诊断记录")
                    }
                ) { Text("清空") }
                TextButton(
                    modifier = Modifier.heightIn(min = 56.dp),
                    onClick = onDismiss
                ) { Text("关闭") }
            }
        }
    )
}
