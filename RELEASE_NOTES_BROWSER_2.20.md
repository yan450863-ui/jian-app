# 简浏览器 2.20 / Jian Browser 2.20

Android 8.0+ · `versionCode 45` · [ARM64 手机 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.20/jian-browser-2.20-arm64.apk) · [x86_64 模拟器 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.20/jian-browser-2.20-x86_64.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.20/SHA256.txt)

## 本版更新

- **多应用联通**：设置中可检查 SugarDot、简应用和简浏览器的版本、签名与连接状态，关闭新联通操作或管理网页授权。
- **后台任务**：SugarDot 可单独打开公开 HTTPS 任务页；未指定网址时可新建隔离空白标签，不抢占浏览器当前页。读取已有标签需用户明确选择，受控点击仍逐次确认。不提供密码、Cookie 或无痕页数据。
- **M3U8 视频**：从媒体嗅探可直达独立播放器，支持点播进度、倍速、可用清晰度、音轨、字幕和可定位直播的回到直播。系统画中画支持播放控制，符合条件的点播还可前后跳 10 秒。未加密点播可交给简下载器确认；直播、加密或依赖网站登录的流不保证独立播放或下载。
- **标签和离线阅读**：唯一搜索结果可用键盘确认打开；整组批量关闭保留手动保活和任务标签。已保存的离线副本可从网页工具箱直达。

## 安装与验证

沿用 [SugarDot 2.7.0](https://github.com/yan450863-ui/SugarDot/releases/tag/v2.7.0) 的既有证书，应用 ID 不变。可以覆盖安装同签名的简浏览器 2.19，也可在「设置 → 关于 → 检查更新」查询。2.18 历史公开版及旧生态证书包不能直接覆盖；迁移前请保留原安装并备份能导出的数据，不保证私有数据可迁移。

双 ABI 构建、验签和定向回归已检查；真实网页与设备上的三端状态、旁观、接管、播放和下载交接待复验。密码自动填充未启用。

## 配套应用 / Companion Apps

- [SugarDot 3.1.0](https://github.com/yan450863-ui/SugarDot/releases/tag/v3.1.0) · [发行列表 / Releases](https://github.com/yan450863-ui/SugarDot/releases)：Android AI Agent，支持自选模型、项目文件与任务操作。An Android AI agent for your choice of model, project files and tasks.
- [简应用发行页 / Jian App releases](https://github.com/yan450863-ui/jian-app/releases?q=app-v)：包含简下载器、文件、文档和可选模块。Includes Jian Downloader, file and document tools, and optional modules.

简浏览器可独立使用；直接联通需要兼容版本、匹配的签名和相应授权。

## English Summary

This release adds Multi-App Connectivity settings and isolated background task tabs, including a blank tab when no URL is supplied. Reading an existing tab requires explicit selection, and each controlled click requires confirmation. The HLS player adds playback speed, supported quality, audio and subtitle tracks, live recovery and picture-in-picture controls. Eligible unencrypted on-demand streams can be sent to Jian Downloader for confirmation. Bulk tab closing keeps manually protected and active task tabs; a single tab search result can be opened from the keyboard.

Jian Browser works independently. Direct integration requires compatible versions, matching signatures, and user authorization. This APK uses the original SugarDot 2.7.0 certificate and can upgrade a same-signed Jian Browser 2.19 installation in place. Differently signed historical builds cannot be upgraded in place. End-to-end device verification is pending.
