# 静阅 HTML（Android 17 原生 HTML 阅读器）

专为解决安卓浏览器打开本地 HTML 经常“断联、失效、退后台重载丢进度”的痛点设计的轻量原生阅读器，完整适配 **Android 17 (API 37)**。

## 为什么不会再“断联”？

普通浏览器从文件管理器打开本地 HTML 时，系统只发放一次性的临时 `content://` 授权；一旦退后台被系统回收进程，权限失效就会直接断联白屏。

**静阅 HTML 的解决方案：**
1. **自动沙盒镜像 + HTTPS 虚拟域名加载**：无论是点击导入，还是从 MT 管理器/系统文件/QQ/微信直接选择「静阅 HTML」打开，应用都会立刻把 HTML 镜像缓存到私有沙盒目录，并通过 `WebViewAssetLoader` 映射为 `https://appassets.androidplatform.net/library/...` 本地虚拟地址加载——不依赖临时 URI，无需明文 HTTP，切后台、锁屏、重启手机都永不断联。
2. **SAF 持久化文件夹绑定**：可绑定一个常用文件夹（如学习笔记目录），通过 `takePersistableUriPermission` 持久授权，随时点右上角一键同步最新 HTML。
3. **阅读进度防抖记忆 + 自动恢复**：实时记录滚动百分比，开启「启动自动恢复上次阅读」后，即使被系统杀后台，再次打开也会直接回到上次看到的段落。

## Android 17 (API 37) 专项适配

- `compileSdk = 37` / `targetSdk = 37`（最低兼容 Android 8.0 / API 26）
- **大屏 / 折叠屏 / 小窗 / App Bubbles 适配**：不锁定屏幕方向，`resizeableActivity="true"`，并通过 `configChanges` 避免旋转或调整窗口大小时 WebView 重建。
- **预测性返回手势**：启用 `enableOnBackInvokedCallback="true"` 并采用 Compose `BackHandler` 统一调度返回栈。
- **Edge-to-Edge 全面屏沉浸**：采用 `enableEdgeToEdge()` 与 `WindowInsetsControllerCompat` 实现流畅的沉浸阅读切换。
- **零废弃明文流量配置**：全程走 `WebViewAssetLoader` 本地 HTTPS 虚拟域，符合 Android 17 安全默认策略。

## 编译为 APK 的两种方式

### 方式一：GitHub Actions 云端免费编译（推荐，无需本地装 Android Studio）
1. 在 GitHub 新建一个仓库（公开或私有均可），把解压后的全部文件推送上去。
2. 打开仓库的 **Actions** 页面，等待 `Build Android 17 APK` 跑完（约 2 分钟）。
3. 在运行结果底部的 **Artifacts** 中下载 `HtmlReader-Android17-debug-apk`，解压出 `app-debug.apk` 传到手机安装即可。

### 方式二：Android Studio 本地编译
1. 安装最新 Android Studio 并在 SDK Manager 中勾选 **Android 17 (API 37)**。
2. 打开解压后的 `HtmlReader-Android17` 目录，等待 Gradle Sync 自动拉取依赖。
3. 点击菜单 `Build -> Build Bundle(s) / APK(s) -> Build APK(s)` 即可在 `app/build/outputs/apk/debug/` 生成安装包。
