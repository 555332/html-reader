package com.local.htmlreader

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

internal val fixtureTypes = mapOf(
    "sample.html" to "text/html",
    "sample.xhtml" to "application/xhtml+xml",
    "sample.txt" to "text/plain",
    "sample.md" to "text/markdown",
    "sample.pdf" to "application/pdf",
    "sample.epub" to "application/epub+zip",
    "sample.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "sample.xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "sample.pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "scan.pdf" to "application/pdf",
    "large.pdf" to "application/pdf",
    "scroll.html" to "text/html",
    "long.txt" to "text/plain"
)

internal const val fixtureAuthority = "com.local.htmlreader.acceptance"

class AcceptanceFixtures : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri): String? = fixtureTypes[uri.lastPathSegment]

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val name = uri.lastPathSegment ?: throw FileNotFoundException()
        if (mode != "r" || name !in fixtureTypes || uri.pathSegments.size != 1) throw FileNotFoundException(name)
        val app = requireNotNull(context)
        val file = File(app.cacheDir, name)
        synchronized(this) {
            if (!file.isFile) {
                try {
                    when (name) {
                        "scroll.html" -> file.bufferedWriter().use { writer ->
                            writer.appendLine("<meta name=viewport content='width=device-width'><title>Scroll sample</title>")
                            repeat(160) { writer.appendLine("<p>Scroll fixture paragraph ${it + 1}</p>") }
                        }
                        "long.txt" -> file.bufferedWriter().use { writer ->
                            writer.appendLine("Start of the long reading sample")
                            repeat(60_000) { writer.appendLine("长文第 ${it + 1} 行。Long reader line for page testing.") }
                        }
                        else -> app.assets.open("acceptance/$name").use { source ->
                            file.outputStream().use { source.copyTo(it) }
                        }
                    }
                } catch (error: Exception) {
                    file.delete()
                    throw error
                }
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, order: String?
    ): Cursor {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME)
        return MatrixCursor(columns).apply {
            val name = uri.lastPathSegment
            if (name in fixtureTypes) addRow(columns.map { if (it == OpenableColumns.DISPLAY_NAME) name else null })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?) = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = throw UnsupportedOperationException()
}
