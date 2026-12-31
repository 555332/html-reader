package com.local.htmlreader.data

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BackupTest {
    @Test fun importsLegacyBackupsWithoutTrustingPathsOrDuplicatingRecords() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val archive = File(app.cacheDir, "v1.zip")
        ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(ZipEntry("jingyue-v1.json"))
            it.write("""[{"id":"x","title":"原文","fileName":"x.md","format":"MARKDOWN",
                "sandboxRelPath":"../../outside","sourceUri":"content://legacy",
                "scrollProgress":0.65,"isPinned":true}]""".toByteArray())
            it.putNextEntry(ZipEntry("books/0.html"))
            it.write("<h1>原文</h1>".toByteArray())
        }
        val repo = DocumentRepository(app)
        repo.loadIndex()
        assertEquals(1, repo.restoreShelf(Uri.fromFile(archive)))
        assertEquals(0, repo.restoreShelf(Uri.fromFile(archive)))
        repo.close()
        val next = DocumentRepository(app)
        next.loadIndex()
        val doc = next.documents.value.single()
        assertEquals("x/index.html", doc.sandboxRelPath)
        assertEquals("<h1>原文</h1>", File(next.libraryRoot, doc.sandboxRelPath).readText())
        assertNull(doc.sourceUri)
        assertTrue(doc.isPinned)
        assertEquals(.65f, doc.position.offset, .001f)
        next.close()
    }
}
