# 简应用 1.7.8 | Jian App 1.7.8

2026-12-08 · Android 8.0+ · versionCode 43

[完整 APK / Full APK](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.8/jian-app-1.7.8.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.8/SHA256.txt) · [播放器 ZIP / Player module](https://github.com/yan450863-ui/jian-app/releases/download/v1.5/module-player-0.3.0.zip)

- 修复从其他应用打开文件后的「移动到」授权流程，可重新选择原文件取得删除权限，无需一定选择原文件夹。目标完整写入并校验后才删除原件。
- 修复单文档删除成功后，因系统撤销访问授权而显示移动结果未确认的问题。授权不足、删除失败或结果不确定时继续保留相应提示。
- 系统音视频打开方式新增「简应用·直接播放」，直接交给现有播放器，无需再点击文件操作页。请先在「模块管理器 → 导入 ZIP」启用播放器模块；已启用的模块无需重新导入。
- 简下载器、上下双窗文件管理、文档及模块能力继续保留。

Fixes **Move to** for files opened from other apps. You can authorize the original file individually; the source is deleted only after the destination is written and verified. The app now confirms successful single-document deletion even when Android immediately revokes that document's URI grant. Permission or deletion failures remain explicit.

The Android audio/video chooser now offers **简应用·直接播放** (Jian App · Direct play), which starts the existing player without a second file-action tap. Enable the optional player ZIP in Module Manager first; existing modules do not need to be imported again. Downloader, stacked file panes, documents, and module support are retained.

沿用 SugarDot 2.7.0 固定发行证书，可覆盖同签名简应用 1.7.7，保留应用数据。完整 APK，无增量补丁。已安装此前本地 1.7.8 试用包的用户，请用此包手动覆盖；两者版本号相同，在线检查不会提示同版本更新。不同证书的历史包不能直接覆盖，首次迁移前请备份可导出的资料。

Uses the existing SugarDot 2.7.0 release certificate. Install over same-signed Jian App 1.7.7 without uninstalling or clearing data. This release provides a full APK, with no delta patch. If you installed the earlier local 1.7.8 trial, manually install this APK over it: the version code is the same, so the updater will not offer an equal-version replacement. Historical builds with different certificates cannot be upgraded in place.

已通过 Release / Lint Vital、20 项移动编排检查，以及 Android 15 x86_64 上的 34 项文件检查、8 项真实系统选择器移动和 13 项直接播放检查。已验证删源、目标 SHA-256、实际视频解码和进度；设备安装包与此附件完全一致。ARM64 真机、云端文件提供方和全部媒体格式未验；来源完全不给删除权限时，不能强制删源。

Verified with release/Lint Vital builds, 20 transfer-orchestration checks, and focused Android 15 x86_64 checks: 34 file checks, 8 real-picker move checks, and 13 direct-play checks. These confirm source removal, matching destination SHA-256, video decoding, and advancing playback. The installed APK matches this attachment byte for byte. ARM64 phones, cloud providers, and all media formats remain unverified. A read-only provider must grant deletion permission before a real move is possible.

配套应用 / Companion apps: [SugarDot](https://github.com/yan450863-ui/SugarDot/releases/latest)（Android AI Agent）· [简浏览器 2.22 / Jian Browser 2.22](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.22)（Gecko 浏览器）。均可独立使用；直接联通需要兼容接口、同签名和相应用户授权。Each app works independently; direct integration requires compatible interfaces, matching signatures, and user authorization.
