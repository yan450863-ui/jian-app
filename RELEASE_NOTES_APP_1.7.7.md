# 简应用 1.7.7 | Jian App 1.7.7

2026-12-07 · Android 8.0+ · versionCode 42

[完整 APK](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.7/jian-app-1.7.7.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.7/SHA256.txt) · [简浏览器 2.22](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.22) · [SugarDot](https://github.com/yan450863-ui/SugarDot/releases/latest)

- 简下载器接收浏览器确认的文件名、真实媒体类型和实际来源，预填名称后由用户确认下载。
- 无 `.m3u8` 后缀的未加密 HLS 可按媒体类型识别，下载请求沿用传入的合法来源；不接收 Cookie 或 Authorization。
- 保留 1.7.6 的界面、文件管理及模块功能；现有模块不必重复导入。

Jian Downloader now accepts the confirmed filename, media type, and source URL from Jian Browser 2.22. Extensionless unencrypted HLS can be identified by MIME type. Download confirmation remains required; cookies and authorization credentials are not transferred. Existing UI, file tools, and modules are retained.

沿用 SugarDot 2.7.0 发行证书，可覆盖同签名简应用。完整 APK，无增量补丁；不同证书的历史版本不能直接覆盖。

接收端候选已在 Android 15 x86_64 验证名称预填、实际来源保护的 MP4 下载及未加密 HLS 三分片完整下载，文件摘要一致。本次仅提升版本，重新构建 release、Lint 及验签；未重做全部模块验收，未验证 ARM64 真机、加密／直播 HLS、登录凭据或转 MP4。

The receiver candidate was verified with source-protected MP4 and three-segment unencrypted HLS downloads on Android 15 x86_64. The release was rebuilt and signature-checked after the version bump. This does not establish full module regression, ARM64 device support for these flows, encrypted/live HLS, authenticated downloads, or MP4 conversion.
