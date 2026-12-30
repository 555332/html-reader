package com.local.htmlreader.data

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.lang.System.nanoTime

class HtmlImportBenchmark {
    @get:Rule val folder = TemporaryFolder()

    @Test fun compareHtmlMirror() {
        // Host JDK management classes aren't part of the Android compile classpath.
        val meter = Class.forName("java.lang.management.ManagementFactory")
            .getMethod("getThreadMXBean").invoke(null)
        val type = Class.forName("com.sun.management.ThreadMXBean")
        assumeTrue(type.isInstance(meter))
        val counter = type.getMethod("getCurrentThreadAllocatedBytes")
        fun allocatedBytes() = counter.invoke(meter) as Long
        assumeTrue(allocatedBytes() >= 0)
        val source = folder.newFile("sample.html")
        val destination = folder.newFile("index.html")
        val chunk = ByteArray(65536) { 32 }
        source.outputStream().use { stream -> repeat(256) { stream.write(chunk) } }

        // Only the mirror step. The old baseline omits title extraction and hashing.
        fun measure(streaming: Boolean): Pair<Long, Long> {
            val bytes = allocatedBytes()
            val start = nanoTime()
            source.inputStream().use { input ->
                if (streaming) DocumentConverter.save(input, destination, DocumentFormat.HTML)
                else destination.writeBytes(input.readBytes())
            }
            val nanos = nanoTime() - start
            val allocated = allocatedBytes() - bytes
            assertEquals(source.length(), destination.length())
            return allocated to nanos
        }

        for (streaming in listOf(false, true)) measure(streaming)
        val old = mutableListOf<Pair<Long, Long>>()
        val new = mutableListOf<Pair<Long, Long>>()
        repeat(5) {
            if (it % 2 == 0) { old += measure(false); new += measure(true) }
            else { new += measure(true); old += measure(false) }
        }
        for ((name, results) in listOf("legacy" to old, "streaming" to new)) {
            println("html-benchmark $name size=${source.length()} median_bytes=${results.map { it.first }.sorted()[2]}" +
                " median_ns=${results.map { it.second }.sorted()[2]}")
        }
    }
}
