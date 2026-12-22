package com.local.htmlreader

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.local.htmlreader.ui.BookshelfScreen
import com.local.htmlreader.ui.MainViewModel
import com.local.htmlreader.ui.ReaderScreen
import com.local.htmlreader.ui.theme.HtmlReaderTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val openHtmlLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importAndOpen(uri)
        }
    }

    private val openFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.bindFolder(treeUri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        handleIncomingIntent(intent)

        setContent {
            HtmlReaderTheme {
                val documents by viewModel.documents.collectAsState()
                val settings by viewModel.settings.collectAsState()
                val activeDocId by viewModel.activeDocId.collectAsState()
                val tocItems by viewModel.tocItems.collectAsState()
                val statusMessage by viewModel.statusMessage.collectAsState()
                val isSyncing by viewModel.isSyncing.collectAsState()

                LaunchedEffect(settings.keepScreenOn, activeDocId) {
                    if (settings.keepScreenOn && activeDocId != null) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }

                val activeDoc = documents.firstOrNull { it.id == activeDocId }

                if (activeDoc != null) {
                    ReaderScreen(
                        document = activeDoc,
                        libraryRoot = viewModel.repository.getLibraryRoot(),
                        readerSettings = settings,
                        tocItems = tocItems,
                        statusMessage = statusMessage,
                        onClearStatus = viewModel::clearStatusMessage,
                        onBack = viewModel::closeReader,
                        onProgressChanged = { ratio -> viewModel.updateProgress(activeDoc.id, ratio) },
                        onTocExtracted = viewModel::updateToc,
                        onThemeModeChange = viewModel::setThemeMode,
                        onTextZoomChange = viewModel::setTextZoom,
                        onRefreshFromSource = { onDone -> viewModel.refreshActiveDocument(activeDoc.id, onDone) },
                        onImmersiveChanged = { immersive -> setImmersiveMode(immersive) }
                    )
                } else {
                    BookshelfScreen(
                        documents = documents,
                        settings = settings,
                        isSyncing = isSyncing,
                        statusMessage = statusMessage,
                        onClearStatus = viewModel::clearStatusMessage,
                        onOpenDoc = viewModel::openDocument,
                        onImportFileClick = {
                            openHtmlLauncher.launch(arrayOf("text/html", "application/xhtml+xml", "*/*"))
                        },
                        onBindFolderClick = {
                            openFolderLauncher.launch(null)
                        },
                        onSyncFolderClick = viewModel::syncBoundFolder,
                        onTogglePin = viewModel::togglePin,
                        onDeleteDoc = viewModel::deleteDocument,
                        onSetAutoResume = viewModel::setAutoResume,
                        onSetKeepScreenOn = viewModel::setKeepScreenOn
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                viewModel.importAndOpen(uri)
            }
        }
    }

    private fun setImmersiveMode(enabled: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (enabled) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
