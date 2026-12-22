# 简应用与简浏览器 | Jian App & Jian Browser

简应用是一款 Android 手机工具箱，可以下载资料、在上下双窗里整理文件、查看文档和解压文件，还能按需导入 ZIP 模块。

Jian App is an Android toolbox for downloading files, organizing them in two stacked panes, reading documents, and unpacking archives. Add tools as you need them by importing ZIP modules.

[下载安装包 / Get the APK](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.8.0/jian-app-1.8.0.apk) · [选装模块 / Browse modules](#单独下载模块--individual-modules) · [SugarDot](https://github.com/yan450863-ui/SugarDot) · [简浏览器 / Jian Browser](experiments/smartcookie-browser/README.md)

## 简浏览器 2.42 | Jian Browser

[下载 ARM64 安装包](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.42/jian-browser-2.42-arm64.apk) · [本次更新](RELEASE_NOTES_BROWSER_2.42.md) · [浏览器使用与构建说明](experiments/smartcookie-browser/README.md)

简浏览器是可独立安装的 Android 浏览器，基于 GeckoView，支持广告拦截、网页翻译、分组书签和视频下载。长按网页空白处打开工具箱，选中网址可在新标签页打开。视频嗅探默认关闭，按需开启后可以选择可用画质、试看和下载。

Jian Browser is a standalone GeckoView browser for Android. It includes ad blocking, page translation, bookmark folders and video downloads. Turn on media detection to preview supported streams and choose a resolution.

## 准备一次周末散步 / Plan a weekend walk

| 下载资料 · Download | 整理文件 · Organize | 编辑路线 · Edit |
| --- | --- | --- |
| [![下载器中已完成的路线、清单和站点表](docs/images/jian-app/downloads.png)](docs/images/jian-app/downloads.png) | [![上窗打开周末出行，下窗打开路线收藏](docs/images/jian-app/files.png)](docs/images/jian-app/files.png) | [![Markdown 编辑器中的沿河散步路线和出门清单](docs/images/jian-app/editor.png)](docs/images/jian-app/editor.png) |
| 把链接粘贴到下载器，在「已完成」里找到路线、随身清单和站点表。 | 上窗打开「周末出行」，下窗打开「路线收藏」，把想再走的路线复制到下窗。 | 导入[文档编辑模块](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-documents-0.4.2.zip)，从文档助手打开路线，点「编辑 Markdown」补充沿途站点。 |
| Paste each link into the downloader. Find the route, packing list, and table of stops under **Completed**. | Open the trip folder above your collection of saved walks. Copy a favorite route to the lower pane. | Import the [Document Editor](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-documents-0.4.2.zip), open the route in Document Assistant, and tap **Edit Markdown** to add a stop. |

截图来自简应用 1.7.6 正式版，使用 Android 15 模拟器和虚构行程。点图可放大。

Captured in Jian App 1.7.6 on an Android 15 emulator with a fictional itinerary. Select a screenshot for the full image.

## 下载 / Downloads

| 项目 / Item | 下载 / Download |
| --- | --- |
| 简应用 1.8.0 / Jian App 1.8.0 | [完整 APK / Full APK](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.8.0/jian-app-1.8.0.apk) · [发布说明 / Release notes](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.8.0) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.8.0/SHA256.txt) |
| 全部 7 个模块 / All 7 modules | [模块整包 / Module bundle ZIP](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/jian-modules-1.5.zip) |
| 简浏览器 2.42 / Jian Browser 2.42 | [ARM64 手机 / Phone APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.42/jian-browser-2.42-arm64.apk) · [发布说明 / Release notes](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.42) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.42/SHA256.txt) |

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

1. 1.8.0 使用 SugarDot 2.7.0 的发行证书。已装同证书的简应用可直接覆盖，首页会自动检查 GitHub 并提示新版，也可在「设置 → 应用更新」手动检查或打开 GitHub。原公开签名版和使用旧生态证书的联通包均不能直接覆盖，首次迁移前请导出能备份的文件和设置。见 [1.8.0 安装说明](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.8.0)。
2. 打开「模块管理器 → 导入 ZIP」。单模块和模块整包均可直接选择，不用解压。导入整包后按需勾选模块，已经安装的同版模块不必重导。
3. 简浏览器需要时单独安装。网盘登录、提取码和权限由各平台网页处理；只允许官方客户端下载的分享暂不能交接。

