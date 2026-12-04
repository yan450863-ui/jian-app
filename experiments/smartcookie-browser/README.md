# 简浏览器 2.19 | Jian Browser 2.19

基于 GeckoView 的 Android 浏览器。可以独立安装，也可以把支持的媒体链接交给简应用下载。浏览器源码基于 [SmartCookieWeb Preview](https://github.com/CookieJarApps/SmartCookieWeb-Preview/tree/0da126c0dff9b39dc82704f3a6ee1477fe9fdd8b)。

[联通版下载与说明 / Download and release notes](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.19) · [APK 校验值 / Checksums](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.19/SHA256.txt) · [在线更新清单 / Update index](https://raw.githubusercontent.com/yan450863-ui/jian-app/main/updates/browser.json)

## 配套应用 / Companion apps

- [SugarDot 3.0.0](https://github.com/yan450863-ui/SugarDot/releases/tag/v3.0.0) · [发行列表 / Releases](https://github.com/yan450863-ui/SugarDot/releases)：Android AI Agent，支持自选模型、项目文件与任务操作。An Android AI agent for your choice of model, project files, and tasks.
- [简应用 1.7.4 / Jian App 1.7.4](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.4)：提供简下载器、文件、文档和可选模块。Includes Jian Downloader, file and document tools, and optional modules.

简浏览器可独立使用。SugarDot 任务桥要求版本兼容且签名匹配：可后台打开公开 HTTPS 普通标签、读取任务正文；读取已打开的普通标签需用户选择，点击须逐次确认。旁观和显式接管仍待端到端验收。本版沿用 SugarDot 2.7.0 发布证书，不能覆盖不同证书的 [2.18 历史公开版](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.18)或此前的联调候选。

Jian Browser works independently. The task bridge requires compatible builds and matching signing certificates. It can open a public HTTPS page in a background tab and read task text, or read an existing regular tab after the user explicitly chooses it. Each controlled click requires confirmation. Observation and takeover still await end-to-end validation. This release uses the SugarDot 2.7.0 certificate and cannot replace differently signed public or integration builds in place.

An Android browser based on GeckoView and SmartCookieWeb Preview. It runs independently and can hand supported download links off to Jian App.

[完整安装包与新功能 / Full APKs and what's new](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.19)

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
