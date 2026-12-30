package com.local.htmlreader.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Only [DocumentRepository] accesses the index, under its mutex on the IO dispatcher. */
internal class LibraryIndex(context: Context) : SQLiteOpenHelper(context, "library.db", null, 1) {
    private val legacy = File(context.filesDir, "library_index.json")
    private val json = Json { ignoreUnknownKeys = true }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE docs (id TEXT PRIMARY KEY, metadata TEXT NOT NULL, progress REAL NOT NULL)")
        // SQLiteOpenHelper wraps creation and migration in one transaction. Never erase the old index.
        if (legacy.isFile) {
            val docs = json.decodeFromString<List<HtmlDocument>>(legacy.readText())
            write(db, docs)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        error("没有从 $oldVersion 到 $newVersion 的书架迁移方案")

    fun read(): List<HtmlDocument> = readableDatabase.rawQuery("SELECT metadata, progress FROM docs", null).use {
        buildList {
            while (it.moveToNext()) {
                val doc = json.decodeFromString<HtmlDocument>(it.getString(0))
                add(doc.copy(scrollProgress = it.getFloat(1).coerceIn(0f, 1f)))
            }
        }
    }

    fun save(docs: Collection<HtmlDocument>) {
        writableDatabase.transaction { write(this, docs) }
    }

    private fun write(db: SQLiteDatabase, docs: Collection<HtmlDocument>) {
        db.compileStatement("INSERT OR REPLACE INTO docs VALUES (?, ?, ?)").use { statement ->
            for (doc in docs) {
                statement.bindString(1, doc.id)
                statement.bindString(2, json.encodeToString(doc.copy(scrollProgress = 0f)))
                statement.bindDouble(3, doc.scrollProgress.toDouble())
                statement.executeInsert()
            }
        }
    }

    fun progress(id: String, value: Float) {
        val values = ContentValues(1).apply { put("progress", value) }
        writableDatabase.update("docs", values, "id = ?", arrayOf(id))
    }

    fun delete(id: String) {
        writableDatabase.delete("docs", "id = ?", arrayOf(id))
    }
}