1. Jian App 1.8.0 uses the SugarDot 2.7.0 release certificate. Install it over an existing build with that certificate. The home screen checks GitHub and prompts for new releases. Use **Settings → App updates** to check manually or open GitHub. Earlier public builds and integration builds signed with the previous ecosystem key cannot be upgraded in place. Export what you can before migrating. See the [1.8.0 release notes](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.8.0).
2. Go to **Module Manager (模块管理器) → Import ZIP (导入 ZIP)**. Select an individual module or the bundle without extracting it. With the bundle, select the modules you need. You can skip modules already installed at the same version.
3. Install Jian Browser separately if needed. Cloud services handle sign-in, access codes, and permissions on their own pages. Downloads available only through a provider's official app cannot be handed off.

简浏览器 2.42 沿用 SugarDot 2.7.0 的发行证书，可从同签名 2.19 至 2.41 覆盖升级。普通浏览时每天自动检查 GitHub，发现新版弹窗提示；也可在「设置 → 关于」手动检查或打开 GitHub 更新页。2.18 历史公开版和旧证书联调包不能原位升级；首次切换前请保留旧安装、备份能导出的数据。[简浏览器 2.18 历史发行](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.18)

Jian Browser 2.42 uses the SugarDot 2.7.0 release certificate and can upgrade same-signed 2.19–2.41 builds in place. A daily foreground check prompts for new releases. Use **Settings → About** to check manually or open GitHub updates. Older public and integration builds signed with other certificates cannot be upgraded in place. Keep the old installation and back up exportable data before migrating.

[简应用 1.5 版本说明 / Jian App 1.5 release notes](RELEASE_NOTES.md) · [简应用 1.5 校验值 / Jian App 1.5 checksums](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/SHA256.txt)

简浏览器源码和构建说明 / Jian Browser source and build instructions: [experiments/smartcookie-browser](experiments/smartcookie-browser/README.md).

### 简浏览器配套应用 / Jian Browser companion apps

