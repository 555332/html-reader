# 静阅 2.0 系列验收

## 生成样例

使用 Python 3.12，在仓库根目录执行。

```powershell
python -m pip install -r qa/requirements.txt
python qa/generate_fixtures.py
$env:JINGYUE_QA_FIXTURES = (Resolve-Path qa/build/fixtures).Path
```

默认输出 `qa/build/fixtures/` 和一份记录字节数、SHA-256 及大 PDF 页数的 `manifest.json`。可用 `--output` 指定目录，用 `--large-pages 0` 跳过生成大 PDF。样例内容均由脚本生成。

| 样例 | 验收内容 |
| --- | --- |
| `sample.html`、`sample.xhtml`、`sample.txt`、`sample.md` | 中英文内容、文内锚点、纯文本标记转义、Markdown 表格和任务列表 |
| `sample.epub` | 两个章节、目录、章间链接及本地图片 |
| `sample.docx`、`sample.xlsx`、`sample.pptx` | 段落与表格、两个工作表和公式缓存、两张幻灯片 |
| `sample.pdf` | 两页中英文可搜索文字 |
| `scan.pdf` | 两页纯图像扫描件，可见文字仅存于图像 |
| `large.pdf` | 160 页独立图表和可搜索观测数据，30,287,847 字节 |
| `broken.*`、`invalid-utf8.txt`、`unsupported.bin` | 残缺 PDF、无文档数据的 ZIP 容器、非法 UTF-8 和未知格式 |

## 构建与候选安装包

使用 Gradle 8.13 和 JDK 17。Android 需要 SDK Platform 37 和 Build Tools 35.0.0。Windows 安装器需要 x64 Windows 和 Inno Setup 6.3 或更新版本。Windows 的 Gradle 测试使用纯英文路径下的 checkout。

```powershell
gradle :app:testDebugUnitTest :app:assembleDebug
gradle :desktop:test :desktop:installDist
./desktop/package.ps1 -Jdk $env:JAVA_HOME -InnoSetup 'C:\Program Files (x86)\Inno Setup 6\ISCC.exe'
./qa/verify_windows_installer.ps1 ./build/dist/JingYue-2.0.1-x64.exe
```

APK 校验使用 `apksigner` 和 `aapt`，要求签名证书 SHA-256 与预先确认的公有指纹一致，并核对包名 `com.local.htmlreader`、`versionCode=3` 和 `versionName=2.0.0`。Windows 校验读取安装器的 PE 头及产品版本。两条命令分别在安装包旁写入 `.sha256` 文件。

```powershell
python qa/verify_apk.py ./build/dist/JingYue-2.0.0-android.apk --build-tools "$env:ANDROID_HOME/build-tools/35.0.0" --cert-sha256 $env:ANDROID_CERT_SHA256
```

GitHub Actions 的 `JingYue builds` 在 PR 和指定分支的 push 上运行两端测试和构建。在默认分支手工触发后，两端测试成功才生成候选安装包。Android 使用 Secrets `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`，以及仓库变量 `ANDROID_CERT_SHA256`。Windows 候选安装器目前不包含 Authenticode 签名。候选包保留在该次运行的 Artifacts 内，由维护者验收并发布。

推送 `codex/**` 分支会额外启动 Android 15（API 35）模拟器验收，2.0 发行分支还使用 Android 16（API 36）验证签名一致的旧版升级。运行使用完整样例，检查 `webReaders`、`pdfReaders` 及 instrumentation 返回码。`android-emulator-acceptance` artifact 保存安装日志、instrumentation 输出、logcat 和失败时的截图。

## 性能测量

生成完整样例后，启用基准并运行测试。Gradle 将样本及中值写进 `app/build/test-results/testDebugUnitTest/` 和 `desktop/build/test-results/test/` 的 JUnit XML。

```powershell
$env:JINGYUE_QA_BENCHMARK = '1'
gradle :app:testDebugUnitTest --tests '*PreviewBenchmark' --rerun
gradle :desktop:test --tests '*PdfBookTest' --rerun
```

每个项目预热一次，记录随后五次操作。Windows PDF 测量使用实际 `PdfBook` 渲染宽度 1,200 像素的页面，顺序测量打开、渲染首屏页和三次跳页。Android 预览测量测试 JVM 中的共享解析器打开副本和生成首段 HTML 的耗时。内存为指定采样点的 JVM 已使用堆，包含尚待回收的对象。

2026-12-31，Windows 11 x64，Intel Core i7-14650HX，Gradle 8.13，JetBrains Runtime 21.0.6。纯英文路径下的 Windows 测试 5 项通过，Android `PreviewBenchmark` 3 项通过。

| 测试进程 | 样例 | 打开中值 | 首段或首页中值 | 最高采样堆占用 |
| --- | --- | ---: | ---: | ---: |
| Windows Gradle 测试 JVM | 160 页 PDF | 3.68 ms | 28.34 ms | 188.55 MiB |
| Android Gradle 单元测试 JVM | HTML、XHTML、TXT、MD | 0.05–0.06 ms | 0.32–0.60 ms | 31.78 MiB（Android 全格式） |
| Android Gradle 单元测试 JVM | EPUB、DOCX、XLSX、PPTX | 0.14–0.81 ms | 0.71–2.58 ms | 同上 |

Windows PDF 三次跳页的总耗时中值为 57.83 ms。Windows 数据涵盖 PDFBox 打开和栅格化，Android 数据涵盖宿主 JVM 中的共享文档解析。表中的内存是已使用的 Java 堆，界面呈现、安卓设备渲染和操作系统工作集另行测量。
