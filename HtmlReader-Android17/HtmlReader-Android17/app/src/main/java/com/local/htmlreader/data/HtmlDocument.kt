package com.local.htmlreader.data

import kotlinx.serialization.Serializable

@Serializable
data class HtmlDocument(
    val id: String,
    val title: String,
    val fileName: String,
    val sandboxRelPath: String,
    val sourceUri: String? = null,
    val sourceModified: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val scrollProgress: Float = 0f,
    val lastOpenedAt: Long = System.currentTimeMillis(),
    val addedAt: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false
)

@Serializable
data class TocItem(
    val level: Int,
    val text: String,
    val elementId: String
)
