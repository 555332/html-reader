package com.local.htmlreader.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.local.htmlreader.data.DocumentRepository
import com.local.htmlreader.data.HtmlDocument
import com.local.htmlreader.data.ReaderSettings
import com.local.htmlreader.data.ReaderThemeMode
import com.local.htmlreader.data.TocItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val repository = DocumentRepository(application)

    val documents: StateFlow<List<HtmlDocument>> = repository.documents

    val settings: StateFlow<ReaderSettings> = repository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ReaderSettings()
    )

    private val _activeDocId = MutableStateFlow<String?>(null)
    val activeDocId: StateFlow<String?> = _activeDocId.asStateFlow()

    private val _tocItems = MutableStateFlow<List<TocItem>>(emptyList())
    val tocItems: StateFlow<List<TocItem>> = _tocItems.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private var didAutoResume = false

    init {
        viewModelScope.launch {
            repository.loadIndex()
            val currentSettings = repository.settingsFlow.first()
            if (!didAutoResume && currentSettings.autoResumeLast && _activeDocId.value == null) {
                didAutoResume = true
                val lastId = currentSettings.lastOpenedDocId
                if (lastId != null && repository.documents.value.any { it.id == lastId }) {
                    _activeDocId.value = lastId
                }
            }
        }
    }

    fun openDocument(docId: String) {
        didAutoResume = true
        _tocItems.value = emptyList()
        _activeDocId.value = docId
        viewModelScope.launch {
            repository.markOpened(docId)
        }
    }

    fun closeReader() {
        _activeDocId.value = null
        _tocItems.value = emptyList()
    }

    fun importAndOpen(uri: Uri) {
        didAutoResume = true
        viewModelScope.launch {
            repository.importFromUri(uri, tryPersistPermission = true)
                .onSuccess { doc ->
                    _tocItems.value = emptyList()
                    _activeDocId.value = doc.id
                    repository.markOpened(doc.id)
                    _statusMessage.value = "已安全导入并缓存：${doc.title}"
                }
                .onFailure { err ->
                    _statusMessage.value = "导入失败：${err.message ?: "未知错误"}"
                }
        }
    }

    fun bindFolder(treeUri: Uri) {
        viewModelScope.launch {
            _isSyncing.value = true
            repository.bindAndSyncFolder(treeUri)
                .onSuccess { count ->
                    _statusMessage.value = if (count > 0) "已绑定文件夹，同步 $count 篇 HTML" else "已绑定文件夹，当前无新增更新"
                }
                .onFailure { err ->
                    _statusMessage.value = "绑定失败：${err.message ?: "未知错误"}"
                }
            _isSyncing.value = false
        }
    }

    fun syncBoundFolder() {
        val uriStr = settings.value.boundFolderUri ?: run {
            _statusMessage.value = "请先绑定一个存放 HTML 的文件夹"
            return
        }
        viewModelScope.launch {
            _isSyncing.value = true
            runCatching { repository.syncBoundFolder(Uri.parse(uriStr)) }
                .onSuccess { count ->
                    _statusMessage.value = if (count > 0) "同步完成，更新了 $count 篇文档" else "书架已是最新"
                }
                .onFailure { err ->
                    _statusMessage.value = "同步失败：${err.message ?: "权限可能已取消"}"
                }
            _isSyncing.value = false
        }
    }

    fun refreshActiveDocument(docId: String, onRefreshed: () -> Unit) {
        viewModelScope.launch {
            repository.refreshDocument(docId)
                .onSuccess {
                    _statusMessage.value = "已从原文件重新同步"
                    onRefreshed()
                }
                .onFailure { err ->
                    _statusMessage.value = "无法从原路径刷新（当前仍保留本地镜像）：${err.message}"
                }
        }
    }

    fun updateProgress(docId: String, ratio: Float) {
        viewModelScope.launch {
            repository.updateProgress(docId, ratio)
        }
    }

    fun updateToc(items: List<TocItem>) {
        _tocItems.value = items
    }

    fun togglePin(docId: String) {
        viewModelScope.launch { repository.togglePin(docId) }
    }

    fun deleteDocument(docId: String) {
        viewModelScope.launch {
            if (_activeDocId.value == docId) {
                _activeDocId.value = null
            }
            repository.deleteDocument(docId)
            _statusMessage.value = "已从书架移除"
        }
    }

    fun setThemeMode(mode: ReaderThemeMode) {
        viewModelScope.launch { repository.setThemeMode(mode) }
    }

    fun setTextZoom(zoom: Int) {
        viewModelScope.launch { repository.setTextZoom(zoom) }
    }

    fun setAutoResume(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoResume(enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch { repository.setKeepScreenOn(enabled) }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }
}
