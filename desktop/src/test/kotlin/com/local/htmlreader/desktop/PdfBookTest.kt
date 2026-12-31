package com.local.htmlreader.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.lang.management.ManagementFactory
import kotlin.system.measureNanoTime

class PdfBookTest {
    @Test fun searchesBilingualTextAndRendersImageOnlyPages() {
        val fixtures = fixtureRoot()
        PdfBook(fixtures.resolve("sample.pdf")).use { book ->
            assertEquals(2, book.pageCount)
            assertNotNull(book.find(0, "河边有白鹭"))
            assertNotNull(book.find(0, "white egret"))
            assertNull(book.find(1, "white egret"))
            assertNotNull(book.find(1, "shadows cross the path"))
            assertTrue(hasInk(book.render(0, 700.0)))
        }
        PdfBook(fixtures.resolve("scan.pdf")).use { book ->
            assertEquals(2, book.pageCount)
            assertNull(book.find(0, "white egret"))
            assertTrue(hasInk(book.render(0, 700.0)))
        }
    }

    @Test fun measuresLargePdfFirstPageAndPageJumps() {
        assumeTrue("Set JINGYUE_QA_BENCHMARK=1 to record benchmark samples", System.getenv("JINGYUE_QA_BENCHMARK") == "1")
        val largePdf = fixtureRoot().resolve("large.pdf")
        assertTrue("Generate a large PDF with the default 160 pages before benchmarking", largePdf.length() > 10 * 1024 * 1024)
        val heap = ManagementFactory.getMemoryMXBean()
        println("pdf-benchmark pid=${ProcessHandle.current().pid()} java=${System.getProperty("java.version")} " +
            "os=${System.getProperty("os.name")} arch=${System.getProperty("os.arch")}")
        val openTimes = mutableListOf<Long>()
        val renderTimes = mutableListOf<Long>()
        val jumpTimes = mutableListOf<Long>()
        repeat(6) { sample ->
            val heapBefore = heap.heapMemoryUsage.used
            val startedAt = System.nanoTime()
            PdfBook(largePdf).use { book ->
                val pageCount = book.pageCount
                val openNs = System.nanoTime() - startedAt
                assertTrue(pageCount >= 100)
                val renderNs = measureNanoTime { assertTrue(hasInk(book.render(0, 1200.0))) }
                val heapAfterFirst = heap.heapMemoryUsage.used
                val jumpNs = measureNanoTime {
                    for (page in listOf(pageCount / 2, pageCount - 1, 1)) {
                        assertTrue(book.render(page, 1200.0).width in 1199..1200)
                    }
                }
                assertNotNull(book.find(pageCount - 1, "River survey"))
                if (sample > 0) {
                    openTimes += openNs
                    renderTimes += renderNs
                    jumpTimes += jumpNs
                    println("pdf-benchmark file=${largePdf.name} bytes=${largePdf.length()} pages=$pageCount " +
                        "sample=$sample open_ns=$openNs first_render_ns=$renderNs three_jumps_ns=$jumpNs " +
                        "heap_before_bytes=$heapBefore heap_after_first_bytes=$heapAfterFirst " +
                        "heap_after_jumps_bytes=${heap.heapMemoryUsage.used}")
                }
            }
        }
        println("pdf-benchmark median open_ns=${openTimes.sorted()[2]} first_render_ns=${renderTimes.sorted()[2]} " +
            "three_jumps_ns=${jumpTimes.sorted()[2]}")
    }

    private fun hasInk(page: BufferedImage): Boolean {
        for (y in 0 until page.height step 3) {
            for (x in 0 until page.width step 3) {
                if ((page.getRGB(x, y) and 0xFFFFFF) < 0x666666) return true
            }
        }
        return false
    }
}
