import com.local.htmlreader.data.HtmlDocument;
import com.local.htmlreader.desktop.JingYue;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Stream;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.PickResult;
import javafx.scene.input.ScrollEvent;
import javafx.scene.input.ZoomEvent;
import javafx.scene.paint.Color;
import javafx.scene.web.WebView;
import javafx.stage.Window;

class WindowsReaderSmoke {
    static volatile Throwable failure;
    static final double PDF_WHEEL_DISTANCE = 64 * 1.65;

    public static void main(String[] args) {
        boolean resume = args[0].equals("resume");
        String[] books = resume ? new String[0] : Stream.of(
            "sample.html", "sample.xhtml", "sample.md", "sample.txt", "sample.epub",
            "sample.docx", "sample.xlsx", "sample.pptx", "sample.pdf", "scan.pdf", "large.pdf",
            "broken.docx", "unsupported.bin"
        ).map(name -> Path.of(args[1], name).toAbsolutePath().toString()).toArray(String[]::new);
        Thread test = new Thread(() -> {
            try {
                Thread.sleep(1000);
                await("11 or 12 imported books", () -> {
                    var list = node(ListView.class, n -> true);
                    return list != null && list.getItems().size() >= 11;
                });
                System.out.println("PASS bookshelf count " + fx(() -> node(ListView.class, n -> true).getItems().size()));
                if (resume) {
                    fx(() -> { click("继续阅读"); return null; });
                    await("restored PDF page and zoom", () -> renderedPdf("141", true));
                    double restoredY = fx(() -> pdfVertical().getValue());
                    double pageStartY = fx(() -> {
                        input("跳转到页码", "140");
                        input("跳转到页码", "141");
                        return pdfVertical().getValue();
                    });
                    if (Math.abs(restoredY - pageStartY - PDF_WHEEL_DISTANCE) > 2) {
                        throw new AssertionError("PDF restart did not restore the saved page offset");
                    }
                    fx(() -> { scrollPdf(-64, false); return null; });
                    System.out.println("PASS restart continued PDF at page 141, saved page offset and 120% zoom");
                } else {
                    verify();
                }
            } catch (Throwable e) {
                failure = e;
                e.printStackTrace();
            } finally {
                Platform.exit();
            }
        }, "Windows acceptance");
        test.setDaemon(true);
        test.start();
        Application.launch(JingYue.class, books);
        if (failure != null) System.exit(1);
    }

    static void verify() throws Exception {
        for (String ext : new String[] {"html", "xhtml", "md", "txt", "epub", "docx", "xlsx", "pptx"}) {
            String filename = "sample." + ext;
            open(filename);
            await(filename + " actual first section", () -> ext.equals("txt") ? body().contains("white egret") && body().contains("白鹭") : body().contains("First section") && body().contains("第一节"));
            if (ext.equals("epub") || ext.equals("xlsx") || ext.equals("pptx")) {
                fx(() -> {
                    click(ext.equals("epub") ? "下一章" : ext.equals("xlsx") ? "下一表" : "下一页");
                    return null;
                });
                await(filename + " actual second section", () -> body().contains("Second section") && body().contains("第二节"));
            }
            if (ext.equals("html")) {
                verifyLongPageClipping();
                fx(() -> { find("搜索当前内容", "white egret"); return null; });
                await("web search selects text", () -> {
                    var web = node(WebView.class, n -> true);
                    return web != null && "white egret".equals(web.getEngine().executeScript("window.getSelection().toString()"));
                });
            }
            System.out.println("PASS WebView " + filename);
            back();
        }
        for (String filename : new String[] {"sample.pdf", "scan.pdf", "large.pdf"}) {
            open(filename);
            await(filename + " rendered bitmap", () -> renderedPdf("1", false));
            if (filename.equals("sample.pdf")) verifyPdfGestures();
            if (filename.equals("scan.pdf")) {
                fx(() -> { find("搜索全文", "Review"); return null; });
                await("scan search status", () -> node(Label.class, l -> l.getText().equals("未找到可搜索文字")) != null);
            }
            if (filename.equals("large.pdf")) {
                await("PDF 160 page count", () -> node(Label.class, l -> l.getText().equals("/ 160")) != null);
                fx(() -> { input("跳转到页码", "140"); return null; });
                await("PDF jump and bitmap", () -> renderedPdf("140", false));
                int initialWidth = fx(WindowsReaderSmoke::visiblePaperWidth);
                fx(() -> { click("+"); return null; });
                await("PDF zoom and wider page", () -> renderedPdf("140", true) && visiblePaperWidth() > initialWidth);
                fx(() -> { find("搜索全文", "River survey 0141"); return null; });
                await("PDF text search and bitmap", () -> renderedPdf("141", true)
                    && node(Label.class, l -> l.getText().startsWith("第 141 页") && l.getText().contains("0141")) != null);
                double pageStartY = fx(() -> pdfVertical().getValue());
                fx(() -> { scrollPdf(-64, false); return null; });
                await("PDF page offset changed without page jump", () -> pdfPageNumber().equals("141")
                    && Math.abs(pdfVertical().getValue() - pageStartY - PDF_WHEEL_DISTANCE) < 1);
                System.out.println("PASS Large PDF 160 pages, jump to 140, 120% zoom, search to 141 and page offset");
            }
            System.out.println("PASS PDF bitmap " + filename);
            if (!filename.equals("large.pdf")) back();
        }
    }

