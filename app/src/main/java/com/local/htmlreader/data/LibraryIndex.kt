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
internal class LibraryIndex(context: Context) : SQLiteOpenHelper(context, "library.db", null, 2) {
    private val legacy = File(context.filesDir, "library_index.json")
    private val json = Json { ignoreUnknownKeys = true }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE docs (id TEXT PRIMARY KEY, metadata TEXT NOT NULL, progress REAL NOT NULL, position TEXT)")
        // SQLiteOpenHelper wraps creation and migration in one transaction. Never erase the old index.
        if (legacy.isFile) {
            val docs = json.decodeFromString<List<HtmlDocument>>(legacy.readText())
            write(db, docs)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2)
        // In v1 the live scroll value was in progress, not in the metadata snapshot.
        db.execSQL("ALTER TABLE docs ADD COLUMN position TEXT")
    }

    fun read(): List<HtmlDocument> = readableDatabase.rawQuery("SELECT metadata, progress, position FROM docs", null).use {
        buildList {
            while (it.moveToNext()) {
                val doc = json.decodeFromString<HtmlDocument>(it.getString(0))
                val ratio = it.getFloat(1).coerceIn(0f, 1f)
                val position = if (it.isNull(2)) ReadingPosition(offset = ratio)
                    else json.decodeFromString<ReadingPosition>(it.getString(2)).normalized()
                add(doc.copy(scrollProgress = ratio, position = position))
            }
        }
    }

    fun save(docs: Collection<HtmlDocument>) {
        writableDatabase.transaction { write(this, docs) }
    }

    private fun write(db: SQLiteDatabase, docs: Collection<HtmlDocument>) {
        db.compileStatement("INSERT OR REPLACE INTO docs(id, metadata, progress, position) VALUES (?, ?, ?, ?)").use { statement ->
            for (doc in docs) {
                statement.bindString(1, doc.id)
                statement.bindString(2, json.encodeToString(doc.copy(scrollProgress = 0f, position = ReadingPosition())))
                statement.bindDouble(3, doc.scrollProgress.toDouble())
                statement.bindString(4, json.encodeToString(doc.position))
                statement.executeInsert()
            }
        }
    }

    fun progress(id: String, value: Float, position: ReadingPosition = ReadingPosition(offset = value)) {
        val values = ContentValues(2).apply {
            put("progress", value)
            put("position", json.encodeToString(position))
        }
        writableDatabase.update("docs", values, "id = ?", arrayOf(id))
    }

    fun delete(id: String) {
        writableDatabase.delete("docs", "id = ?", arrayOf(id))
    }
}
