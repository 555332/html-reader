package com.local.htmlreader.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

private val Context.readerDataStore by preferencesDataStore(name = "reader_settings")

class DocumentRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val indexMutex = Mutex()
    private val libraryRoot: File = File(context.filesDir, "library").apply { mkdirs() }
    private val indexFile: File = File(context.filesDir, "library_index.json")

    private val _documents = MutableStateFlow<List<HtmlDocument>>(emptyList())
    val documents: StateFlow<List<HtmlDocument>> = _documents.asStateFlow()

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

    fun getLibraryRoot(): File = libraryRoot

    suspend fun loadIndex() = withContext(Dispatchers.IO) {
        indexMutex.withLock {
            if (!indexFile.exists()) {
                _documents.value = emptyList()
                return@withLock
            }
            val parsed = runCatching {
                json.decodeFromString<List<HtmlDocument>>(indexFile.readText(Charsets.UTF_8))
            }.getOrDefault(emptyList())

            val valid = parsed.filter { File(libraryRoot, it.sandboxRelPath).exists() }
            _documents.value = sortDocs(valid)
            if (valid.size != parsed.size) {
                saveIndexLocked(valid)
            }
        }
    }

    /**
     * 核心防断联导入：
     * 无论是从外部文件管理器（临时 content:// URI）还是 SAF 选择器打开，
     * 都立刻将 HTML 镜像写入应用私有沙盒 filesDir/library/<id>/index.html，
     * 彻底摆脱系统临时 URI 权限回收导致的“断联”问题。
     */
    suspend fun importFromUri(
        uri: Uri,
        tryPersistPermission: Boolean = true
    ): Result<HtmlDocument> = withContext(Dispatchers.IO) {
        runCatching {
            if (tryPersistPermission) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }

            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("无法读取文件内容，请检查文件是否存在")

            val fileName = resolveDisplayName(uri)
            val extractedTitle = extractHtmlTitle(bytes)
                ?: fileName.removeSuffix(".html").removeSuffix(".htm")
            val docId = sha256Short(uri.toString().toByteArray() + fileName.toByteArray(), bytes)

            val docDir = File(libraryRoot, docId).apply { mkdirs() }
            val targetFile = File(docDir, "index.html")
            targetFile.writeBytes(bytes)

            val now = System.currentTimeMillis()
            val relPath = "$docId/index.html"

            indexMutex.withLock {
                val current = _documents.value.toMutableList()
                val existingIdx = current.indexOfFirst {
                    it.id == docId || (it.sourceUri != null && it.sourceUri == uri.toString())
                }
                val doc = if (existingIdx >= 0) {
                    val old = current[existingIdx]
                    old.copy(
                        title = extractedTitle,
                        fileName = fileName,
                        sandboxRelPath = relPath,
                        sourceUri = uri.toString(),
                        fileSizeBytes = bytes.size.toLong(),
                        lastOpenedAt = now
                    ).also { current[existingIdx] = it }
                } else {
                    HtmlDocument(
                        id = docId,
                        title = extractedTitle,
                        fileName = fileName,
                        sandboxRelPath = relPath,
                        sourceUri = uri.toString(),
                        fileSizeBytes = bytes.size.toLong(),
                        lastOpenedAt = now,
                        addedAt = now
                    ).also { current.add(it) }
                }
                val sorted = sortDocs(current)
                saveIndexLocked(sorted)
                _documents.value = sorted
                doc
            }
        }
    }

    suspend fun bindAndSyncFolder(treeUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            context.readerDataStore.edit { it[KEY_BOUND_FOLDER] = treeUri.toString() }
            syncBoundFolder(treeUri)
        }
    }

    suspend fun syncBoundFolder(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext 0
        val htmlFiles = mutableListOf<DocumentFile>()
        collectHtmlFiles(rootDoc, htmlFiles, maxDepth = 3)

        var importedCount = 0
        val existingByUri = _documents.value.associateBy { it.sourceUri }

        for (file in htmlFiles) {
            val uriStr = file.uri.toString()
            val existing = existingByUri[uriStr]
            val lastMod = file.lastModified()
            val length = file.length()

            if (existing != null &&
                existing.sourceModified == lastMod &&
                existing.fileSizeBytes == length &&
                File(libraryRoot, existing.sandboxRelPath).exists()
            ) {
                continue
            }

            val bytes = runCatching {
                context.contentResolver.openInputStream(file.uri)?.use { it.readBytes() }
            }.getOrNull() ?: continue

            val fileName = file.name ?: "未命名.html"
            val title = extractHtmlTitle(bytes)
                ?: fileName.removeSuffix(".html").removeSuffix(".htm")
            val docId = existing?.id ?: sha256Short(uriStr.toByteArray(), bytes)

            val docDir = File(libraryRoot, docId).apply { mkdirs() }
            File(docDir, "index.html").writeBytes(bytes)
            val relPath = "$docId/index.html"

            indexMutex.withLock {
                val current = _documents.value.toMutableList()
                val idx = current.indexOfFirst { it.id == docId || it.sourceUri == uriStr }
                if (idx >= 0) {
                    val old = current[idx]
                    current[idx] = old.copy(
                        title = title,
                        fileName = fileName,
                        sandboxRelPath = relPath,
                        sourceModified = lastMod,
                        fileSizeBytes = length
                    )
                } else {
                    current.add(
                        HtmlDocument(
                            id = docId,
                            title = title,
                            fileName = fileName,
                            sandboxRelPath = relPath,
                            sourceUri = uriStr,
                            sourceModified = lastMod,
                            fileSizeBytes = length,
                            lastOpenedAt = lastMod.takeIf { it > 0 } ?: System.currentTimeMillis(),
                            addedAt = System.currentTimeMillis()
                        )
                    )
                }
                val sorted = sortDocs(current)
                saveIndexLocked(sorted)
                _documents.value = sorted
            }
            importedCount++
        }
        importedCount
    }

    suspend fun refreshDocument(docId: String): Result<HtmlDocument> = withContext(Dispatchers.IO) {
        val doc = _documents.value.firstOrNull { it.id == docId }
            ?: return@withContext Result.failure(IllegalStateException("文档不存在"))
        val sourceUriStr = doc.sourceUri
            ?: return@withContext Result.failure(IllegalStateException("该文档未记录原始路径"))
        importFromUri(Uri.parse(sourceUriStr), tryPersistPermission = false)
    }

    suspend fun updateProgress(docId: String, progress: Float) = withContext(Dispatchers.IO) {
        val clamped = progress.coerceIn(0f, 1f)
        indexMutex.withLock {
            val current = _documents.value.toMutableList()
            val idx = current.indexOfFirst { it.id == docId }
            if (idx < 0) return@withLock
            val old = current[idx]
            if (kotlin.math.abs(old.scrollProgress - clamped) < 0.002f) return@withLock
            current[idx] = old.copy(scrollProgress = clamped, lastOpenedAt = System.currentTimeMillis())
            saveIndexLocked(current)
            _documents.value = sortDocs(current)
        }
    }

    suspend fun markOpened(docId: String) = withContext(Dispatchers.IO) {
        context.readerDataStore.edit { it[KEY_LAST_DOC_ID] = docId }
        indexMutex.withLock {
            val current = _documents.value.toMutableList()
            val idx = current.indexOfFirst { it.id == docId }
            if (idx < 0) return@withLock
            current[idx] = current[idx].copy(lastOpenedAt = System.currentTimeMillis())
            val sorted = sortDocs(current)
            saveIndexLocked(sorted)
            _documents.value = sorted
        }
    }

    suspend fun togglePin(docId: String) = withContext(Dispatchers.IO) {
        indexMutex.withLock {
            val current = _documents.value.toMutableList()
            val idx = current.indexOfFirst { it.id == docId }
            if (idx < 0) return@withLock
            current[idx] = current[idx].copy(isPinned = !current[idx].isPinned)
            val sorted = sortDocs(current)
            saveIndexLocked(sorted)
            _documents.value = sorted
        }
    }

    suspend fun deleteDocument(docId: String) = withContext(Dispatchers.IO) {
        indexMutex.withLock {
            val current = _documents.value.toMutableList()
            val removed = current.firstOrNull { it.id == docId } ?: return@withLock
            current.removeAll { it.id == docId }
            File(libraryRoot, removed.sandboxRelPath).parentFile?.deleteRecursively()
            val sorted = sortDocs(current)
            saveIndexLocked(sorted)
            _documents.value = sorted
        }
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

    private fun saveIndexLocked(list: List<HtmlDocument>) {
        val temp = File(context.filesDir, "library_index.json.tmp")
        temp.writeText(json.encodeToString(list), Charsets.UTF_8)
        temp.renameTo(indexFile)
    }

    private fun sortDocs(list: List<HtmlDocument>): List<HtmlDocument> {
        return list.sortedWith(
            compareByDescending<HtmlDocument> { it.isPinned }
                .thenByDescending { it.lastOpenedAt }
        )
    }

    private fun collectHtmlFiles(dir: DocumentFile, out: MutableList<DocumentFile>, maxDepth: Int) {
        if (maxDepth < 0) return
        dir.listFiles().forEach { child ->
            if (child.isDirectory) {
                collectHtmlFiles(child, out, maxDepth - 1)
            } else if (child.isFile) {
                val name = child.name?.lowercase() ?: ""
                if (name.endsWith(".html") || name.endsWith(".htm")) {
                    out.add(child)
                }
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "未命名文档.html"
    }

    private fun extractHtmlTitle(bytes: ByteArray): String? {
        val headSnippet = String(bytes, 0, minOf(bytes.size, 8192), Charsets.UTF_8)
        val match = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(headSnippet)
        return match?.groupValues?.getOrNull(1)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun sha256Short(prefix: ByteArray, content: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(prefix)
        md.update(content, 0, minOf(content.size, 16384))
        return md.digest().take(8).joinToString("") { "%02x".format(it) }
    }
}
