# 简应用 1.7.4 / Jian App 1.7.4

本版复用 SugarDot 2.7.0 已发行 APK 的证书。简应用可独立使用下载器、文件管理、模块管理和文档工具。使用兼容同签版本时，SugarDot 可在用户授权后把公开附件交给简下载器后台处理，也可通过文档编辑器的选区入口接收用户确认发送的文字。

## 安装与首次迁移 / Installation and migration

- 已装使用 SugarDot 2.7.0 证书的简应用，可直接覆盖安装并保留应用数据。本次提供完整 APK，安装后可用「设置 → 应用更新」。
- 原公开签名版和使用旧生态证书的联通包均不能直接覆盖升级。请先将可导出的文档、下载文件和设置备份到应用外，并确认可读。包名相同，改装需要先卸载旧版。卸载会删除应用私有数据，未验证跨签名完整恢复。无法备份的数据建议继续留在原版。
- 旧的官方模块 ZIP 继续使用原模块签发证书，可从原发行页重新导入。安装、权限授予和后续在线更新仍由 Android 确认。

## 配套应用 / Companion apps

- SugarDot 是支持自选模型、项目文件和工具操作的 Android AI Agent。[正式下载 / Official download](https://github.com/yan450863-ui/SugarDot/releases/latest) · [联通版 3.0.0 / Integrated 3.0.0](https://github.com/yan450863-ui/SugarDot/releases/tag/v3.0.0)
- 简浏览器使用 Gecko 提供网页浏览。兼容同签版可与 SugarDot 联动，支持授权读页和独立后台标签。[简浏览器 2.19 / Jian Browser 2.19](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.19)

## English

Jian App 1.7.4 uses the certificate of the published SugarDot 2.7.0 APK. Its downloader, file tools, modules and document tools work on their own. Compatible builds signed with the same certificate can hand authorized public attachments to Jian Downloader in the background or hand selected document text to SugarDot with user consent.

Install this full APK over a build signed with the SugarDot 2.7.0 certificate to keep your app data. Use **Settings → App updates** for future updates. Android blocks in-place upgrades from both the previous public and previous ecosystem builds. Export and verify any files and settings you can back up before uninstalling the old build. Uninstalling removes private app data, and complete restoration across certificates has not been verified. Existing official module ZIPs can still be imported from their original release.

SugarDot is an Android AI agent with a choice of models, project files and tool actions. Jian Browser uses Gecko, with authorized page reading and separate background tabs available in compatible integrated builds.

本版完成正式构建、签名和更新文件核对。真机上的跨签名迁移和新版三端联动仍待验证。 This release passed build, certificate, and update asset checks. A full three-app test and migration across signing certificates on a physical device are pending.

[完整 APK / Full APK](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.4/jian-app-1.7.4.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.4/SHA256.txt) · [官方模块 / Official modules](https://github.com/yan450863-ui/jian-app/releases/tag/v1.5)
