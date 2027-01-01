# 静阅 2.1

Windows 10/11 x64 和 Android 15 及以上的离线阅读器。两端都将文件复制到私有书架，保留原件。多选导入后合并写入一次索引。点击「继续阅读」回到最近一篇，其他文档可搜索、置顶或移除。移除会删除书架副本和阅读进度。

| 文档 | 阅读方式 |
| --- | --- |
| HTML、XHTML | 完整加载单文件网页，支持内嵌样式、脚本、图片和按文档隔离的网页本地存储。外部资源不随文件导入 |
| TXT、Markdown | UTF-8。支持 Markdown 表格、任务列表、删除线。Markdown 输入上限 4 MiB |
| PDF | 上下连续滚动，按需加载邻页，支持双击缩放、拖动、跳页、查找文字和恢复页码、页内位置与缩放。扫描件无 OCR |
| 无 DRM 的 EPUB | 章节目录、嵌入图片和章节内进度。按书脊顺序阅读，章间导航使用目录 |
| DOCX | 段落、表格和常见内嵌图片 |
| XLSX | 按工作表预览，显示单元格原始值与已缓存的计算结果。日期可能显示为序号 |
| PPTX | 按幻灯片预览内容，文字、表格与图片按顺序重排 |

Office 为只读内容预览，复杂排版、字体、图表、公式重算、动画和宏不在支持范围内。大文本按段读取，跨段的样式可能丢失。压缩文档有解压及单段资源限制，超大章节、加密文档可能无法打开。

## Windows

双击 `JingYue-2.1.4-x64.exe` 安装。首次安装和覆盖升级都会显示安装目录，升级时默认沿用上次路径。要换盘，请先退出静阅并卸载旧版，再选择新目录安装，避免旧程序残留。书架和进度保存在 `%LOCALAPPDATA%\JingYue\library`，卸载程序会保留这些数据。

安装包内含 Java 运行时，尚无 Authenticode 代码签名。安装标识固定为 `{9F2FB22D-AD0B-4F02-B9D4-482B27EB0E7E}`。支持拖入文件和 Ctrl+O 多选。阅读时点「全屏」或按 F11 隐藏窗口和静阅工具栏，保留网页自己的控件。按 Esc、F11 或将鼠标移到屏幕顶部中央点击「退出全屏」即可返回窗口。Ctrl+F 查找，Ctrl+G 跳到 PDF 指定页，Ctrl+滚轮缩放，Ctrl+L 返回书架。

## Android 升级

包名 `com.local.htmlreader`，versionCode 4。相同签名的旧安装覆盖升级时，程序在 SQLite 事务中迁移旧版 JSON 或 SQLite v1 书架，保留文档、置顶、时间和进度。

PDF 单指滑动翻阅，双指捏合缩放，点底部百分比恢复适宽。HTML 讲义如有自带配色，建议在「阅读外观」选择「原色」。从 2.0 升级后，已导入的 HTML 直接用原始副本打开，旧的分页进度折算成全文百分比，位置可能稍有偏差。浏览器中的答题记录不会自动同步到静阅。

**从公开的 v1.1.13 升级前先备份。** 该版使用一次性调试证书（SHA-256 为 `c41f912de7c03624b51b0c5878379bfb71829acbc02260855487cf834e22e648`），无法直接覆盖。2.0 的发行证书 SHA-256 为 `b409906babad6dde8c6a0fbb319c8932f40c3fff85eec61e347cc7d5d3fb48db`。

1. 保留旧应用和原始文件。若需保留旧书架，可在可信电脑上安装 Python 3 和 Android Platform Tools，手机开启 USB 调试，仅授权该电脑。关闭旧版后，在仓库根目录运行 `python tools/export_legacy.py`。该工具仅适用于允许 adb run-as 的旧调试版。
2. 确认工具已校验全部文档，另存备份并检查 ZIP 内的书籍和索引。若导出失败或数量有误，请保留旧应用。备份含有可读文档，请妥善保管。
3. 确认备份和原件完好后，将 `jingyue-backup.zip` 复制到手机的下载目录。卸载旧版会清除应用内全部数据。安装新 APK 后，打开「书架设置 → 恢复旧版书架」选择备份。文件夹授权和设置需要重新配置，旧副本不能直接刷新。用完可关闭 USB 调试。
4. 若无需保留进度，可在确认原件齐全后卸载旧版、安装新版并重新导入。

## 构建与测试

参考[构建、样例和性能记录](qa/README.md)及[模拟器验收](app/src/androidTest/README.md)。共享导入与预览在 `shared/`，Android 使用 Compose、WebView 和 PdfRenderer，Windows 使用 JavaFX、PDFBox 与 Inno Setup。

发行工作流从仓库 Secrets 读取 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS` 和 `ANDROID_KEY_PASSWORD`，校验仓库变量 `ANDROID_CERT_SHA256`。维护者可用 `tools/android-signing.ps1 -Action Fingerprint` 检查已备份的本机发行身份。请保留原密钥并做好独立加密备份，切勿重新生成覆盖。
