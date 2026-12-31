package com.local.htmlreader

import android.content.ContentValues
import android.content.Context
import com.local.htmlreader.data.DocumentFormat
import com.local.htmlreader.data.DocumentRepository
import com.local.htmlreader.data.ReadingPosition
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class UpgradeTest {
    @Test
    fun opensVersionOneShelfAndRetainsItsDocumentAndProgress() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val relative = "old-book/index.html"
        val mirror = File(context.filesDir, "library/$relative")
        val html = "<title>旧版文档</title><p>升级后仍可离线阅读。</p>"
        mirror.parentFile!!.mkdirs()
        mirror.writeText(html)

        context.openOrCreateDatabase("library.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE docs (id TEXT PRIMARY KEY, metadata TEXT NOT NULL, progress REAL NOT NULL)")
            db.insertOrThrow("docs", null, ContentValues().apply {
                put("id", "old-book")
                put("metadata", """{"id":"old-book","title":"旧版文档","fileName":"old.html",
                    "sandboxRelPath":"$relative","sourceUri":"content://sample/old.html",
                    "lastOpenedAt":234,"addedAt":123,"isPinned":true}""")
                put("progress", 0.625)
            })
            db.version = 1
        }

        val repository = DocumentRepository(context)
        try {
            repository.loadIndex()
            val document = repository.documents.value.single()
            assertEquals("old-book", document.id)
            assertEquals("旧版文档", document.title)
            assertEquals("content://sample/old.html", document.sourceUri)
            assertEquals(234L, document.lastOpenedAt)
            assertEquals(123L, document.addedAt)
            assertEquals(DocumentFormat.HTML, document.format)
            assertTrue(document.isPinned)
            assertEquals(0.625f, document.scrollProgress, 0f)
            assertEquals(ReadingPosition(offset = 0.625f), document.position)
            assertEquals(html, mirror.readText())
            repository.updatePosition(document.id, ReadingPosition(offset = 0.75f), leaving = true)
        } finally {
            repository.close()
        }

        val reopened = DocumentRepository(context)
        try {
            reopened.loadIndex()
            val document = reopened.documents.value.single()
            assertEquals(0.75f, document.position.offset, 0f)
            assertEquals(0.75f, document.scrollProgress, 0f)
            assertTrue(document.isPinned)
        } finally {
            reopened.close()
        }
    }
}
