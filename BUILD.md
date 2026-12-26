# 构建 / Building

仓库包含简应用和简浏览器的 Android 源码。发行签名、本机 SDK 配置、构建缓存与历史试用包不纳入源码。下列命令针对本地调试。简应用 1.9.3 已在本地完成 Release 构建，发行 APK 使用 SugarDot 2.7 固定签名。

This repository contains source for the two Android apps. Release keys, local SDK settings, build caches, and archived trial packages are excluded. Jian App 1.9.3 was built locally as a Release APK using the fixed SugarDot 2.7 signing identity.

| 项目 / Project | 工具链 / Toolchain | 调试构建 / Debug build |
| --- | --- | --- |
| 简应用 / Jian App | JDK 17, Gradle 8.10.2, Android SDK 35 | `gradle -p "apps/简应用/制作文件" :app:assembleDebug` |
| 简浏览器 / Jian Browser | JDK 17, bundled Gradle wrapper, Android SDK 37.2 | In `experiments/smartcookie-browser/`, run `./gradlew :app:assembleDebug` (Windows: `gradlew.bat :app:assembleDebug`). |

简应用可选模块是单独签名的资源包。准备自用版本时，请先阅读 [第三方许可与源码 / Third-party sources](THIRD_PARTY.md) 及宿主工程中的 `tools/build-data-packs.py`。需要从官方包导入模块的用户，请使用 Release 提供的已签名版本。

在简应用工程目录使用 `verify-app-release.ps1` 可核对正式 APK、版本清单和校验文件。个人模块作者可使用 [Node.js 工具和示例](apps/简应用/制作文件/tools/author-updates/README.md) 制作签名包与更新清单。旧版个人模块示例保留在 [历史资料](docs/legacy/personal-modules-v1) 中，不随宿主打包。

Jian App's optional modules are separately signed resource packages. For your own builds, see [third-party sources](THIRD_PARTY.md) and `tools/build-data-packs.py` in the host project. To use the official module packages, install the signed app from the Release.
