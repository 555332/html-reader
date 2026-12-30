package com.local.htmlreader.data

enum class ReaderThemeMode(val label: String) {
    ORIGINAL("原色"),
    SEPIA("纸张"),
    DARK("夜间")
}

data class ReaderSettings(
    val themeMode: ReaderThemeMode = ReaderThemeMode.ORIGINAL,
    val textZoom: Int = 100,
    val autoResumeLast: Boolean = true,
    val keepScreenOn: Boolean = false,
    val boundFolderUri: String? = null,
    val lastOpenedDocId: String? = null
)
