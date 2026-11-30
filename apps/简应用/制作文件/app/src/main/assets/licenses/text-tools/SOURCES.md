# Markdown、扫码与文字识别组件

本应用复用以下开源组件，并自行实现简应用的界面、文件保存、权限与功能衔接。未修改这些上游库的源码。

- CommonMark Java 0.24.0（core / GFM tables / strikethrough），BSD-2-Clause。来源：https://github.com/commonmark/commonmark-java/tree/commonmark-parent-0.24.0 ，从 Maven Central 固定版本解析。
- ZXing core 3.5.3，Apache-2.0。来源：https://github.com/zxing/zxing/tree/zxing-3.5.3 。
- ZXing Android Embedded 4.3.0（JourneyApps），Apache-2.0。来源：https://github.com/journeyapps/zxing-android-embedded/tree/v4.3.0 。使用 BarcodeView，自行处理运行时相机权限；不使用外部扫码服务。
- Tesseract4Android 4.9.0 standard，Apache-2.0。来源：https://github.com/adaptech-cz/Tesseract4Android/tree/4.9.0 。本地 AAR 来自 https://jitpack.io/cz/adaptech/tesseract4android/tesseract4android/4.9.0/tesseract4android-4.9.0.aar 。SHA-256：BCE5D6413A1A5AE3D7240033FBBC851BA3217D0A08D9769400E17A077F42CB2A 。源码快照保存为 third-party/text-tools/Tesseract4Android-4.9.0-source.zip。
- OCR 引擎及随包依赖：Tesseract 5.5.1（Apache-2.0）、Leptonica 1.85.0（BSD 风格）、IJG libjpeg 9f、libpng 1.6.48，完整声明见本目录各许可文件。JPEG 支持包含 Independent JPEG Group 的工作。
- OCR 模型：tesseract-ocr/tessdata_fast，Apache-2.0。chi_sim + eng，固定提交 87416418657359cb625c412a48b6e1d6d41c29bd 。来源：https://github.com/tesseract-ocr/tessdata_fast/tree/87416418657359cb625c412a48b6e1d6d41c29bd 。模型位于 app/src/main/assets/ocr，首次识别复制到应用私有目录，运行时不下载。

所有识别与预览均在本机进行。Markdown 预览会转义原始 HTML、禁用脚本及资源加载；扫码不自动执行内容；文字识别结果需人工核对。应用没有 INTERNET 权限。

上游许可证随安装包位于 assets/licenses/text-tools/。完整项目源码和构建说明在“制作文件”文件夹，原签名材料需要私下保留。

Android 8/9 等旧系统的 Java API 兼容层使用 com.android.tools:desugar_jdk_libs:2.1.4（GPL-2.0 with Classpath Exception），许可见 desugar-LICENSE.txt，上游源码：https://github.com/google/desugar_jdk_libs 。Gradle 启用了 coreLibraryDesugaring。
