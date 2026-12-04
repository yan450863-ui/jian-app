# 简浏览器 2.21 | Jian Browser 2.21

基于 GeckoView 的 Android 浏览器。可以独立安装，也可以把支持的媒体链接交给简应用下载。浏览器源码基于 [SmartCookieWeb Preview](https://github.com/CookieJarApps/SmartCookieWeb-Preview/tree/0da126c0dff9b39dc82704f3a6ee1477fe9fdd8b)。

[联通版下载与说明 / Download and release notes](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.21) · [APK 校验值 / Checksums](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.21/SHA256.txt) · [在线更新清单 / Update index](https://raw.githubusercontent.com/yan450863-ui/jian-app/main/updates/browser.json)

## 配套应用 / Companion apps

- [SugarDot 正式下载 / SugarDot official download](https://github.com/yan450863-ui/SugarDot/releases/latest) · [发行列表 / Releases](https://github.com/yan450863-ui/SugarDot/releases)：Android AI Agent，支持自选模型、项目文件与任务操作。An Android AI agent for your choice of model, project files, and tasks.
- [简应用 1.7.6 / Jian App 1.7.6](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.6)：提供简下载器、文件、文档和可选模块。Includes Jian Downloader, file and document tools, and optional modules.

简浏览器可独立使用。可从「设置 → 多应用联通」检查配套版本和签名、停用新调用或管理授权。SugarDot 可独立打开公开 HTTPS 后台任务页；未提供网址则新建隔离空白页。读取已有普通标签须用户选择，受控点击仍须逐次确认；旁观和接管待配套设备复验。本版沿用 SugarDot 2.7.0 发布证书，支持覆盖同证书的 2.19 或 2.20，不能覆盖不同证书的 [2.18 历史公开版](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.18)或旧联调候选。

Jian Browser works independently. Multi-App Connectivity settings expose connection status and authorization management. Compatible, same-signed SugarDot builds can read an authorized background task tab or open an isolated blank tab when no URL is supplied. Existing tabs require explicit selection, and controlled clicks require confirmation. Observation and takeover still await device validation. The SugarDot 2.7.0 certificate enables in-place upgrades from same-signed 2.19 or 2.20, not from differently signed builds.

An Android browser based on GeckoView and SmartCookieWeb Preview. It runs independently and can hand supported download links off to Jian App.

[完整安装包与新功能 / Full APKs and what's new](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.21)

## 构建 / Build

需要 JDK 17、Android SDK 37.2 和 SDK Build-Tools 37.0.0。本工程附带 Gradle 9.6.0 Wrapper，依赖从已配置的公开仓库下载。

Use JDK 17, Android SDK 37.2 and SDK Build-Tools 37.0.0. The included Gradle 9.6.0 wrapper resolves dependencies from the configured public repositories.

```sh
./gradlew :app:assembleDebug
```

Windows: `gradlew.bat :app:assembleDebug`. APKs are generated in `app/build/outputs/apk/debug/` for ARM64 and x86_64. Local builds use your own signing key and cannot overwrite packages signed with a different key.

## 许可 / License

SmartCookieWeb Preview 及基于其文件的修改适用 [MPL-2.0](LICENSE)，独立自有代码适用 [Apache-2.0](LICENSE-APACHE-2.0.txt)。第三方组件保留各自许可与公告。

Upstream SmartCookieWeb Preview files and modifications to those files remain MPL-2.0. Independently authored Jian code is Apache-2.0. Third-party components retain their own licenses and notices.

[依赖版本 / Dependency versions](DEPENDENCIES.md) · [第三方许可与源码 / Third-party notices and source](../../THIRD_PARTY.md)
