package com.local.htmlreader.data

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import kotlin.system.measureNanoTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LibraryIndexTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test fun batchImportRefreshAndReopen() = runBlocking {
        val html = File(app.cacheDir, "note.html").apply { writeText("<title>初稿</title>") }
        val text = File(app.cacheDir, "book.txt").apply { writeText("第一章") }
        val other = File(app.cacheDir, "unsupported.pdf").apply { writeText("unsupported") }
        val repo = DocumentRepository(app)
        repo.loadIndex()
        val result = repo.importFiles(listOf(html, text, other, html).map(Uri::fromFile))
        assertEquals(2, result.updated.size)
        assertEquals(1, result.failed)
        val original = result.updated.first()
        repo.togglePin(original.id)
        repo.updateProgress(original.id, .48f, leaving = true)
        html.writeText("<title>修订稿</title>")
        val revised = repo.importFiles(listOf(Uri.fromFile(html))).updated.single()
        assertEquals(original.id, revised.id)
        assertEquals(original.sandboxRelPath, revised.sandboxRelPath)
        repo.close()
        val restored = DocumentRepository(app)
        restored.loadIndex()
        val first = restored.documents.value.first()
        assertEquals("修订稿", first.title)
        assertTrue(first.isPinned)
        assertEquals(.48f, first.scrollProgress)
        assertEquals(DocumentFormat.TEXT, restored.documents.value.last().format)
        restored.close()
    }

    @Test fun migratesOldIndexAndKeepsProgressAfterRestart() {
        val legacy = File(app.filesDir, "library_index.json")
        legacy.writeText("""[{"id":"a","title":"旧书","fileName":"a.html","sandboxRelPath":"a/index.html",
            "isPinned":true,"scrollProgress":0.25,"addedAt":123,"lastOpenedAt":456}]""")
        LibraryIndex(app).use { db ->
            val doc = db.read().single()
            assertTrue(doc.isPinned)
            assertEquals(DocumentFormat.HTML, doc.format)
            assertEquals(.25f, doc.scrollProgress)
            db.progress(doc.id, .75f)
        }
        LibraryIndex(app).use { db ->
            val saved = db.read().single()
            assertEquals(.75f, saved.scrollProgress)
            assertEquals(456L, saved.lastOpenedAt)
            db.delete(saved.id)
        }
        LibraryIndex(app).use { assertTrue(it.read().isEmpty()) }
        assertTrue(legacy.isFile)
    }

    @Test fun compareIndexWrites() {
        val docs = List(300) { i ->
            HtmlDocument("doc$i", "文档 $i", "file$i.html", "doc$i/index.html", sourceUri = "content://test/$i",
                fileSizeBytes = 1024L, lastOpenedAt = i.toLong(), addedAt = i.toLong())
        }
        val json = Json { prettyPrint = true; encodeDefaults = true }
        val dest = File(app.filesDir, "baseline.json")
        val temp = File(app.filesDir, "baseline.json.tmp")
        val order = compareByDescending<HtmlDocument> { it.isPinned }.thenByDescending { it.lastOpenedAt }

        // Same growing, sorted list and temporary JSON replacement as decfc5c.
        fun legacy(batch: List<HtmlDocument>) {
            var current = emptyList<HtmlDocument>()
            for (doc in batch) {
                current = (current + doc).sortedWith(order)
                temp.writeText(json.encodeToString(current))
                java.nio.file.Files.move(temp.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            }
        }
        val before = mutableListOf<Long>()
        val after = mutableListOf<Long>()
        repeat(4) { round ->
            app.deleteDatabase("library.db")
            LibraryIndex(app).use { db ->
                db.read() // Open the empty shelf before timing.
                fun old() = measureNanoTime { legacy(docs) }
                fun new() = measureNanoTime { db.save(docs.sortedWith(order)) }
                val oldTime: Long
                val newTime: Long
                if (round % 2 == 0) { oldTime = old(); newTime = new() }
                else { newTime = new(); oldTime = old() }
                if (round > 0) { before += oldTime; after += newTime }
                assertEquals(json.decodeFromString<List<HtmlDocument>>(dest.readText()), db.read().sortedWith(order))
            }
        }
        println("index-benchmark n=300 legacy_ns=$before sqlite_ns=$after median_speedup=" +
            before.sorted()[1].toDouble() / after.sorted()[1])
    }
}
