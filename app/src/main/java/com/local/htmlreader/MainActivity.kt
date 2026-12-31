package com.local.htmlreader

import android.content.ContentResolver
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.local.htmlreader.ui.*
import com.local.htmlreader.ui.theme.HtmlReaderTheme

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()
    private val openFiles = registerForActivityResult(OpenMultipleDocuments()) { model.importFiles(it) }
    private val backup = registerForActivityResult(OpenDocument()) { uri -> uri?.let(model::restoreShelf) }
    private val openFolder = registerForActivityResult(OpenDocumentTree()) { uri -> uri?.let(model::syncFolder) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            val docs by model.documents.collectAsState()
            val settings by model.settings.collectAsState()
            val id by model.activeDocId.collectAsState()
            val busy by model.isSyncing.collectAsState()
            val ready by model.initialized.collectAsState()
            val message by model.statusMessage.collectAsState()
            val snackbar = remember { SnackbarHostState() }
            val holder = rememberSaveableStateHolder()
            val current = remember(docs, id) { id?.let { docs.find { doc -> doc.id == id } } }

            LaunchedEffect(settings.keepScreenOn, current != null) {
                val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                if (settings.keepScreenOn && current != null) window.addFlags(flag)
                else window.clearFlags(flag)
            }
            LaunchedEffect(message) {
                message?.let {
                    snackbar.showSnackbar(it)
                    model.clearStatusMessage()
                }
            }

            HtmlReaderTheme {
                Surface(Modifier.fillMaxSize()) {
                    when {
                        !ready -> Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        current != null -> key(current.id) {
                            ReaderScreen(current, settings, busy, snackbar, model, ::setReaderFullscreen)
                        }
                        else -> holder.SaveableStateProvider("shelf") {
                            BookshelfScreen(
                                docs, settings, busy, snackbar,
                                onOpen = model::openDocument,
                                onImport = { openFiles.launch(documentMimeTypes) },
                                onBind = { openFolder.launch(null) },
                                onRestore = { backup.launch(arrayOf("*/*")) },
                                onSync = { model.syncFolder() },
                                onPin = model::togglePin,
                                onDelete = model::deleteDocument,
                                onResume = model::setAutoResume,
                                onKeepOn = model::setKeepScreenOn
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        if (uri.scheme == ContentResolver.SCHEME_CONTENT || uri.scheme == ContentResolver.SCHEME_FILE) {
            model.importFiles(listOf(uri))
        }
    }

    private fun setReaderFullscreen(enabled: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (enabled) controller.hide(WindowInsetsCompat.Type.systemBars())
        else controller.show(WindowInsetsCompat.Type.systemBars())
    }

    private companion object {
        val documentMimeTypes = arrayOf(
            "text/*",
            "application/xhtml+xml",
            "application/pdf",
            "application/epub+zip",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/octet-stream"
        )
    }
}
