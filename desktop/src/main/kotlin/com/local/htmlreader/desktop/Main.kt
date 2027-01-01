package com.local.htmlreader.desktop

import com.local.htmlreader.data.DocumentFormat
import com.local.htmlreader.data.HtmlDocument
import com.local.htmlreader.data.ReadingPosition
import javafx.application.Application
import javafx.application.Platform
import javafx.beans.property.SimpleBooleanProperty
import javafx.collections.FXCollections
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Parent
import javafx.scene.Scene
import javafx.scene.control.Alert
import javafx.scene.control.Button
import javafx.scene.control.ButtonType
import javafx.scene.control.ContextMenu
import javafx.scene.control.Label
import javafx.scene.control.ListCell
import javafx.scene.control.ListView
import javafx.scene.control.MenuButton
import javafx.scene.control.MenuItem
import javafx.scene.control.TextField
import javafx.scene.input.DragEvent
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyCodeCombination
import javafx.scene.input.KeyCombination
import javafx.scene.input.TransferMode
import javafx.scene.layout.BorderPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import javafx.stage.FileChooser
import javafx.stage.Screen
import javafx.stage.Stage
import javafx.stage.StageStyle
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

fun main(args: Array<String>) = Application.launch(JingYue::class.java, *args)

class JingYue : Application() {
    private lateinit var stage: Stage
    private lateinit var scene: Scene
    private val immersive = SimpleBooleanProperty(false)
    private var readingWindow: Stage? = null
    private lateinit var library: DesktopLibrary
    private lateinit var shelf: Parent
    private lateinit var resume: VBox
    private lateinit var list: ListView<HtmlDocument>
    private lateinit var filter: TextField
    private lateinit var feedback: Label
    private lateinit var count: Label
    private lateinit var importButton: Button
    private val documents = FXCollections.observableArrayList<HtmlDocument>()
    private val libraryIo = Executors.newSingleThreadExecutor { Thread(it, "静阅书库") }
    private val documentIo = Executors.newSingleThreadExecutor { Thread(it, "静阅阅读").apply { isDaemon = true } }
    private var reader: ReaderPane? = null
    private var pendingImports = 0
    private var closing = false

