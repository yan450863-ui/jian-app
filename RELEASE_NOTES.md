# 简应用 1.5 · 简浏览器 2.1 | Jian App 1.5 · Jian Browser 2.1

## 简应用 1.5

- 新增可选网盘解析模块，支持夸克、UC、迅雷、139、123、115 的分享页。用户在网页选文件后，支持交接的下载交给简下载器。
- 提供七个签名模块 ZIP，可单独下载，也可下载模块整包并在应用内按需选择。下载器、文件管理、文件查看和压缩解压是内置功能。

## 简浏览器 2.1

- 「菜单 → 工具箱 → 媒体嗅探」可查看并复制普通标签页可识别的媒体链接。无痕页不提供入口，不处理 DRM，不自动合并分片。
- 提供 ARM64 手机包和 x86_64 模拟器包，沿用现有包名和签名。

## English

**Jian App 1.5.** The optional Cloud Share module opens share pages from Quark, UC, Xunlei, 139, 123, and 115. Choose a file on the provider's page and send the download to Jian Downloader when the site supports the handoff. All seven signed module ZIPs are available separately and as one bundle. The downloader, file manager, file viewer, and archive tools are built into the app.

**Jian Browser 2.1.** Open **Menu (菜单) → Toolbox (工具箱) → Media Detection (媒体嗅探)** to view and copy media links detected in regular tabs. It is unavailable in private tabs and does not handle DRM or merge segments. ARM64 phone and x86_64 emulator builds retain their existing package names and signatures.

## 下载和安装 / Downloads and installation

先装简应用 APK，再到「模块管理器 → 导入 ZIP」。模块单包、模块整包均不用解压。简浏览器 APK 可单独安装。

Install the Jian App APK, then choose **Module Manager → Import ZIP**. Import an individual module or the bundle without extracting it. Jian Browser installs separately.

| 附件 / Asset | 文件 / File |
| --- | --- |
| 简应用 / Jian App | `jian-app-1.5.apk` |
| 全部模块 / All modules | `jian-modules-1.5.zip` |
| 网盘解析 / Cloud Share | `module-cloudshare-0.2.0.zip` |
| 播放器 / Media Player | `module-player-0.3.0.zip` |
| 导出安装包 / APK Export | `module-apk-0.2.0.zip` |
| 视频转 MP4 / Video to MP4 | `module-video-0.2.0-arm64.zip` |
| 文档编辑 / Document Editor | `module-documents-0.4.2.zip` |
| B 站下载 / Bilibili Downloader | `module-bili-0.2.0-arm64.zip` |
| Word 转 PDF / Word to PDF | `module-pdf-0.2.0-arm64.zip` |
| 简浏览器 / Jian Browser | `jian-browser-2.1-arm64.apk`, `jian-browser-2.1-x86_64.apk` |
| 文件校验值 / Checksums | `SHA256.txt` |

## 验证与许可 / Testing and license

六家网盘链接识别通过样本检查，真实下载还需要按分享页验证。简浏览器的嗅探结果也会随网页和媒体类型变化。

自有代码统一采用 Apache-2.0。此批已验签成品所附简播放来源说明仍可能显示旧的「不允许商用」声明；现行适用范围见 [LICENSE_SCOPE.md](https://github.com/yan450863-ui/jian-app/blob/v1.5/LICENSE_SCOPE.md)。

Share links from all six providers passed sample checks. Download handoff still needs verification with live shares. Browser detection results vary by page and media type.

Jian-owned code is licensed under Apache-2.0. The signed APK and Player module may still show the old non-commercial note. See [LICENSE_SCOPE.md](https://github.com/yan450863-ui/jian-app/blob/v1.5/LICENSE_SCOPE.md) for the current terms.

[第三方许可与源码 / Third-party licenses and sources](https://github.com/yan450863-ui/jian-app/blob/v1.5/THIRD_PARTY.md)