    static void verifyLongPageClipping() throws Exception {
        var engine = fx(() -> node(WebView.class, n -> true).getEngine());
        fx(() -> engine.executeScript("""
            window.longBox = document.createElement('div');
            longBox.style.cssText = 'height:250000px;overflow-x:hidden;border-radius:12px';
            window.card = document.createElement('div');
            card.style.cssText = 'height:80px;overflow:hidden;border-radius:6px';
            longBox.appendChild(card);
            document.body.appendChild(longBox);
            """));
        await("only the tall rounded clip is flattened", () -> Boolean.TRUE.equals(engine.executeScript("""
            getComputedStyle(longBox).borderTopLeftRadius === '0px' &&
            getComputedStyle(longBox).overflowX === 'hidden' &&
            getComputedStyle(card).borderTopLeftRadius === '6px'
            """)));
        fx(() -> engine.executeScript("longBox.style.height = '120px'"));
        await("short quiz card recovers its corners", () -> Boolean.TRUE.equals(engine.executeScript(
            "getComputedStyle(longBox).borderTopLeftRadius === '12px'")));
        fx(() -> engine.executeScript("longBox.remove()"));
        System.out.println("PASS long HTML clipping and short card restoration");
    }

    static void verifyPdfGestures() throws Exception {
        fx(() -> { scrollPdf(-44, false); return null; });
        await("wheel scroll within one PDF page", () -> pdfPageNumber().equals("1")
            && Math.abs(pdfVertical().getValue() - 44 * 1.65) < 1);
        fx(() -> { scrollPdf(13, true); return null; });
        await("Ctrl-wheel fractional zoom", () -> node(Button.class, b -> b.getText().equals("103%")) != null);
        fx(() -> {
            click("103%");
            var canvas = pdfCanvas();
            var center = canvas.localToScene(canvas.getWidth() / 2, canvas.getHeight() / 2);
            canvas.fireEvent(new ZoomEvent(ZoomEvent.ZOOM, center.getX(), center.getY(), 0, 0,
                false, false, false, false, true, false, 1.13, 1.13,
                new PickResult(canvas, center.getX(), center.getY())));
            return null;
        });
        await("pinch fractional zoom", () -> node(Button.class, b -> b.getText().equals("113%")) != null);
        fx(() -> { click("113%"); return null; });
        // Let the animation advance between notches. Queuing them all within
        // one pulse overshoots the text at the top of the second page.
        for (int step = 0; step < 80 && fx(() -> pdfPageNumber().equals("1")); step++) {
            fx(() -> { scrollPdf(-40, false); return null; });
            Thread.sleep(60);
        }
        await("wheel crossed into the next rendered PDF page", () -> renderedPdf("2", false));
        System.out.println("PASS PDF continuous wheel scroll, Ctrl-wheel zoom and pinch zoom");
    }

    static void scrollPdf(double deltaY, boolean controlDown) {
        var canvas = pdfCanvas();
        var center = canvas.localToScene(canvas.getWidth() / 2, canvas.getHeight() / 2);
        canvas.fireEvent(new ScrollEvent(ScrollEvent.SCROLL, center.getX(), center.getY(), 0, 0,
            false, controlDown, false, false, false, false, 0, deltaY, 0, deltaY,
            ScrollEvent.HorizontalTextScrollUnits.NONE, 0, ScrollEvent.VerticalTextScrollUnits.NONE, 0, 0,
            new PickResult(canvas, center.getX(), center.getY())));
    }

