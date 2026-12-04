# 简应用 1.7.6 | Jian App 1.7.6

Android 8.0+ · versionCode 41 · 2026-12-04

## 本版变化 / Changes

- 文件管理器进入即打开手机内部存储 `/storage/emulated/0/`，上下两窗独立浏览。顶部显示活动路径、文件夹/文件计数和存储空间；底部提供后退、前进、新建、切换窗口和上一级。隐藏文件及修改时间继续显示。
- 普通手机存储支持文件及文件夹复制、移动、删除、重命名和新建，可复制或移动到另一窗口。同名不覆盖；复制回读校验，移动成功后原位置不留另一份。文件操作后刷新受影响窗口。受限目录保留「在系统文件夹打开」，不绕过 Android 权限。
- 新增「设置 → 多应用联通」，开关默认关闭。统一显示 SugarDot、简应用和简浏览器的安装版本、签名及实际连接状态，提供检查连接、能力授权期限与撤销入口。关闭拒绝新操作，保留已受理任务和历史；只读查询仍校验原调用身份及有效授权。
- 有效能力授权复用，不重复授权或自动续期。普通模式保留逐次动作确认；只有用户明确授予同签 SugarDot 公开附件下载的完全访问，才可在本次授权期内免逐次确认。不扩大到其它工具或文件权限。

- The file manager opens primary phone storage in independent upper/lower panes, with navigation history, creation, pane switching, parent navigation, counts, and storage information.
- Phone-storage files and folders support copying, moving, renaming, deletion, and creation. Copies are read back and verified; name conflicts are rejected. Android-restricted directories remain restricted.
- **Multi-app connection** is off by default. Settings show installed versions, signature matches, connection status, consent expiry, and revocation. Disabling new calls keeps accepted tasks and history.
- Existing valid consent is reused without renewal. Per-action confirmation remains the default. Explicit full access applies only to the same-signed SugarDot public-attachment download capability for its existing authorization period.

## 已有能力 / Included capabilities

简下载器提供队列、持久任务与历史、默认下载文件夹和授权的公开附件后台下载。文件查看、文件管理、压缩解压随宿主提供；文档编辑和其它可选功能通过模块管理器导入 ZIP。选中文字可交给 SugarDot，用户预览答复后决定如何使用。模块制作说明和自制模块入口继续保留。

Jian Downloader includes queues, persistent tasks and history, a default folder, and authorized public-attachment downloads. File viewing, management, and archives are built in; document editing and other optional features use module ZIPs. Selected text can be handed to SugarDot, with the reply left for the user to review. The personal-module interface and bundled authoring guide remain available.

## 下载 / Download

- [简应用 1.7.6 APK / Full APK](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.6/jian-app-1.7.6.apk)
- [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.6/SHA256.txt)
- [全部七模块整包 / All seven modules](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/jian-modules-1.5.zip)；可直接导入，无需解压。Individual module downloads remain in the repository README.

APK: **14,296,324 bytes**. SHA-256: `9e0cbd48d9bc10ee6ed8fd57c166d7383fb0b219899c2c5d4b2bb7d8fc1b0223`.

## 签名与升级 / Signature and upgrade

继续复用 **SugarDot 2.7.0 已发布 APK 的既有证书**，与简应用1.7.4/1.7.5同签，未生成或更换密钥。同证书简应用可覆盖安装；不同证书的历史公开包及旧生态候选不能直接覆盖。首次跨证书切换前备份能导出的文件和设置；不会自动卸载、清除数据或关闭签名校验。本版只提供完整 APK，无增量补丁。

This release reuses the existing SugarDot 2.7.0 release certificate, matching Jian App 1.7.4/1.7.5. No new key was created. Builds signed with older, different certificates cannot be upgraded in place. Back up exportable data before migration. This release provides the full APK only, with no delta patch.

## 配套应用 / Companion apps

- [SugarDot 3.1.0](https://github.com/yan450863-ui/SugarDot/releases/tag/v3.1.0) · [正式下载 / Official releases](https://github.com/yan450863-ui/SugarDot/releases/latest)：Android AI Agent，支持自选模型、项目文件和工具操作。An Android AI agent for your choice of model, project files, and tool operations.
- [简浏览器 / Jian Browser releases](https://github.com/yan450863-ui/jian-app/releases?q=browser-v)：Gecko 网页浏览，可将支持的下载交给简下载器；兼容联通版支持 SugarDot 授权读页和独立后台标签。Gecko browsing, supported download handoffs, authorized page reading, and separate background task tabs in compatible releases.

公开包可独立使用。直接后台联动需要兼容接口、同签名、各端开启联通及相应授权。旧配套版本没有状态接口时会提示更新，不会把「已安装」当作「已授权」。The apps work independently. Direct integration requires compatible interfaces, matching signatures, enabled connection settings, and applicable consent.

## 验证范围 / Validation scope

离线release构建及release lint通过，发行签名和摘要已核对；22项文件操作JVM完整性/边界检查通过。隔离MuMu API35、360dp竖屏通过同签1.7.5→1.7.6升级及标记文件保留、/0上下双窗、目录复制SHA-256校验、重命名、移动后来源消失、递归删除、新建文件夹/空文件、后退/前进/上级。设置默认关闭、开关持久化、授权管理入口及非同签状态调用拒绝通过。

未宣称真机、API26设备、全部SAF提供方、大型目录/文件或三端完整新版本链路通过。系统文件权限、Shizuku和下载网络限制保持原边界。第三方许可保留，自有代码采用Apache-2.0。

The release build, release lint, certificate check, and 22 JVM file-integrity/boundary assertions passed. A dedicated API35 MuMu instance passed an in-place upgrade with a retained data marker, file/folder operations with copied-content verification, navigation, connection-switch persistence, the consent-management entry, and rejection of an unsigned status caller. This does not establish physical-device, API26-device, all-provider, large-file, or complete three-app integration acceptance.
