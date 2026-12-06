package com.takesticker.data

sealed interface ScanState {
    data object Idle : ScanState
    data object Scanning : ScanState
    data class Done(val count: Int, val warnings: Int) : ScanState
    data class Error(val message: String) : ScanState
}
