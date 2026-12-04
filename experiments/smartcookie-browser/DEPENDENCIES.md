# 0.1.1-lab 构建和内核来源

上游源码固定于 [SmartCookieWeb Preview master 0da126c](https://github.com/CookieJarApps/SmartCookieWeb-Preview/tree/0da126c0dff9b39dc82704f3a6ee1477fe9fdd8b)，根 `LICENSE` 为 MPL-2.0，原版权与声明保留。

| 部分 | 版本 / 来源 |
| --- | --- |
| Android Components | 161.0；应用所有直接 AC 模块使用同一个 `mozComponentsVersion` |
| GeckoView | AC `browser-engine-gecko:161.0` 官方传递依赖 `org.mozilla.geckoview:geckoview-omni:161.0.20261118180411` |
| Kotlin / Compose compiler | 2.4.21 |
| Compose | BOM 2026.09.00；应用保留 Material/Views 混合框架 |
| AGP / Gradle / JDK | 9.5.3 / 9.6.0 / 17 |
| SDK | compile37.2 / min26 / target37 |
| KSP | 2.3.14 |
| UI 自有文件 | F 的独立新类及UI资源为 Apache-2.0；操作图标引用 Mozilla AC ui-icons，launcher来自简系列自有图形，无另行下载图标 |

Mozilla 官方制品和对应源码入口：[Maven 仓库](https://maven.mozilla.org/maven2/)、[AC engine POM](https://maven.mozilla.org/maven2/org/mozilla/components/browser-engine-gecko/161.0/browser-engine-gecko-161.0.pom)、[AC engine 源 JAR](https://maven.mozilla.org/maven2/org/mozilla/components/browser-engine-gecko/161.0/browser-engine-gecko-161.0-sources.jar)、[GeckoView 项目](https://mozilla.github.io/geckoview/)、[Mozilla Firefox source](https://github.com/mozilla-firefox/firefox)。应按 Gecko 打包的版本和构建 revision 获取引擎源，不将应用源 ZIP 误认为包含 Gecko C++ 全量源码。

其余直接依赖及版本在 `app/build.gradle` 原样可查；完整运行时解析树随交付为 `resolved-runtime-dependencies.txt`，在0.1.0构建后离线导出，0.1.1未修改依赖，仅改版本和首页/图标接线。三方依赖的版权、NOTICE、MPL/Apache/MIT 等许可仍分别适用，未宣称全部依赖属于 MPL 或自有代码。生产工程和宿主协议未链接到此原型。

2.18 后本地密码管理使用 Mozilla Android Components `service-sync-logins:161.0` 和 `lib-dataprotect:161.0`，对应 [Mozilla 密码库源码包](https://maven.mozilla.org/maven2/org/mozilla/components/service-sync-logins/161.0/service-sync-logins-161.0-sources.jar)及 [数据保护源码包](https://maven.mozilla.org/maven2/org/mozilla/components/lib-dataprotect/161.0/lib-dataprotect-161.0-sources.jar)。由现有 Application Services 原生组件提供加密库；简浏览器仅调用本机存储，不注册密码同步。包体变化未测。
