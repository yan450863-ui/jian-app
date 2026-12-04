# 简浏览器 2.18 | Jian Browser 2.18

基于 GeckoView 的 Android 浏览器。可以独立安装，也可以把支持的媒体链接交给简应用下载。浏览器源码基于 [SmartCookieWeb Preview](https://github.com/CookieJarApps/SmartCookieWeb-Preview/tree/0da126c0dff9b39dc82704f3a6ee1477fe9fdd8b)。

[公开版下载与说明 / Public release](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.18) · [APK 校验值 / Checksums](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.18/SHA256.txt) · [在线更新清单 / Update index](https://raw.githubusercontent.com/yan450863-ui/jian-app/main/updates/browser.json)

## 配套应用 / Companion apps

- [SugarDot](https://github.com/yan450863-ui/SugarDot/releases/latest)：Android AI Agent，支持自选模型、项目文件与任务操作。An Android AI agent for your choice of model, project files, and tasks.
- [简应用 / Jian App](https://github.com/yan450863-ui/jian-app/releases/latest)：提供简下载器、文件、文档和可选模块。Includes Jian Downloader, file and document tools, and optional modules.

公开包可独立使用。SugarDot 任务桥仅在三端同签名且接口兼容的联调包中开放：可后台打开公开 HTTPS 普通标签、读取任务正文；读取已打开的普通标签需用户选择，点击须逐次确认。旁观和显式接管仍待端到端验收。私有联调包签名不同，不能覆盖公开版。

Public APKs work independently. Compatible ecosystem builds of all three apps must share a signing certificate to enable the task bridge: open a public HTTPS page in a background tab, read task text, or explicitly choose a regular tab to read. Each click requires confirmation. Observation and takeover still await end-to-end validation. The private build cannot update the public APK in place.

An Android browser based on GeckoView and SmartCookieWeb Preview. It runs independently and can hand supported download links off to Jian App.

[完整安装包与新功能 / Full APKs and what's new](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.18)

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
