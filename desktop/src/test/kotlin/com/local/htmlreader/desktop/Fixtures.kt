package com.local.htmlreader.desktop

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import java.io.File

internal fun fixtureRoot(): File {
    val explicit = System.getenv("JINGYUE_QA_FIXTURES")?.let(::File)
    val root = explicit ?: File("../qa/build/fixtures")
    if (explicit == null) assumeTrue("Run qa/generate_fixtures.py to enable document fixture tests", root.isDirectory)
    assertTrue("Fixture directory does not exist: $root", root.isDirectory)
    return root
}
