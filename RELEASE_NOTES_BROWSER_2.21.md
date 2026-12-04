# 简浏览器 2.21 / Jian Browser 2.21

Android 8.0+ · `versionCode 46` · [ARM64 手机 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.21/jian-browser-2.21-arm64.apk) · [x86_64 模拟器 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.21/jian-browser-2.21-x86_64.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.21/SHA256.txt)

从「媒体嗅探」打开独立 M3U8 播放器后，可定位的点播可直接在进度条两侧后退或快进 10 秒。直播的「回到直播」不变，清晰度、下载确认及画中画入口不变。保留 [2.20](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.20) 的多应用联通与隔离后台任务标签等功能。

沿用 SugarDot 2.7.0 的既有证书，与同签名 2.20 或 2.19 同包名，可原位升级；其他证书的历史包不能覆盖。升级前请备份可导出的数据。本版已做定向编译、双 ABI 构建和验签，未做设备安装或实流播放验证。

## 配套应用 / Companion Apps

- [SugarDot 正式下载 / SugarDot official download](https://github.com/yan450863-ui/SugarDot/releases/latest) · [发行列表 / Releases](https://github.com/yan450863-ui/SugarDot/releases)：Android AI Agent，支持自选模型、项目文件与任务操作。An Android AI agent for your choice of model, project files and tasks.
- [简应用 1.7.6 / Jian App 1.7.6](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.6)：包含简下载器、文件、文档和可选模块。Includes Jian Downloader, file and document tools, and optional modules.

简浏览器可独立使用；直接联通需要兼容版本、匹配签名及相应授权。

## English Summary

The standalone M3U8 player now has 10-second rewind and forward controls next to the timeline for seekable on-demand video. Live, quality, download confirmation, and picture-in-picture controls are unchanged. The APK can upgrade same-signed 2.19 and 2.20 builds in place. Build and signature checks passed; on-device playback and upgrades have not been tested for this release.
