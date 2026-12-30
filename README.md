# 静阅

Android 本地阅读器，支持 Android 8.0 及以上，目标版本 Android 17（API 37）。通过系统文件选择器导入文档，也可以绑定一个常用文件夹。

## 使用

- 点击「导入文件」可多选。单篇会直接打开，多篇会加入书架。还可以从文件管理器选择「静阅」打开。
- 点击右上角的设置图标绑定或更换文件夹。同步会扫描根目录及其下三层子目录。已知修改时间、大小和名称均未变化时会跳过文件。
- 在书架搜索标题或文件名，按最近阅读、最近导入或标题排序。每篇右侧的菜单可以置顶或移出书架。移除只删除应用内副本和进度，再次同步可能重新导入原文件。
- 阅读时可查找文字、拖动进度、查看目录、切换原色／纸张／夜间模式和调整字号。全屏时点击右下角按钮或使用系统返回键退出。
- 设置中可关闭「启动时继续上次阅读」或开启「阅读时保持屏幕常亮」。

| 格式 | 扩展名 | 阅读方式 |
| --- | --- | --- |
| HTML | .html、.htm、.xhtml | 保留原始文件，通过 WebView 打开。支持文内锚点和 h1 至 h6 标题 |
| 纯文本 | .txt | UTF-8，保留换行和空格，按字面显示 HTML 标记 |
| Markdown | .md、.markdown | UTF-8，使用 CommonMark 渲染标题、列表、链接和代码块。内嵌 HTML 按文字展示 |

Markdown 单篇输入上限为 4 MiB，以控制构建语法树时的内存使用。目录按需生成，最多显示 1,500 个标题。书架存储文档的本地阅读副本，不会复制旁边的图片、样式表等文件。原始 HTML 可以运行脚本并请求网络资源，请只打开可信文件。原文件权限失效后仍能阅读已有副本，需要重新选择原文件才能刷新。

## 存储与升级

新版首次打开书架会在 SQLite 事务中迁移旧版 library_index.json，保留原文档 ID、镜像路径、置顶、阅读进度与时间。旧索引文件不被改写。设置仍保存在 DataStore。文件内容先写入同目录临时文件，成功后原子替换。批量导入只合并一次索引，滚动停顿后按主键写入进度，退出阅读时刷新书架。

## 构建与测试

使用 JDK 17、Gradle 8.13、Android SDK Platform 37 和 Build Tools 35.0.0。在项目根目录运行以下命令。

~~~sh
gradle testDebugUnitTest assembleDebug
~~~

调试安装包位于 app/build/outputs/apk/debug/app-debug.apk。Windows 若因中文路径被 Android Gradle 插件拦截，可以将仓库检出到纯英文路径构建。

[GitHub Actions](https://github.com/555332/html-reader/actions/workflows/build-apk.yml) 中的 codex/reader-library 分支只运行测试并上传调试包。选择绿色成功的运行记录，在 Artifacts 中下载 HtmlReader-Android17-debug-apk。仅 main 和 master 的构建会创建 Release。调试签名可能随构建环境变化，覆盖安装需要相同签名。卸载应用会清除本地书架和阅读进度。
