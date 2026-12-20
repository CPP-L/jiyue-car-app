package com.lin0721.linmusic.desktop.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 主窗口、迷你窗与桌面歌词都不可见时，界面相关的高频推送可降频
object AppVisibility {
    private val _uiHidden = MutableStateFlow(false)
    val uiHidden: StateFlow<Boolean> = _uiHidden.asStateFlow()

    fun setUiHidden(hidden: Boolean) {
        _uiHidden.value = hidden
    }
}