    override fun start(primaryStage: Stage) {
        OfflineHtml.install()
        stage = primaryStage
        immersive.addListener { _, _, active -> changeReadingWindow(active) }
        javaClass.getResourceAsStream("/jingyue.png")?.use { stage.icons.add(javafx.scene.image.Image(it)) }
        val directory = System.getProperty("jingyue.home")?.let(::File)
            ?: File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "JingYue/library")
        try {
            library = DesktopLibrary(directory)
        } catch (error: Exception) {
            Alert(Alert.AlertType.ERROR, "无法打开书库：${error.message.orEmpty()}").apply {
                title = "静阅"
                headerText = null
            }.showAndWait()
            Platform.exit()
            return
        }
        shelf = createShelf()
        scene = Scene(shelf, 1060.0, 720.0)
        scene.stylesheets.add(javaClass.getResource("/jingyue.css")!!.toExternalForm())
        scene.addEventFilter(DragEvent.DRAG_OVER) { event ->
            if (event.dragboard.hasFiles()) {
                event.acceptTransferModes(TransferMode.COPY)
                event.consume()
            }
        }
        scene.addEventFilter(DragEvent.DRAG_DROPPED) { event ->
            if (event.dragboard.hasFiles()) {
                importFiles(event.dragboard.files)
                event.isDropCompleted = true
                event.consume()
            }
        }
        scene.accelerators[KeyCodeCombination(KeyCode.O, KeyCombination.SHORTCUT_DOWN)] = Runnable { chooseFiles() }
        scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED) { event ->
            val activeReader = reader
            if (activeReader != null && activeReader.handleKey(event)) event.consume()
        }
        stage.title = "静阅"
        stage.minWidth = 740.0
        stage.minHeight = 520.0
        stage.scene = scene
        stage.show()
        refresh()
        val startupFiles = parameters.raw.map(::File).filter(File::isFile)
        if (startupFiles.isNotEmpty()) importFiles(startupFiles, openAfter = startupFiles.size == 1)
    }

    // Preserve the decorated window's placement and maximized state. Windows
    // composites this owned borderless surface without resizing the taskbar area
    // of the original window or switching into exclusive full-screen mode.
    private fun changeReadingWindow(active: Boolean) {
        if (active) {
            val screen = Screen.getScreensForRectangle(
                stage.x + stage.width / 2, stage.y + stage.height / 2, 1.0, 1.0
            ).firstOrNull() ?: Screen.getPrimary()
            val bounds = screen.bounds
            val overlay = Stage(StageStyle.UNDECORATED).apply {
                initOwner(stage)
                title = stage.title
                isResizable = false
                x = bounds.minX
                y = bounds.minY
                width = bounds.width
                height = bounds.height
                setOnCloseRequest { event ->
                    event.consume()
                    immersive.set(false)
                    stage.close()
                }
            }
            readingWindow = overlay
            stage.scene = null
            overlay.scene = scene
            overlay.show()
            overlay.requestFocus()
        } else {
            val overlay = readingWindow ?: return
            overlay.scene = null
            stage.scene = scene
            overlay.hide()
            readingWindow = null
            stage.requestFocus()
        }
        reader?.fullScreenChanged(active)
    }

    override fun stop() {
        closing = true
        reader?.close()
        documentIo.shutdown()
        libraryIo.shutdown()
    }

    private fun createShelf(): Parent {
        importButton = styledButton("导入文件", "primary") { chooseFiles() }.apply {
            accessibleHelp = "选择一个或多个文件 (Ctrl+O)"
        }
        val logo = javafx.scene.image.ImageView(stage.icons.firstOrNull()).apply {
            fitWidth = 34.0
            fitHeight = 34.0
            isPreserveRatio = true
        }
        val name = Label("静阅").apply { styleClass.add("brand") }
        val top = HBox(11.0, logo, name, spacer(), importButton).apply {
            alignment = Pos.CENTER_LEFT
            styleClass.add("topbar")
        }
        resume = VBox(8.0).apply { styleClass.add("resume") }
        filter = TextField().apply {
            promptText = "搜索书库"
            accessibleText = "搜索书库"
            prefColumnCount = 19
            textProperty().addListener { _, _, _ -> renderList() }
        }
        count = Label().apply { styleClass.add("muted") }
        val heading = Label("我的书库").apply { styleClass.add("section-title") }
        val listingHeader = HBox(12.0, heading, count, spacer(), filter).apply {
            alignment = Pos.CENTER_LEFT
        }
        list = ListView<HtmlDocument>(documents).apply {
            setCellFactory { ShelfCell() }
            fixedCellSize = 66.0
            placeholder = Label("书库为空").apply { styleClass.add("empty") }
            setOnKeyPressed { if (it.code == KeyCode.ENTER) selectionModel.selectedItem?.let(::open) }
            VBox.setVgrow(this, Priority.ALWAYS)
        }
        feedback = Label().apply {
            styleClass.add("muted")
            isWrapText = true
        }
        val content = VBox(20.0, resume, listingHeader, list, feedback).apply {
            styleClass.add("shelf-content")
            maxWidth = 1100.0
        }
        return BorderPane(StackPane(content), top, null, null, null)
    }

    private fun renderShelf(items: List<HtmlDocument>) {
        val recent = items.filter { it.lastOpenedAt != 0L }.maxByOrNull { it.lastOpenedAt }
        val label = Label("继续阅读").apply { styleClass.add("resume-label") }
        val title = Label(recent?.title ?: "打开第一篇文档").apply {
            styleClass.add("resume-title")
            isWrapText = true
            maxWidth = 640.0
        }
        val description = Label(recent?.let { describeProgress(it) } ?: "将文件拖到此窗口，或选择文件导入").apply {
            styleClass.add("resume-meta")
            isWrapText = true
        }
        val action = styledButton(if (recent == null) "选择文件" else "继续阅读", "resume-action") {
            if (recent == null) chooseFiles() else open(recent)
        }
        val details = VBox(5.0, label, title, description)
        HBox.setHgrow(details, Priority.ALWAYS)
        resume.children.setAll(HBox(20.0, details, action).apply { alignment = Pos.CENTER_LEFT })
        allItems = items.sortedWith(compareByDescending<HtmlDocument> { it.isPinned }
            .thenByDescending { maxOf(it.lastOpenedAt, it.addedAt) })
        renderList()
    }

    private var allItems = emptyList<HtmlDocument>()

    private fun renderList() {
        val query = filter.text.trim()
        val items = allItems.filter { it.title.contains(query, true) || it.fileName.contains(query, true) }
        documents.setAll(items)
        count.text = "${items.size} 份"
        list.placeholder = Label(if (query.isEmpty()) "导入后，文档会显示在这里" else "未找到匹配的文档").apply {
            styleClass.add("empty")
        }
    }

    private fun refresh() = runLibrary({ library.list() }, ::renderShelf)

    private fun chooseFiles() {
        if (pendingImports != 0) return
        val extensions = DocumentFormat.entries.flatMap { f -> f.extensions.map { "*.$it" } }
        val chooser = FileChooser().apply {
            title = "导入文档"
            extensionFilters.setAll(
                FileChooser.ExtensionFilter("支持的文档", extensions),
                FileChooser.ExtensionFilter("所有文件", "*.*")
            )
        }
        chooser.showOpenMultipleDialog(readingWindow ?: stage)?.let { importFiles(it) }
    }

    private fun importFiles(files: List<File>, openAfter: Boolean = false) {
        if (files.isEmpty() || closing) return
        pendingImports++
        importButton.isDisable = true
        feedback.text = "正在导入 ${files.size} 个文件…"
        runLibrary({ library.importFiles(files) to library.list() }, { (result, items) ->
            pendingImports--
            importButton.isDisable = pendingImports != 0
            renderShelf(items)
            val message = when {
                result.failed == 0 -> "已导入 ${result.updated.size} 份文档"
                result.failed == files.size -> "导入失败：${result.error ?: "无法读取选中的文件"}"
                else -> "已导入 ${result.updated.size} 份，${result.failed} 份未导入：${result.error.orEmpty()}"
            }
            feedback.text = message
            if (reader != null && result.failed > 0) reader?.showNotice(message)
            if (openAfter && result.failed == 0) {
                result.updated.firstOrNull()?.let(::open)
            }
        }, {
            pendingImports--
            importButton.isDisable = pendingImports != 0
            feedback.text = "导入失败：$it"
        })
    }

    private fun open(document: HtmlDocument) {
        reader?.close()
        runLibrary({ library.open(document.id) }, {})
        val pane = ReaderPane(document, library.file(document), documentIo, immersive, ::showShelf) { position ->
            savePosition(document, position)
        }
        reader = pane
        scene.root = pane
        if (immersive.get()) pane.fullScreenChanged(true)
        stage.title = "${document.title} · 静阅"
        readingWindow?.title = stage.title
    }

    private fun savePosition(document: HtmlDocument, position: ReadingPosition) {
        libraryIo.submit { library.progress(document.id, position) }
    }

    private fun showShelf() {
        reader?.close()
        reader = null
        immersive.set(false)
        scene.root = shelf
        stage.title = "静阅"
        refresh()
    }

    private fun remove(document: HtmlDocument) {
        val alert = Alert(Alert.AlertType.CONFIRMATION, "从书库移除《${document.title}》？", ButtonType.OK, ButtonType.CANCEL)
        alert.title = "移除文档"
        alert.headerText = null
        alert.initOwner(stage)
        if (alert.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            runLibrary({ library.remove(document.id); library.list() }, ::renderShelf)
        }
    }

    private fun pin(document: HtmlDocument) {
        runLibrary({ library.togglePin(document.id); library.list() }, ::renderShelf)
    }

    private fun <T> runLibrary(task: () -> T, success: (T) -> Unit, failed: (String) -> Unit = { feedback.text = it }) {
        libraryIo.submit {
            val result = runCatching(task)
            Platform.runLater {
                if (!closing) result.fold(success) { failed(it.message ?: "无法访问书库") }
            }
        }
    }

    private inner class ShelfCell : ListCell<HtmlDocument>() {
        override fun updateItem(doc: HtmlDocument?, empty: Boolean) {
            super.updateItem(doc, empty)
            text = null
            graphic = null
            contextMenu = null
            setOnMouseClicked(null)
            if (empty || doc == null) return

            val badge = Label(doc.format.label).apply { styleClass.addAll("format-badge", "format-${doc.format.name.lowercase()}") }
            val title = Label(doc.title).apply { styleClass.add("book-title") }
            val pinLabel = Label("置顶").apply { styleClass.add("pin-label") }
            val titleRow = if (doc.isPinned) HBox(8.0, title, pinLabel) else HBox(title)
            titleRow.alignment = Pos.CENTER_LEFT
            titleRow.minWidth = 0.0
            val meta = Label(describeProgress(doc)).apply { styleClass.add("muted") }
            val information = VBox(3.0, titleRow, meta).apply {
                minWidth = 0.0
                alignment = Pos.CENTER_LEFT
                HBox.setHgrow(this, Priority.ALWAYS)
            }
            fun options() = listOf(
                MenuItem(if (doc.isPinned) "取消置顶" else "置顶").apply { setOnAction { pin(doc) } },
                MenuItem("移除文档").apply { setOnAction { remove(doc) } }
            )
            val menu = MenuButton("⋯", null, *options().toTypedArray()).apply {
                styleClass.add("row-menu")
                accessibleText = "${doc.title}的更多操作"
            }
            graphic = HBox(13.0, badge, information, styledButton("打开", "quiet") { open(doc) }, menu).apply {
                alignment = Pos.CENTER_LEFT
                padding = Insets(0.0, 7.0, 0.0, 7.0)
            }
            contextMenu = ContextMenu(*options().toTypedArray())
            setOnMouseClicked { if (it.clickCount == 2 && it.button == javafx.scene.input.MouseButton.PRIMARY) open(doc) }
        }
    }
}

internal fun styledButton(text: String, style: String, action: () -> Unit): Button = Button(text).apply {
    styleClass.add(style)
    setOnAction { action() }
}

internal fun spacer(): Region = Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }

internal fun focusText(node: TextField) {
    node.requestFocus()
    node.selectAll()
}

private fun describeProgress(document: HtmlDocument): String {
    if (document.lastOpenedAt == 0L) return "尚未阅读"
    val position = document.position
    if (position.count > 1) return "${position.page + 1} / ${position.count} ${document.format.sectionUnit}"
    return "已读 ${(position.offset * 100).roundToInt()}%"
}

internal val DocumentFormat.sectionUnit: String
    get() = when (this) {
        DocumentFormat.EPUB -> "章"
        DocumentFormat.XLSX -> "表"
        else -> "页"
    }
