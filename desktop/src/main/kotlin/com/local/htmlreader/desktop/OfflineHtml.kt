package com.local.htmlreader.desktop

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLStreamHandler
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Give WebKit a normal document origin without opening a server or granting file: access.
 * Only the open shelf copy is mapped. The desktop JVM is offline, including redirects.
 */
internal object OfflineHtml {
    private val pages = ConcurrentHashMap<String, File>()

    fun install() {
        // Use the URLConnection loader so every HTTP request goes through this mapping.
        System.setProperty("com.sun.webkit.useHTTP2Loader", "false")
        URL.setURLStreamHandlerFactory { scheme ->
            when (scheme) {
                "http", "https", "ftp" -> object : URLStreamHandler() {
                    override fun getHostAddress(url: URL) = null
                    override fun openConnection(url: URL): HttpURLConnection {
                        val file = pages[url.toExternalForm().substringBefore('#')]
                            ?: throw IOException("静阅只允许访问当前离线文档")
                        return PageConnection(url, file)
                    }
                }
                else -> null
            }
        }
    }

    fun attach(id: String, file: File): String {
        val address = "http://${UUID.nameUUIDFromBytes(id.toByteArray())}.invalid/index.html"
        pages[address] = file
        return address
    }

    fun detach(address: String) {
        pages.remove(address)
    }

    private class PageConnection(url: URL, val file: File) : HttpURLConnection(url) {
        private var stream: InputStream? = null
        private val headers = mapOf(
            "Content-Type" to listOf("text/html"),
            "Content-Length" to listOf(file.length().toString()),
            "Cache-Control" to listOf("no-store"),
            "Content-Security-Policy" to listOf(
                "default-src 'none'; script-src 'unsafe-inline' data: blob:; style-src 'unsafe-inline' data: blob:; " +
                    "img-src data: blob:; font-src data: blob:; media-src data: blob:; base-uri 'none'; form-action 'none'"
            )
        )

        override fun connect() {
            if (requestMethod != "GET") throw IOException("只支持读取文档")
            connected = true
        }
        override fun usingProxy() = false
        override fun getHeaderFields() = headers
        override fun getHeaderField(name: String?) =
            headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.first()
        override fun getResponseCode() = HTTP_OK
        override fun getInputStream(): InputStream {
            connect()
            return stream ?: file.inputStream().buffered(65536).also { stream = it }
        }
        override fun disconnect() {
            stream?.close()
            connected = false
        }
    }
}
