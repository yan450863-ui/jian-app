# 简浏览器 2.24 | Jian Browser 2.24

Android 8.0+ · versionCode 49 · ARM64

- 修复 SugarDot 已授权普通标签的交接：用户明确选择当前标签后，浏览器切到本地首页，再授权原标签；页面变化或授权失效时中止。
- 改进网页可操作元素读取：区分页面未就绪、视口不可用和没有安全可见目标，改善可见控件识别与点击位置校验。
- 修复 Kotlin 编译错误。保留原底栏、图标、标签保活及既有排版。
- 从本版起正式发行仅提供 ARM64 手机安装包，旧版 x86_64 附件保留为历史。

Uses the existing release certificate and upgrades same-signed 2.19–2.23 installations in place. This release improves explicitly authorized tab handoff and safe visible-element discovery. Public builds now target ARM64 only.

本机验证：5 项网页脚本测试、12 项相关 Kotlin 单测、ARM64 发行构建与签名/版本/ABI 校验。未进行 ARM64 真机及 SugarDot 三端实际联调；不将单测视为完整设备验收。
