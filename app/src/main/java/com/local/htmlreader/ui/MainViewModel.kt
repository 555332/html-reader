package com.local.htmlreader.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.local.htmlreader.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = DocumentRepository(application)
    val libraryRoot = repository.libraryRoot
    val documents = repository.documents
    val settings = repository.settingsFlow.stateIn(viewModelScope, SharingStarted.Eagerly, ReaderSettings())
    private val active = MutableStateFlow<String?>(null)
    val activeDocId = active.asStateFlow()
    private val message = MutableStateFlow<String?>(null)
    val statusMessage = message.asStateFlow()
    private val busy = MutableStateFlow(false)
    val isSyncing = busy.asStateFlow()
    private val ready = MutableStateFlow(false)
    val initialized = ready.asStateFlow()
    private var resume = true
    private var loadError: String? = null

    private val loading = viewModelScope.launch {
        try {
            repository.loadIndex()
            val prefs = repository.settingsFlow.first()
            if (resume && prefs.autoResumeLast) active.value = prefs.lastOpenedDocId
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            loadError = "书架读取失败，请重启后重试"
            message.value = loadError
        } finally {
            ready.value = true
        }
    }

    private fun perform(showBusy: Boolean = false, action: suspend () -> Unit) {
        viewModelScope.launch {
            if (showBusy) busy.value = true
            try {
                loading.join()
                loadError?.let { message.value = it } ?: action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message.value = when (error) {
                    is SecurityException -> "文件夹授权已失效，请重新绑定"
                    else -> error.message ?: "操作失败，请重试"
                }
            } finally {
                if (showBusy) busy.value = false
            }
        }
    }

    fun openDocument(id: String) {
        resume = false
        active.value = id
        perform { repository.markOpened(id) }
    }

    fun closeReader() { active.value = null }

    fun restoreShelf(uri: Uri) = perform(showBusy = true) {
        val count = repository.restoreShelf(uri)
        message.value = "已恢复 $count 篇文档，已存在的条目会跳过"
    }

    fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        resume = false
        perform(showBusy = true) {
            val result = repository.importFiles(uris)
            if (uris.size == 1 && result.updated.isNotEmpty()) openDocument(result.updated.single().id)
            else message.value = result.summary("导入")
        }
    }

    fun syncFolder(tree: Uri? = null) {
        val uri = tree ?: settings.value.boundFolderUri?.let(Uri::parse) ?: return
        perform(showBusy = true) {
            val result = repository.syncFolder(uri, bind = tree != null)
            message.value = if (result.updated.isEmpty() && result.failed == 0 && tree != null)
                "文件夹已绑定，暂无新文档" else result.summary("同步")
        }
    }

    private fun ImportResult.summary(verb: String) = when {
        failed > 0 && updated.isEmpty() -> "${verb}失败，${error}"
        failed > 0 -> "已$verb ${updated.size} 篇，$failed 篇失败"
        updated.isEmpty() -> "书架已是最新"
        else -> "已$verb ${updated.size} 篇"
    }

    fun refresh(doc: HtmlDocument, onDone: () -> Unit) {
        val uri = doc.sourceUri ?: return
        perform(showBusy = true) {
            val result = repository.importFiles(listOf(Uri.parse(uri)))
            if (result.failed == 0 && active.value == doc.id) {
                onDone()
                message.value = "已从原文件更新"
            } else if (result.failed != 0) message.value = "未能刷新，已保留本地副本"
        }
    }

    fun updateProgress(id: String, ratio: Float, leaving: Boolean) =
        perform { repository.updateProgress(id, ratio, leaving) }

    fun updatePosition(id: String, position: ReadingPosition, leaving: Boolean) =
        perform { repository.updatePosition(id, position, leaving) }

    fun togglePin(id: String) = perform { repository.togglePin(id) }
    fun deleteDocument(id: String) = perform {
        repository.deleteDocument(id)
        android.webkit.WebStorage.getInstance().deleteOrigin(com.local.htmlreader.web.documentOrigin(id))
        message.value = "已移出书架"
    }

    fun setThemeMode(mode: ReaderThemeMode) = perform { repository.setThemeMode(mode) }
    fun setTextZoom(zoom: Int) = perform { repository.setTextZoom(zoom) }
    fun setAutoResume(enabled: Boolean) = perform { repository.setAutoResume(enabled) }
    fun setKeepScreenOn(enabled: Boolean) = perform { repository.setKeepScreenOn(enabled) }
    fun clearStatusMessage() { message.value = null }
    override fun onCleared() = repository.close()
}
