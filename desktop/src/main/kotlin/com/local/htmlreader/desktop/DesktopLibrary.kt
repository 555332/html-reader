package com.local.htmlreader.desktop

import com.local.htmlreader.data.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/** Keep the connection scoped to an operation so an idle app never locks a backup. */
class DesktopLibrary(private val root: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val index = File(root, "library.db")

    init {
        root.mkdirs()
        Class.forName("org.sqlite.JDBC")
        database { db ->
            db.createStatement().use {
                it.execute("CREATE TABLE IF NOT EXISTS docs (id TEXT PRIMARY KEY, source TEXT UNIQUE, metadata TEXT NOT NULL)")
            }
        }
    }

    private fun <T> database(block: (Connection) -> T): T =
        DriverManager.getConnection("jdbc:sqlite:" + index.absolutePath).use(block)

    private fun read(db: Connection): List<HtmlDocument> = db.createStatement().use { query ->
        query.executeQuery("SELECT metadata FROM docs").use { rows ->
            buildList {
                while (rows.next()) add(json.decodeFromString<HtmlDocument>(rows.getString(1)))
            }
        }
    }

    fun file(doc: HtmlDocument) = mirrorFile(root, doc.sandboxRelPath)

    @Synchronized
    fun list() = database { db ->
        read(db).filter { file(it).isFile }.sortedWith(compareByDescending<HtmlDocument> { it.isPinned }
            .thenByDescending { it.lastOpenedAt }.thenByDescending { it.addedAt })
    }

    @Synchronized
    fun importFiles(files: List<File>) = database { db ->
        val existing = read(db).associateBy { it.sourceUri }
        val updated = mutableListOf<HtmlDocument>()
        var failed = 0
        var error: String? = null
        val seen = mutableSetOf<File>()
        for (source in files) {
            try {
                val input = source.canonicalFile
                if (!seen.add(input)) continue
                require(input.isFile && !input.toPath().startsWith(root.canonicalFile.toPath())) { "请选择书库以外的原文件" }
                val format = requireNotNull(DocumentFormat.detect(input.name)) { "暂不支持此格式" }
                val uri = input.toURI().toASCIIString()
                updated += input.inputStream().use {
                    importDocument(root, uri, input.name, format, input.lastModified(), existing[uri], it)
                }
            } catch (e: Exception) {
                failed++
                error = source.name + " · " + (e.message ?: "导入失败")
            }
        }
        if (updated.isNotEmpty()) {
            db.autoCommit = false
            try {
                db.prepareStatement("INSERT OR REPLACE INTO docs(id, source, metadata) VALUES(?, ?, ?)").use { statement ->
                    for (doc in updated) {
                        statement.setString(1, doc.id)
                        statement.setString(2, doc.sourceUri)
                        statement.setString(3, json.encodeToString(doc))
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
                db.commit()
            } catch (e: Exception) {
                db.rollback()
                throw e
            }
        }
        ImportResult(updated, failed, error)
    }

    @Synchronized
    private fun change(id: String, action: (HtmlDocument) -> HtmlDocument?) = database { db ->
        val doc = db.prepareStatement("SELECT metadata FROM docs WHERE id=?").use {
            it.setString(1, id)
            it.executeQuery().use { row ->
                if (!row.next()) return@database
                json.decodeFromString<HtmlDocument>(row.getString(1))
            }
        }
        val next = action(doc)
        if (next == null) {
            val copy = file(doc)
            db.prepareStatement("DELETE FROM docs WHERE id=?").use {
                it.setString(1, id)
                it.executeUpdate()
            }
            copy.delete()
            copy.parentFile.delete()
        } else if (next != doc) {
            db.prepareStatement("UPDATE docs SET metadata=? WHERE id=?").use {
                it.setString(1, json.encodeToString(next))
                it.setString(2, id)
                it.executeUpdate()
            }
        }
        Unit
    }

    fun open(id: String) = change(id) { it.copy(lastOpenedAt = System.currentTimeMillis()) }
    fun progress(id: String, position: ReadingPosition) = change(id) { it.withPosition(position) }
    fun togglePin(id: String) = change(id) { it.copy(isPinned = !it.isPinned) }
    fun remove(id: String) = change(id) { null }
}
