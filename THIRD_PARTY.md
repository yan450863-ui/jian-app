# 第三方许可与源码 / Third-party licenses and sources

此页对应简应用 1.5、简浏览器 2.15 和 1.5 模块整包。主项目的自有代码使用 Apache-2.0。第三方代码、字体和素材适用各自的许可，公告也保留在分发包内或相应源码目录中。

This page covers Jian App 1.5, Jian Browser 2.15, and the 1.5 module bundle. Jian-owned code uses Apache-2.0. Third-party code, fonts, and assets retain their own terms and notices in the distributions or their corresponding source directories.

| 组件 / Component | 许可与对应源码 / License and corresponding source |
| --- | --- |
| SmartCookieWeb Preview | MPL-2.0；本仓库 `experiments/smartcookie-browser/` 提供修改后的应用源码及原许可。 / Modified application source and upstream license are in `experiments/smartcookie-browser/`. [Upstream revision](https://github.com/CookieJarApps/SmartCookieWeb-Preview/tree/0da126c0dff9b39dc82704f3a6ee1477fe9fdd8b) |
| GeckoView & Android Components | 浏览器包内 `omni.ja` 的构建信息指向 [Firefox 源码版本 / source revision](https://github.com/mozilla-firefox/firefox/tree/9c70d5d48c866afc2e581d6b7ff6de98a1371d99)；引擎公告可在 `about:license` 中查看。Android Components 161.0 的 JAR 和对应源 JAR 可从 [Mozilla Maven](https://maven.mozilla.org/maven2/org/mozilla/components/) 获取。 / Gecko notices are available at `about:license`; Android Components artifacts and source JARs are available from Mozilla Maven. |
| Readability | 离线阅读使用 Android Components 161.0 随附的 0.4.2 副本，按 Apache-2.0 保留原版权和声明。 / Offline reading uses the Apache-2.0 copy of 0.4.2 bundled with Android Components 161.0. [随附源码 / Bundled source](experiments/smartcookie-browser/app/src/main/assets/extensions/jian-offline/readability.js) · [许可全文 / License](experiments/smartcookie-browser/LICENSE-APACHE-2.0.txt). |
| FFmpegKit / FFmpeg | 视频与 B 站包使用 LGPL-3.0 min 构建。 / The Video and Bilibili modules use the LGPL-3.0 min build. Exact published Java sources, retained build-source snapshot, FFmpeg 6.1.4 source, terms and build instructions are under `apps/简应用/制作文件/third-party/ffmpeg/`. The snapshot has not been shown to reproduce the published AAR byte for byte. |
| LibreOffice | Word 转 PDF 包使用 LibreOffice 26.2.6.3。 / The Word-to-PDF module uses LibreOffice 26.2.6.3. [Upstream source](https://github.com/LibreOffice/core/tree/libreoffice-26.2.6.3) · [ARM64 build source](https://f-droid.org/repo/org.documentfoundation.libreoffice_131_src.tar.gz). The modified Java wrapper is in `apps/简应用/制作文件/module-pdf/src/main/java/org/libreoffice/kit/`. |
| MarkText / Muya | MIT；文档模块包含 Muya 和字体的公告。 / The document module carries Muya and font notices. Retained editor sources and project adapter are in `apps/简应用/制作文件/third-party/marktext-android/` and `apps/简应用/制作文件/frontend/documents/`. |
| Lucide / Feather, RAR and other libraries | 详见 [许可范围 / License scope](LICENSE_SCOPE.md)。junrar 的 UnRAR 条款不等同于 Apache-2.0；不得用它重建 RAR 压缩算法。 / The UnRAR terms on junrar prohibit using it to recreate the RAR compression algorithm. |

**替换 FFmpeg / Replacing FFmpeg.** 原生库按资源包分发；宿主使用项目工具调整过加载入口的 Java 绑定。用修改后的 AAR 替换本地 AAR，运行 `apps/简应用/制作文件/tools/prepare-data-bindings.py` 重新生成加载绑定，再用自己的签名构建应用和相应资源包。自己的签名可用于单独安装的构建。 / The native libraries ship in resource packs. The app uses Java bindings with a loader adjustment made by the project tool. Replace the local AAR with your modified build, rerun `apps/简应用/制作文件/tools/prepare-data-bindings.py`, then build the app and corresponding resource packs with your own signing key. Your key is for a separately installed build.
