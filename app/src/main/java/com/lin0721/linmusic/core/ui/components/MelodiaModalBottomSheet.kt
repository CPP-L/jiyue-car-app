package com.lin0721.linmusic.core.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lin0721.linmusic.core.ui.theme.LocalCarSafeBottomPx
import com.lin0721.linmusic.core.ui.theme.LocalCarSafeTopPx

/**
 * 极越车机安全区感知版 [androidx.compose.material3.ModalBottomSheet] 包装：
 * - Material 3 的 ModalBottomSheet 运行在独立 Dialog Window 内，无法继承主界面外层的 `safeTopDp`/`safeBottomDp`；
 * - 在车机端（[LocalCarSafeBottomPx] > 0）自动将底部安全区（含 12dp 防误触余量）并入 `contentWindowInsets`，
 *   并为弹窗顶部增加 `LocalCarSafeTopPx` 避让，确保底部条目（如音质、定时关闭等）完全位于车机 Dock 之上且可点击；
 * - 手机端两项均为 0，行为与原生 Material 3 完全一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    sheetGesturesEnabled: Boolean = true,
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    contentColor: Color = contentColorFor(containerColor),
    tonalElevation: Dp = 0.dp,
    scrimColor: Color = BottomSheetDefaults.ScrimColor,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.windowInsets },
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties,
    content: @Composable ColumnScope.() -> Unit,
) {
    val carTopPx = LocalCarSafeTopPx.current
    val carBottomPx = LocalCarSafeBottomPx.current
    val density = LocalDensity.current

    val effectiveModifier = if (carTopPx > 0) {
        modifier.padding(top = with(density) { carTopPx.toDp() })
    } else {
        modifier
    }

    val carBottomInset = if (carBottomPx > 0) {
        val extraClearancePx = with(density) { 12.dp.roundToPx() }
        WindowInsets(left = 0, top = 0, right = 0, bottom = carBottomPx + extraClearancePx)
    } else {
        null
    }

    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = effectiveModifier,
        sheetState = sheetState,
        sheetMaxWidth = sheetMaxWidth,
        sheetGesturesEnabled = sheetGesturesEnabled,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        scrimColor = scrimColor,
        dragHandle = dragHandle,
        contentWindowInsets = {
            if (carBottomInset != null) {
                contentWindowInsets().union(carBottomInset)
            } else {
                contentWindowInsets()
            }
        },
        properties = properties,
        content = content,
    )
}
