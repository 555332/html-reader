package com.local.htmlreader.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.CharacterCodingException
import java.util.UUID
import kotlin.coroutines.coroutineContext

private val Context.readerDataStore by preferencesDataStore(name = "reader_settings")

data class ImportResult(val updated: List<HtmlDocument>, val failed: Int, val error: String?)

class DocumentRepository(private val context: Context) {
    val libraryRoot = File(context.filesDir, "library")
    private val resolver = context.contentResolver
    private val index = LibraryIndex(context)
    private val mutex = Mutex()
    private val records = mutableMapOf<String, HtmlDocument>()
    private val _documents = MutableStateFlow<List<HtmlDocument>>(emptyList())
    val documents = _documents.asStateFlow()
    private val order = compareByDescending<HtmlDocument> { it.isPinned }
        .thenByDescending { it.lastOpenedAt }.thenByDescending { it.addedAt }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_TEXT_ZOOM = intPreferencesKey("text_zoom")
        private val KEY_AUTO_RESUME = booleanPreferencesKey("auto_resume_last")
        private val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        private val KEY_BOUND_FOLDER = stringPreferencesKey("bound_folder_uri")
        private val KEY_LAST_DOC_ID = stringPreferencesKey("last_opened_doc_id")
    }

    val settingsFlow: Flow<ReaderSettings> = context.readerDataStore.data.map { prefs ->
        val modeName = prefs[KEY_THEME_MODE] ?: ReaderThemeMode.ORIGINAL.name
        val themeMode = runCatching { ReaderThemeMode.valueOf(modeName) }
            .getOrDefault(ReaderThemeMode.ORIGINAL)
        ReaderSettings(
            themeMode = themeMode,
            textZoom = (prefs[KEY_TEXT_ZOOM] ?: 100).coerceIn(75, 200),
            autoResumeLast = prefs[KEY_AUTO_RESUME] ?: true,
            keepScreenOn = prefs[KEY_KEEP_SCREEN_ON] ?: false,
            boundFolderUri = prefs[KEY_BOUND_FOLDER],
            lastOpenedDocId = prefs[KEY_LAST_DOC_ID]
        )
    }

    private suspend fun <T> locked(block: suspend () -> T) = mutex.withLock {
        withContext(Dispatchers.IO) { block() }
    }

    private fun publish() {
        _documents.value = records.values.sortedWith(order)
    }

    suspend fun loadIndex() = locked {
        val loaded = index.read().filter { File(libraryRoot, it.sandboxRelPath).isFile }
        records.clear()
        loaded.associateByTo(records) { it.id }
        publish()
    }

    private fun persist(uri: Uri) {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    suspend fun importFiles(uris: List<Uri>) = locked {
        import(uris.distinct(), sync = false) { uri ->
            val source = resolver.source(uri)
            // External file managers may grant access only for the lifetime of this activity.
            runCatching { persist(uri) }
            source
        }
    }

    suspend fun syncFolder(uri: Uri, bind: Boolean) = locked {
        if (bind) persist(uri)
        val files = resolver.scan(uri)
        if (bind) context.readerDataStore.edit { it[KEY_BOUND_FOLDER] = uri.toString() }
        import(files.distinctBy { it.uri }, sync = true) { it }
    }

    private suspend fun <T> import(
        files: List<T>, sync: Boolean, resolve: (T) -> Source
    ): ImportResult {
        val byUri = records.values.associateBy { it.sourceUri }
        val updates = mutableListOf<HtmlDocument>()
        var failed = 0
        var reason: String? = null
        for (item in files) {
            coroutineContext.ensureActive()
            try {
                val source = resolve(item)
                val uri = source.uri.toString()
                val old = byUri[uri]
                if (sync && old != null && source.matches(old) && File(libraryRoot, old.sandboxRelPath).isFile) continue
                val id = old?.id ?: UUID.randomUUID().toString()
                val path = old?.sandboxRelPath ?: "$id/index.html"
                val file = File(libraryRoot, path)
                val mirror = checkNotNull(resolver.openInputStream(source.uri)) { "无法读取文件" }.use {
                    DocumentConverter.save(it, file, source.format)
                }
                val now = System.currentTimeMillis()
                updates += HtmlDocument(
                    id = id, sourceUri = uri, fileName = source.name, sandboxRelPath = path,
                    title = mirror.title ?: source.name.substringBeforeLast('.').ifBlank { source.name },
                    format = source.format, fileSizeBytes = mirror.bytes, sourceModified = source.modified,
                    scrollProgress = old?.scrollProgress ?: 0f, isPinned = old?.isPinned ?: false,
                    addedAt = old?.addedAt ?: now, lastOpenedAt = old?.lastOpenedAt ?: 0L
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                reason = when (e) {
                    is CharacterCodingException -> "请使用 UTF-8 编码的文本"
                    is SecurityException -> "读取权限已失效，请重新选择文件"
                    else -> e.message ?: "读取失败"
                }
            }
        }
        if (updates.isNotEmpty()) save(updates)
        return ImportResult(updates, failed, reason)
    }

    private fun save(docs: List<HtmlDocument>) {
        index.save(docs)
        docs.associateByTo(records) { it.id }
        publish()
    }

    suspend fun markOpened(id: String) = locked {
        val doc = records[id] ?: return@locked
        save(listOf(doc.copy(lastOpenedAt = System.currentTimeMillis())))
        context.readerDataStore.edit { it[KEY_LAST_DOC_ID] = id }
    }

    // A scroll never changes shelf ordering. Publish a fresh snapshot once on exit.
    suspend fun updateProgress(id: String, ratio: Float, leaving: Boolean) = locked {
        val doc = records[id] ?: return@locked
        if (ratio.isFinite()) {
            val value = ratio.coerceIn(0f, 1f)
            if (doc.scrollProgress != value) {
                index.progress(id, value)
                records[id] = doc.copy(scrollProgress = value)
            }
        }
        if (leaving) publish()
    }

    suspend fun togglePin(id: String) = locked {
        val doc = records[id] ?: return@locked
        save(listOf(doc.copy(isPinned = !doc.isPinned)))
    }

    suspend fun deleteDocument(id: String) = locked {
        val doc = records[id] ?: return@locked
        index.delete(id)
        records.remove(id)
        publish()
        val file = File(libraryRoot, doc.sandboxRelPath)
        file.delete()
        file.parentFile?.delete()
        context.readerDataStore.edit { if (it[KEY_LAST_DOC_ID] == id) it.remove(KEY_LAST_DOC_ID) }
        Unit
    }

    suspend fun setThemeMode(mode: ReaderThemeMode) {
        context.readerDataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setTextZoom(zoom: Int) {
        context.readerDataStore.edit { it[KEY_TEXT_ZOOM] = zoom.coerceIn(75, 200) }
    }

    suspend fun setAutoResume(enabled: Boolean) {
        context.readerDataStore.edit { it[KEY_AUTO_RESUME] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.readerDataStore.edit { it[KEY_KEEP_SCREEN_ON] = enabled }
    }
    fun close() = index.close()
}
