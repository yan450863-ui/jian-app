# 简应用 | Jian App

简应用是 Android 本地工具箱。下载、文件管理、文件查看和压缩解压随主程序提供；其他功能按需导入。简浏览器可单独安装，也可把支持的下载任务交给简应用。

Jian App is a local toolbox for Android. It includes a downloader, file manager, file viewer, and archive tools. Other features are available as optional modules. Jian Browser can be installed separately and can hand supported downloads off to Jian App.

## 下载 / Downloads

| 项目 / Item | 下载 / Download |
| --- | --- |
| 简应用 1.7.6 / Jian App 1.7.6 | [完整 APK / Full APK](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.6/jian-app-1.7.6.apk) · [发布说明 / Release notes](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.6) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.6/SHA256.txt) |
| 全部 7 个模块 / All 7 modules | [模块整包 / Module bundle ZIP](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/jian-modules-1.5.zip) |
| 简浏览器 2.21 / Jian Browser 2.21 | [ARM64 手机 / Phone APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.21/jian-browser-2.21-arm64.apk) · [x86_64 模拟器 / Emulator APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.21/jian-browser-2.21-x86_64.apk) · [发布说明 / Release notes](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.21) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.21/SHA256.txt) |

### 单独下载模块 / Individual modules

| 模块 / Module | 下载 / Download | 说明 / Details |
| --- | --- | --- |
| 网盘解析 / Cloud Share | [0.2.0 ZIP](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-cloudshare-0.2.0.zip) | 夸克、UC、迅雷、139、123、115；将支持的网页下载交给简下载器 / Hand off supported web downloads from Quark, UC, Xunlei, 139, 123, and 115 |
| 播放器 / Media Player | [0.3.0 ZIP](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-player-0.3.0.zip) | 播放本地音视频 / Play local audio and video |
| 导出安装包 / APK Export | [0.2.0 ZIP](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-apk-0.2.0.zip) | 导出 APK 和 APKS / Export APK and APKS files |
| 视频转 MP4 / Video to MP4 | [0.2.0 ZIP](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-video-0.2.0-arm64.zip) | 离线合并本地 M3U8，ARM64 / Merge local M3U8 media offline, ARM64 |
| 文档编辑 / Document Editor | [0.4.2 ZIP](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-documents-0.4.2.zip) | 本地文档编辑 / Edit local documents |
| B 站下载 / Bilibili Downloader | [0.2.0 ZIP](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-bili-0.2.0-arm64.zip) | 需要联网，ARM64 / Internet required, ARM64 |
| Word 转 PDF / Word to PDF | [0.2.0 ZIP](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-pdf-0.2.0-arm64.zip) | 离线转换 DOC 和 DOCX，ARM64 / Convert DOC and DOCX offline, ARM64 |

## 安装和更新 / Install and update

1. 1.7.6 使用 SugarDot 2.7.0 的发行证书。已装同证书的简应用可直接覆盖，之后可在「设置 → 应用更新」检查新版。原公开签名版和使用旧生态证书的联通包均不能直接覆盖，首次迁移前请导出能备份的文件和设置。见 [1.7.6 安装说明](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.6)。
2. 打开「模块管理器 → 导入 ZIP」。单模块和模块整包均可直接选择，不用解压。导入整包后按需勾选模块，已经安装的同版模块不必重导。
3. 简浏览器需要时单独安装。网盘登录、提取码和权限由各平台网页处理；只允许官方客户端下载的分享暂不能交接。

1. Jian App 1.7.6 uses the SugarDot 2.7.0 release certificate. Install it over an existing build with that certificate, then use **Settings → App updates**. Earlier public builds and integration builds signed with the previous ecosystem key cannot be upgraded in place. Export what you can before migrating. See the [1.7.6 release notes](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.6).
2. Go to **Module Manager (模块管理器) → Import ZIP (导入 ZIP)**. Select an individual module or the bundle without extracting it. With the bundle, select the modules you need. You can skip modules already installed at the same version.
3. Install Jian Browser separately if needed. Cloud services handle sign-in, access codes, and permissions on their own pages. Downloads available only through a provider's official app cannot be handed off.

简浏览器 2.21 沿用 SugarDot 2.7.0 的发行证书，可从同签名 2.19 或 2.20 覆盖升级，也可在「设置 → 关于 → 检查更新」查看新版。2.18 历史公开版和旧证书联调包不能原位升级；首次切换前请保留旧安装、备份能导出的数据。[简浏览器 2.18 历史发行](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.18)

Jian Browser 2.21 uses the SugarDot 2.7.0 release certificate and can upgrade same-signed 2.19 or 2.20 builds in place. Use **Settings → About → Check for updates** to check for a newer release. Older public and integration builds signed with other certificates cannot be upgraded in place. Keep the old installation and back up exportable data before migrating.