    static void open(String name) throws Exception {
        fx(() -> {
            var list = node(ListView.class, n -> true);
            for (int i = 0; i < list.getItems().size(); i++) {
                if (((HtmlDocument) list.getItems().get(i)).getFileName().equals(name)) {
                    list.getSelectionModel().select(i);
                    list.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false));
                    return null;
                }
            }
            throw new AssertionError("Missing book " + name);
        });
    }

    static void back() throws Exception {
        fx(() -> { click("返回书库"); return null; });
    }

    static boolean renderedPdf(String pageNumber, boolean zoomed) {
        var spinner = node(ProgressIndicator.class, n -> true);
        return pdfPageNumber().equals(pageNumber)
            && spinner != null && !spinner.isVisible()
            && pdfCanvas() != null && hasPdfInk()
            && (!zoomed || node(Button.class, b -> b.getText().equals("120%")) != null);
    }

    static String pdfPageNumber() {
        var input = node(TextField.class, n -> "跳转到页码".equals(n.getAccessibleText()));
        return input == null ? "" : input.getText();
    }

    static Canvas pdfCanvas() {
        return node(Canvas.class, canvas -> canvas.getParent().getStyleClass().contains("pdf-scroll"));
    }

    static ScrollBar pdfVertical() {
        return node(ScrollBar.class, bar -> bar.getOrientation() == Orientation.VERTICAL
            && bar.getParent().getStyleClass().contains("pdf-scroll"));
    }

    static WritableImage pdfSnapshot() {
        var params = new SnapshotParameters();
        params.setFill(Color.TRANSPARENT);
        return pdfCanvas().snapshot(params, null);
    }

    static boolean hasPdfInk() {
        var image = pdfSnapshot();
        var pixels = image.getPixelReader();
        int ink = 0;
        for (int y = 3; y < image.getHeight() - 2; y += 3) {
            for (int x = 3; x < image.getWidth() - 2; x += 3) {
                int pixel = pixels.getArgb(x, y);
                if ((pixel >>> 24) > 127 && (pixel & 0xFFFFFF) < 0x666666 && ++ink > 8) return true;
            }
        }
        return false;
    }

    static int visiblePaperWidth() {
        var image = pdfSnapshot();
        var pixels = image.getPixelReader();
        int longest = 0;
        for (int y : new int[] {9, 33, 57}) {
            int opaque = 0;
            for (int x = 0; x < image.getWidth(); x++) {
                if ((pixels.getArgb(x, y) >>> 24) > 127) opaque++;
            }
            longest = Math.max(longest, opaque);
        }
        return longest;
    }

    static String body() {
        var web = node(WebView.class, n -> true);
        if (web == null || web.getEngine().getDocument() == null) return "";
        var bodies = web.getEngine().getDocument().getElementsByTagName("body");
        return bodies.getLength() == 0 ? "" : bodies.item(0).getTextContent();
    }

    static void find(String label, String query) {
        click("查找");
        input(label, query);
    }

    static void input(String label, String value) {
        var input = node(TextField.class, n -> label.equals(n.getAccessibleText()));
        if (input == null) throw new AssertionError("Missing text field " + label);
        input.setText(value);
        input.fireEvent(new ActionEvent());
    }

    static void click(String label) {
        var button = node(Button.class, n -> label.equals(n.getText()));
        if (button == null || button.isDisabled()) throw new AssertionError("Missing or disabled button " + label);
        button.fire();
    }

    static <T extends Node> T node(Class<T> type, Predicate<T> match) {
        return Window.getWindows().stream().filter(Window::isShowing)
            .filter(w -> w.getScene() != null)
            .flatMap(w -> tree(w.getScene().getRoot())).filter(type::isInstance)
            .map(type::cast).filter(match).findFirst().orElse(null);
    }

    static Stream<Node> tree(Node n) {
        if (n instanceof ScrollPane s && s.getContent() != null) {
            return Stream.concat(Stream.of(n), tree(s.getContent()));
        }
        if (n instanceof Parent p) {
            return Stream.concat(Stream.of(n), p.getChildrenUnmodifiable().stream().flatMap(WindowsReaderSmoke::tree));
        }
        return Stream.of(n);
    }

    static void await(String name, Callable<Boolean> check) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < until) {
            if (fx(check)) return;
            Thread.sleep(100);
        }
        System.out.println("labels " + fx(() -> Window.getWindows().stream().filter(Window::isShowing)
            .filter(w -> w.getScene() != null).flatMap(w -> tree(w.getScene().getRoot())).filter(Label.class::isInstance)
            .map(Label.class::cast).map(Label::getText).toList()));
        System.out.println("body " + fx(WindowsReaderSmoke::body));
        throw new AssertionError("Timed out " + name);
    }

    static <T> T fx(Callable<T> body) throws Exception {
        var task = new FutureTask<T>(body);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}
