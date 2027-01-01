package com.local.htmlreader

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
    "interactive-large.html" to "text/html",
    "interactive-companion.html" to "text/html",
    "long.txt" to "text/plain"
)

internal const val fixtureAuthority = "com.local.htmlreader.acceptance"