- [SugarDot 正式下载 / SugarDot official download](https://github.com/yan450863-ui/SugarDot/releases/latest) · [发行列表 / Releases](https://github.com/yan450863-ui/SugarDot/releases)：Android AI Agent，支持自选模型、项目文件与任务操作。An Android AI agent for your choice of model, project files, and tasks.
- [简应用 1.8.0 / Jian App 1.8.0](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.8.0)：提供简下载器、文件、文档和可选模块。Includes Jian Downloader, file and document tools, and optional modules.

简浏览器可独立使用，支持从媒体嗅探打开 M3U8 播放器，使用画中画、选择可用清晰度和在可定位点播前后跳 10 秒。多应用联通需要兼容版本、匹配签名和相应授权。使用 SugarDot 3.1.14 时，可指定专用 AI 空间或通用空间。未指定空间时会先显示选择卡。可以在简浏览器中查看任务并接管网页。读取已有普通标签需要用户选择；后续操作按实际能力授权执行，成功操作延长 5 分钟空闲期限，同站导航可复用标签授权。

Jian Browser works independently, with M3U8 playback from media detection, picture-in-picture, quality selection when available, and 10-second skips in seekable on-demand streams. Direct integration requires compatible builds, matching signatures, and user authorization. With SugarDot 3.1.14, choose the dedicated AI space or the general space for a task. SugarDot asks before opening a page if you have not specified a space. Preview or take over the task in Jian Browser. Reading an existing normal tab requires explicit selection. Subsequent operations follow the granted capabilities; successful operations renew the five-minute idle window, and same-site navigation can retain tab consent.

### 简应用配套应用 / Jian App companion apps

- **SugarDot** 是 Android AI Agent，支持自选模型、项目文件和工具操作。 [正式下载 / Official download](https://github.com/yan450863-ui/SugarDot/releases/latest)
- **简浏览器**使用 Gecko 浏览网页，也能把支持的下载交给简下载器。联通版支持 SugarDot 授权读页和独立后台标签。 [简浏览器 2.42 / Jian Browser 2.42](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.42)

简应用只维护以 SugarDot 2.7.0 发行证书为基准的联通版。历史独立签名版保留在[历史发行页](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.3)。直接后台下载和文档选区交接需要兼容版本、同签名和相应的用户授权。

The current Jian App release uses the SugarDot 2.7.0 release certificate. The previous separately signed build remains in the [release archive](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.3). Direct background downloads and document handoffs require compatible builds, the shared certificate, and the applicable user authorization.

## 简应用 1.8.0 / Jian App 1.8.0

- **模块运行台**：让兼容的 SugarDot 制作离线网页小程序，在「模块管理器 → 模块运行台」打开。支持程序更新、恢复上一版、移除后同 ID 重装保留数据；运行模块无需再次调用模型。**Web Module Library:** install offline web programs from a compatible SugarDot build; update or roll back the program while retaining its local data.
- **自动更新提示**：首页后台检查 GitHub，新版弹窗提供「稍后 / GitHub / 更新」，同一新版一天最多提醒一次；下载和安装由用户确认。**Update prompts:** foreground GitHub checks offer defer, GitHub, and update actions; downloading and installing require user action.

网页模块需要 Android 9+、两端同签名、兼容 schema 2 并开启多应用联通。模块使用 HTML/CSS/JS，本地运行，不支持联网、原生权限或任意 APK；旧计算 JSON 运行器退役。23 项 API35/x86_64 合成调用方与真实 WebView 定向检查通过，真实模型生成和 ARM64 手机待验。Web modules require Android 9+, compatible schema 2 builds, matching certificates, and linking enabled. The offline HTML/CSS/JS runtime does not expose network or native-app permissions. Focused synthetic-caller checks passed; actual model generation and ARM64 phones remain unverified. [版本说明 / Release notes](RELEASE_NOTES_APP_1.8.0.md)

- **外部文件移动**：从其他应用打开文件后，可单独选择原文件授权；目标写入并校验后删除原件。**Move external files:** authorize the original file individually, then remove it only after the destination is verified.
- **直接播放**：系统音视频打开方式选择「简应用·直接播放」，启用播放器模块后直接开始播放。**Direct play:** choose **简应用·直接播放** in Android's audio/video chooser; the optional player module must be enabled.

- **简下载器**：下载队列、任务历史、默认下载文件夹，以及用户授权的公开附件后台下载。**Jian Downloader** provides queues, history, a default download folder, and authorized background downloads of public attachments.
- **文件与模块**：文件管理器默认打开 `/storage/emulated/0/`，上下双窗独立浏览，提供后退、前进、新建、切换窗口、上一级，以及普通手机存储内的复制、移动、重命名和删除；同名不覆盖。官方模块可单独下载或导入整包；自制网页模块见上方运行台。**Files and modules** include a two-pane phone-storage workspace and optional ZIP modules, plus the Web Module Library described above.
- **文档**：本地查看、编辑和导出；选中文字可交给同签名 SugarDot，回复由用户决定如何使用。**Documents** support local viewing, editing, exporting, and user-selected text handoff to SugarDot.
- **多应用联通**：设置中的总开关默认关闭。显示 SugarDot、简应用、简浏览器的版本、签名及连接状态；管理实际能力授权和到期时间。公开附件下载仅在用户明确允许完全访问时免逐次确认。**Multi-app connection** is off by default and retains signature, capability-consent, expiry, and revocation checks.

三款应用均可独立使用。直接联通需要兼容接口、SugarDot 2.7 既有发行证书，以及各端开启联通和所需授权。系统受限目录不因开启联通或所有文件访问而自动可读写。The apps work independently; direct integration requires compatible interfaces, the existing SugarDot 2.7 release certificate, enabled connection settings, and applicable user consent. Restricted Android folders remain subject to OS permissions.

## 许可 / License

简系列自有代码（含简播放自有代码）统一采用 [Apache License 2.0](LICENSE)。第三方组件沿用原许可，详见[许可范围](LICENSE_SCOPE.md)。

Code owned by the Jian project, including its own Jian Player code, is licensed under [Apache License 2.0](LICENSE). Third-party components retain their original terms. See the [license scope](LICENSE_SCOPE.md) for details.

[构建 / Build](BUILD.md) · [第三方许可与源码 / Third-party licenses and sources](THIRD_PARTY.md)


