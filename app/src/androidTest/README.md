# Android 阅读验收

使用装有 WebView 的测试模拟器。测试通过应用的外部打开入口导入合成样例，并在测试书架上留下这些文档。

在项目根目录生成测试资源并构建 APK。Gradle 会将样例复制到测试 APK 的资产目录。

```powershell
python qa/generate_fixtures.py
gradle :app:assembleDebug :app:assembleDebugAndroidTest
```

在已选择的测试模拟器上安装和运行。

```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -r com.local.htmlreader.test/com.local.htmlreader.AcceptanceInstrumentation
```

可在测试运行命令中加入 `-e group web` 或 `-e group pdf` 单独验收。每组会报告成功或具体的超时控件和断言。
