# 简应用 1.7.3 / Jian App 1.7.3

- **简下载器**支持独立管理下载队列。简浏览器可交接支持的下载，网盘解析模块可在网页提供可交接请求时把任务交给下载器。
- **文件与模块**。首页文件管理器通过已授权的 Shizuku ADB 打开系统根目录 `/`，提供只读浏览。打开「手机存储与授权目录」可使用原双窗，移动已获访问权限的普通文件。模块管理器可导入官方模块 ZIP，或使用「我的模块」管理自制模块。
- **文档**。导入「文档编辑」模块后可编辑本地文档。与 SugarDot 的选区交接依赖兼容的同签名版本。
- **安装**。本版沿用公开发行签名，公开旧版可直接覆盖安装。也可从「设置 → 应用更新」获取完整 APK。本次在线更新提供完整包，旧版的补丁和模块附件仍可在相应发行页找到。

## 配套应用

- **SugarDot** 是 Android AI Agent，支持自选模型、项目文件和工具操作。 [正式下载](https://github.com/yan450863-ui/SugarDot/releases/latest)
- **简浏览器**提供 Gecko 网页浏览。兼容联动版支持 SugarDot 授权读页和独立后台标签。 [浏览器发行入口](https://github.com/yan450863-ui/jian-app/releases?q=browser-v)

各应用公开包可独立使用。SugarDot 直接在后台调用简下载器，以及三端的联动功能，需要兼容接口和同一套生态签名。联调包与公开包使用不同证书，不能互相覆盖。本次验证覆盖模拟器上的根目录入口、子目录和双窗入口，未做真机三端联调。

## English

- **Jian Downloader** manages download queues. Jian Browser can hand off supported downloads, and the cloud share module can hand off requests offered by supported web pages.
- **Files and modules**. File Manager opens the system root `/` in read-only mode through authorized Shizuku ADB. Use **Phone storage and authorized folders** for the two-pane view and for moving authorized regular files. Import official ZIPs in Module Manager or manage personal modules under **My Modules**.
- **Documents**. Install the Document Editor module to edit local documents. Sending selected text to SugarDot requires compatible builds signed with the same certificate.
- **Installation**. Install the full APK over a previous public release or use **Settings → App updates**. This release supplies the full APK. Earlier patches and module assets remain available on their original releases.

## Companion Apps

- **SugarDot** is an Android AI agent that supports user-selected models, project files, and tool actions. [Official download](https://github.com/yan450863-ui/SugarDot/releases/latest)
- **Jian Browser** uses Gecko. Compatible integration builds support user-authorized page reading and separate background tabs through SugarDot. [Browser releases](https://github.com/yan450863-ui/jian-app/releases?q=browser-v)

Public packages work independently. Direct background calls from SugarDot to Jian Downloader and three-app integration require compatible interfaces and a shared ecosystem signing certificate. Update public and ecosystem builds through their respective channels. The root, subdirectory and two-pane paths were verified on an Android emulator. The three-app integration was not tested on a physical phone for this release.

[完整 APK / Full APK](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.3/jian-app-1.7.3.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.3/SHA256.txt) · [官方模块 / Official modules](https://github.com/yan450863-ui/jian-app/releases/tag/v1.5)
