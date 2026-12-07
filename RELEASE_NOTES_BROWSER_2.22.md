# 简浏览器 2.22 | Jian Browser 2.22

2026-12-07 · Android 8.0+ · versionCode 47

[ARM64 手机 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.22/jian-browser-2.22-arm64.apk) · [x86_64 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.22/jian-browser-2.22-x86_64.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.22/SHA256.txt)

- 普通下载和嗅探下载均可在开始前改名；已完成任务可同步重命名实际文件和记录，拒绝覆盖同名文件。
- 修正中文响应文件名、媒体类型及实际来源交接。来源保护的普通下载在应用重启后重试仍保留原来源。
- 配合[简应用 1.7.7](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.7)，无扩展名的未加密 M3U8 可按媒体类型识别并下载。
- 最近关闭的普通网页最多保留 20 条，跨进程可恢复；清除浏览历史时同步清理，无痕与任务标签排除。
- 修复后台标签休眠误判，保留历史与阅读位置；修正翻译续译及模型下载确认。
- 沿用 2.21 界面；保留此前已完成的标签复制、页面工具及功能修复。

Includes editable names before downloads, renaming completed files without overwriting existing files, correct response metadata and source handoffs, download-source recovery after process restart, persistent recently closed tabs, and fixes for background tab suspension and translation. Unencrypted extensionless HLS handoffs require Jian App 1.7.7. The existing interface is retained.

沿用 SugarDot 2.7.0 发行证书，可覆盖同签名版本；不卸载、不清数据。不同证书历史包不能直接覆盖。完整 APK，无增量补丁。[SugarDot](https://github.com/yan450863-ui/SugarDot/releases/latest) · [简应用](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.7)

功能候选已在固定 Android 15 x86_64 实例验证下载前后改名、同名拒绝、改后打开、重启重试、翻译续译、完整 HLS 三分片下载，以及标签休眠后的历史和位置恢复。相关单测与脚本检查通过；本次版本元数据调整后重新构建双 ABI、Lint Vital 并逐包验签。ARM64 真机、加密或直播 HLS、依赖登录凭据的下载、原生 HLS 播放器来源兼容和改名中断一致性未验或未修复。HLS 下载保存清单和分片，不代表转为 MP4。

Verified functional candidates on Android 15 x86_64; rebuilt and signature-checked both release ABIs after the version bump. ARM64 device testing, encrypted/live HLS, credential-dependent downloads, protected-source native HLS playback, and crash consistency during rename remain outside the verified scope. HLS downloads preserve playlists and segments; they are not MP4 conversion.
