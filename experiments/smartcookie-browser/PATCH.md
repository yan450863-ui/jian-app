# 0.1.1-lab 对应源码与修改说明

对应候选：`artifacts/0.1.1-lab-20261129-1008/`，独立实验应用 `cn.jianbrowser.smartcookielab`。本说明记录 2026-11-29 已构建的 APK；不代表生产覆盖升级、用户数据迁移或设备验收。0.1.0 的0941 APK与来源材料保留对照。

## 上游与许可

上游：[CookieJarApps/SmartCookieWeb-Preview](https://github.com/CookieJarApps/SmartCookieWeb-Preview)，固定提交 `0da126c0dff9b39dc82704f3a6ee1477fe9fdd8b`。保留上游全部 350 个已跟踪文件、原版权及根 `LICENSE`（MPL-2.0）。上游 README 的 `Copyright 2022 © CookieJarApps` 和已有文件头均保留。

对上游文件的修改仍按 MPL-2.0 提供。新增的 `JianBrowserChrome.kt`、`JianChromeStyle.kt`、`JianToolPanel.kt`、`values/jian_browser_ui.xml` 与 `drawable/jian_browser_launcher.xml` 依其 SPDX 标记采用 Apache-2.0；launcher 几何来自简系列自己的旧浏览器图形，保留其来源说明，未改原文件。随源包提供 `LICENSE-APACHE-2.0.txt`。实验自有构建辅助和新增交接文档也采用 Apache-2.0。不是把整个衍生工程重新标为 Apache。

本候选包含 Mozilla 及其他 Maven 运行时依赖，许可不只 MPL。Gecko 的内置许可告知与原生库随官方 AAR 保留，依赖准确版本见源码构建配置和同目录 `DEPENDENCIES.md`。本轮提供的是应用对应源码和依赖版本来源，不声称已完成全部传递依赖的正式发行许可审计；公开发布仍未授权。

## 修改内容

1. **隔离身份**：applicationId 改为 `cn.jianbrowser.smartcookielab`，名称为「简浏览器·新基座」，版本 `0.1.1-lab/code 2`；namespace 和源码包保持上游名称。关闭备份，不导入旧 Gecko profile、书签、历史或凭据。移除上游按 ABI 增加版本号的算法，两种 ABI 统一 code 2；沿用0.1.0的独立实验 debug 签名。
2. **依赖和构建**：AC 全部由 153.0b8 统一到 161.0，使用其官方 `geckoview-omni:161.0.20261118180411`；SDK37.2/min26/target37；JDK17、AGP9.5.3、Gradle9.6、Kotlin/Compose compiler2.4.21、KSP2.3.14、Compose BOM2026.09.00。只产出 ARM64 与 x86_64 debug 包，debug keystore、Gradle 缓存和临时目录独立。没有配置生产签名。删除未使用的旧 Glean 构建插件与旧 Compose compiler extension 配置。
3. **AC API 适配**：`Components` 为会话存储、站点权限、区域中间件和文件清理提供明确的应用协程作用域；AddonUpdater 改为 lazy 并接 Store。更新扩展新标签的 private 参数、IntentProcessor、标签列表签名、截图 trigger、ErrorType 包位置、扩展权限弹窗 mode 和更新视图参数。仅删除不存在且未使用的 TippyTop import，未用空实现替代正常浏览功能。
4. **界面接线**：接入 F 三个独立 UI 类；保留 AC 地址/安全信息，浏览页为后退、前进、地址、标签数、工具五区。工具面板不超过排除系统栏及 IME 后的可用高30%，横向翻页，不上下扩大。默认浅色、底栏固定；原扩展动作从面板进入，避免挤入五区。0.1.1将 HomeFragment 的旧三段栏换成同一组件：搜索、标签和既有首页菜单动作继续使用原调用链；无网页时禁用网页专属命令。首页其他内容保留。清单与首页图标引用简系列自有 launcher。
5. **构建环境**：保留原脚本与 wrapper，增加 `build-lab.ps1`、`构建实验版.cmd`、项目导航和状态文档。Kotlin in-process 只为避开本机旧全局 daemon 目录的 AccessDenied；没有跳过 TLS、下载校验或 Kotlin metadata 兼容性检查。

具体文件及原版/实验版 SHA256 见 `source-changes.json`；`changes.patch` 可在相同上游提交的干净源码上应用。已有上游 `CustomBookmarksStorage` 的非搜索方法 TODO 未在此轮补齐，下载、扩展、权限、数据和低内存策略尚需后续验证。

## 从源包重建

源 ZIP 包含源码、资源、上游许可证、Gradle wrapper、构建配置、实验构建辅助和这份说明。排除 `work/`、`build/`、`.gradle/`、`.kotlin/`、`tools/` 映射、`.git/`、`local.properties`、所有 keystore 和 APK。ZIP 中的 `gradle/wrapper/gradle-wrapper.jar` 是原版 bootstrap，不是缓存。

在本工作区可用 `构建实验版.cmd` 或 `./build-lab.ps1`。在其他机器：准备 JDK17、Android SDK37.2 和 build-tools37.0.0，在 ASCII 路径解压；设置本机 `JAVA_HOME`、`ANDROID_HOME`，将 `GRADLE_USER_HOME` 与 `ANDROID_USER_HOME` 指向该实验独立目录，写入本机 `local.properties` 的 sdk.dir，再执行 `gradlew.bat :app:assembleDebug`（类 Unix 使用 `./gradlew`）。构建依赖从 Google、Maven Central、Mozilla Maven 等配置仓库下载。

源包不含候选 debug 私钥。重建时生成的新 debug 证书通常与本候选不同，因此不能保证直接覆盖候选安装，也不保证逐字节复现 APK。需要替换安装时，先保存实验数据并由使用者明确选择卸载或使用同一实验 debug 签名；绝不使用生产私钥。

## 构建证据与当前边界

`work/build-011-20261129-100709.log`：`:app:assembleDebug` 成功，双 ABI APK 已通过签名与包属性校验。0.1.0 的先前失败日志保留在实验工程 work：首轮 AC API 差异、F 文件写入期间的资源未齐、一次 packageDebug 无具体根因的失败；定向打包重试成功，不宣称已确定那次失败原因。

本轮 D1 未运行 ADB 或设备。总指挥报告0.1.0在MuMu独立安装和启动通过、首页仍旧三段；随后普通网页加载组合命令被自动审批在执行前拦截，没有具体原因，不绕过。因此0.1.1需重新验证首页五区、搜索、普通 HTTPS 网页及横向工具。与生产包并排安装的隔离验证不能当作生产数据迁移通过。
