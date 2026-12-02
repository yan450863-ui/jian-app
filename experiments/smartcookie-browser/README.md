# 简浏览器 2.18 | Jian Browser 2.18

基于 GeckoView 的 Android 浏览器。可以独立安装，也可以把支持的媒体链接交给简应用下载。浏览器源码基于 [SmartCookieWeb Preview](https://github.com/CookieJarApps/SmartCookieWeb-Preview/tree/0da126c0dff9b39dc82704f3a6ee1477fe9fdd8b)。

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
