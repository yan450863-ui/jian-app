# 简应用 1.7.9 | Jian App 1.7.9

2026-12-11 · versionCode 44 · Android 8.0+（网页模块 Android 9+ / Web modules require Android 9+）

[完整 APK / Full APK](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.9/jian-app-1.7.9.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/app-v1.7.9/SHA256.txt) · [官方模块 / Official modules](https://github.com/yan450863-ui/jian-app/releases/tag/v1.5)

- **模块运行台**：接收兼容 SugarDot 生成的 HTML/CSS/JavaScript 小程序，保存后可从「模块管理器 → 模块运行台」打开。在本地运行，操作模块无需再次调用模型。
- **程序更新与恢复**：按模块 ID 和版本更新，保留上一版程序及模块本地数据。增加移除入口，移除程序后同 ID 重装仍保留原数据。运行错误会显示提示。
- **GitHub 更新**：首页后台检查新版，发现更新后弹窗提供「稍后 / GitHub / 更新」；同一新版一天最多提醒一次，离线安静。设置中的「应用更新」可手动检查或打开 GitHub。下载和安装均需用户主动操作。
- 保留简下载器、上下双窗文件管理、文档、直接播放及官方签名 ZIP。旧计算 JSON 运行器退役；旧文件不自动删除，官方 ZIP 不需重新导入。

**Web Module Library:** receive small HTML/CSS/JavaScript apps from a compatible SugarDot build and open them from **Module Manager → 模块运行台**. Installed programs run locally without another model call. Versioned updates and one-version rollback retain local data. Removing a program leaves its data available for a reinstall with the same ID, and script errors are shown in the runner.

**GitHub updates:** a foreground home-screen check offers **Later / GitHub / Update** for a newer release. The same version is shown at most once per day; offline checks stay quiet. Use **Settings → App updates** for a manual check or the GitHub link. Downloading and installing remain explicit user actions. File, downloader, document, direct-play, and official ZIP capabilities are retained; the earlier calculator-JSON runner is retired without deleting old files.

网页模块总计上限 128 KiB、最多 32 个，使用独立 WebView 进程和按 ID 隔离的来源；禁用网络、文件/content 访问和原生 JS 桥，不支持任意 APK/ZIP 执行或联网程序。模型代码须遵守模块协议，安装成功表示程序已保存，不保证任意生成程序都正确。两端须同签名、兼容 schema 2 并开启多应用联通。历史 SugarDot 版本可能不含此接口，请升级配套版本；本次只发行简应用。

Web modules are limited to 128 KiB per program and 32 saved programs, with separate WebView storage origins. Network, file/content access, and a native JavaScript bridge are disabled. This is an offline web-program runtime, not an arbitrary APK/ZIP or network-app installer. An installation receipt confirms storage, not correctness of arbitrary generated code. Both apps need matching signatures, schema 2 support, and multi-app linking enabled. Older SugarDot releases may lack the interface; this release updates Jian App only.

沿用 SugarDot 2.7.0 固定证书：`7733d5dc51949ba56fb4981bc493dabffbe2043450113b34d19c2ba94a933910`。同证书版本可直接覆盖，保留数据；不要先卸载。不同证书历史包不能直接覆盖，首次迁移请先备份。完整 APK，无本版增量补丁。

Uses the existing SugarDot 2.7.0 certificate shown above. Upgrade same-signed builds in place without uninstalling or clearing data. Historical builds signed with a different certificate cannot be upgraded in place. A full APK is provided; there is no delta patch for this release.

Release / Lint Vital 及 Android 15 x86_64 正式 APK 的 23 项定向检查通过，覆盖独立同签调用方、实际 WebView 操作、存储隔离、重开/更新/恢复/重装的数据保留、撤销联通和更新弹窗。调用方使用专用合成夹具，未冒充真实模型端到端验收；弹窗以合成较高版本触发。ARM64 真机、真实 SugarDot 模型生成、全部手机体验和完整隔离压力验证未做。

The release/Lint Vital build and 23 focused Android 15 x86_64 checks passed against this release APK, using a separate signed synthetic caller and real WebView interactions. The new-version dialog was exercised with a synthetic higher-version feed. ARM64 phones, actual SugarDot model generation, complete phone usability, and comprehensive runtime isolation remain unverified.

APK: `14293393` bytes · SHA-256: `6f232922ede1808e800005dfb1e88aa6cde2a94442e1dd72a67373c4f391f934`

配套应用 / Companion apps: [SugarDot](https://github.com/yan450863-ui/SugarDot/releases/latest)（Android AI Agent）· [简浏览器 2.25 / Jian Browser 2.25](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.25)（Gecko 浏览器）。三款应用可独立使用；直接协作需要兼容接口、同签名和相应授权。Each app works independently; direct integration requires compatible interfaces, the shared certificate, and applicable consent.
