package com.render.shared.editor

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val percent: Int) : ExportState
    data class Done(val message: String) : ExportState
    data class Failed(val message: String) : ExportState
}
