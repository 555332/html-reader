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
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.web.WebView;
import javafx.stage.Window;

class WindowsReaderSmoke {
    static volatile Throwable failure;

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
                    System.out.println("PASS restart continued PDF at page 141 and 120% zoom");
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
            if (filename.equals("scan.pdf")) {
                fx(() -> { find("搜索全文", "Review"); return null; });
                await("scan search status", () -> node(Label.class, l -> l.getText().equals("未找到可搜索文字")) != null);
            }
            if (filename.equals("large.pdf")) {
                await("PDF 160 page count", () -> node(Label.class, l -> l.getText().equals("/ 160")) != null);
                fx(() -> { input("跳转到页码", "140"); return null; });
                await("PDF jump and bitmap", () -> renderedPdf("140", false));
                double initialWidth = fx(() -> node(ImageView.class, n -> n.getImage() != null).getImage().getWidth());
                fx(() -> { click("+"); return null; });
                await("PDF zoom and larger bitmap", () -> renderedPdf("140", true)
                    && node(ImageView.class, n -> n.getImage() != null).getImage().getWidth() > initialWidth);
                fx(() -> { find("搜索全文", "River survey 0141"); return null; });
                await("PDF text search and bitmap", () -> renderedPdf("141", true)
                    && node(Label.class, l -> l.getText().startsWith("第 141 页") && l.getText().contains("0141")) != null);
                System.out.println("PASS Large PDF 160 pages, jump to 140, 120% larger bitmap, search to 141");
            }
            System.out.println("PASS PDF bitmap " + filename);
            if (!filename.equals("large.pdf")) back();
        }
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
        var input = node(TextField.class, n -> "跳转到页码".equals(n.getAccessibleText()));
        var spinner = node(ProgressIndicator.class, n -> true);
        var image = node(ImageView.class, n -> n.getImage() != null);
        return input != null && input.getText().equals(pageNumber)
            && spinner != null && !spinner.isVisible()
            && image != null && image.getImage().getWidth() >= 400
            && (!zoomed || node(Button.class, b -> b.getText().equals("120%")) != null);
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