[简应用 1.5 版本说明 / Jian App 1.5 release notes](RELEASE_NOTES.md) · [简应用 1.5 校验值 / Jian App 1.5 checksums](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/SHA256.txt)

简浏览器源码和构建说明 / Jian Browser source and build instructions: [experiments/smartcookie-browser](experiments/smartcookie-browser/README.md).

### 简浏览器配套应用 / Jian Browser companion apps

- [SugarDot 正式下载 / SugarDot official download](https://github.com/yan450863-ui/SugarDot/releases/latest) · [发行列表 / Releases](https://github.com/yan450863-ui/SugarDot/releases)：Android AI Agent，支持自选模型、项目文件与任务操作。An Android AI agent for your choice of model, project files, and tasks.
- [简应用发行页 / Jian App releases](https://github.com/yan450863-ui/jian-app/releases?q=app-v)：提供简下载器、文件、文档和可选模块。Includes Jian Downloader, file and document tools, and optional modules.

简浏览器可独立使用，支持从媒体嗅探打开 M3U8 播放器，使用画中画、选择可用清晰度和在可定位点播前后跳 10 秒。多应用联通需要兼容版本、匹配签名和相应授权。SugarDot 可打开独立后台任务标签；未指定网址时创建空白页。读取已有普通标签需要用户选择，受控点击仍需确认。

Jian Browser works independently, with M3U8 playback from media detection, picture-in-picture, quality selection when available, and 10-second skips in seekable on-demand streams. Direct integration requires compatible builds, matching signatures, and user authorization. SugarDot can open a separate background task tab, including a blank tab when no URL is supplied. Reading an existing normal tab requires explicit selection, and controlled clicks still require confirmation.

### 简应用配套应用 / Jian App companion apps

- **SugarDot** 是 Android AI Agent，支持自选模型、项目文件和工具操作。 [正式下载 / Official download](https://github.com/yan450863-ui/SugarDot/releases/latest) · [联通版 3.1.0 / Integrated 3.1.0](https://github.com/yan450863-ui/SugarDot/releases/tag/v3.1.0)
- **简浏览器**使用 Gecko 浏览网页，也能把支持的下载交给简下载器。联通版支持 SugarDot 授权读页和独立后台标签。 [简浏览器 2.19 / Jian Browser 2.19](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.19)

简应用只维护以 SugarDot 2.7.0 发行证书为基准的联通版。历史独立签名版保留在[历史发行页](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.3)。直接后台下载和文档选区交接需要兼容版本、同签名和相应的用户授权。

The current Jian App release uses the SugarDot 2.7.0 release certificate. The previous separately signed build remains in the [release archive](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.3). Direct background downloads and document handoffs require compatible builds, the shared certificate, and the applicable user authorization.

## 简应用 1.7.6 / Jian App 1.7.6

- **简下载器**：下载队列、任务历史、默认下载文件夹，以及用户授权的公开附件后台下载。**Jian Downloader** provides queues, history, a default download folder, and authorized background downloads of public attachments.
- **文件与模块**：文件管理器默认打开 `/storage/emulated/0/`，上下双窗独立浏览，提供后退、前进、新建、切换窗口、上一级，以及普通手机存储内的复制、移动、重命名和删除；同名不覆盖。官方模块可单独下载或导入整包，自制模块接入说明随应用提供。**Files and modules** include a two-pane phone-storage workspace and optional ZIP modules, plus the bundled guide for personal modules.
- **文档**：本地查看、编辑和导出；选中文字可交给同签名 SugarDot，回复由用户决定如何使用。**Documents** support local viewing, editing, exporting, and user-selected text handoff to SugarDot.
- **多应用联通**：设置中的总开关默认关闭。显示 SugarDot、简应用、简浏览器的版本、签名及连接状态；管理实际能力授权和到期时间。公开附件下载仅在用户明确允许完全访问时免逐次确认。**Multi-app connection** is off by default and retains signature, capability-consent, expiry, and revocation checks.

三款应用均可独立使用。直接联通需要兼容接口、SugarDot 2.7 既有发行证书，以及各端开启联通和所需授权。系统受限目录不因开启联通或所有文件访问而自动可读写。The apps work independently; direct integration requires compatible interfaces, the existing SugarDot 2.7 release certificate, enabled connection settings, and applicable user consent. Restricted Android folders remain subject to OS permissions.

## 许可 / License

简系列自有代码（含简播放自有代码）统一采用 [Apache License 2.0](LICENSE)。第三方组件沿用原许可，详见[许可范围](LICENSE_SCOPE.md)。

Code owned by the Jian project, including its own Jian Player code, is licensed under [Apache License 2.0](LICENSE). Third-party components retain their original terms. See the [license scope](LICENSE_SCOPE.md) for details.

[构建 / Build](BUILD.md) · [第三方许可与源码 / Third-party licenses and sources](THIRD_PARTY.md)
