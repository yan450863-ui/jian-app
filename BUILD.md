# 构建 / Building

仓库包含简应用和简浏览器的 Android 源码。发行签名、本机 SDK 配置、构建缓存与历史试用包不纳入源码。下列命令针对本地调试；自行签名的 APK 不能覆盖官方签名版本。简浏览器 2.15 已从公开目录用已缓存的依赖离线构建双架构 APK；简应用 1.5 源码未在本次重新构建。

This repository contains source for the two Android apps. Release keys, local SDK settings, build caches, and archived trial packages are excluded. The commands below build for local development. Self-signed APKs cannot update the official packages. Both Jian Browser 2.15 architectures were built from the public source directory using cached dependencies. Jian App 1.5 was not rebuilt for this release.

| 项目 / Project | 工具链 / Toolchain | 调试构建 / Debug build |
| --- | --- | --- |
| 简应用 / Jian App | JDK 17, Gradle 8.10.2, Android SDK 35 | `gradle -p "apps/简应用/制作文件" :app:assembleDebug` |
| 简浏览器 / Jian Browser | JDK 17, bundled Gradle wrapper, Android SDK 37.2 | In `experiments/smartcookie-browser/`, run `./gradlew :app:assembleDebug` (Windows: `gradlew.bat :app:assembleDebug`). |

简应用可选模块是单独签名的资源包。准备自用版本时，请先阅读 [第三方许可与源码 / Third-party sources](THIRD_PARTY.md) 及宿主工程中的 `tools/build-data-packs.py`。需要从官方包导入模块的用户，请使用 Release 提供的已签名版本。

Jian App's optional modules are separately signed resource packages. For your own builds, see [third-party sources](THIRD_PARTY.md) and `tools/build-data-packs.py` in the host project. To use the official module packages, install the signed app from the Release.
