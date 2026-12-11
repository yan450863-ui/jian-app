# 简浏览器 2.25 | Jian Browser 2.25

Android 8.0+ · versionCode 50 · ARM64

- 关于页增加「GitHub 更新」，直接进入简浏览器发行列表。
- 普通浏览时每天自动检查一次 GitHub。发现适用新版才弹窗，点击后下载，校验通过后由用户确认安装；检查失败不打断浏览。
- 手动检查和自动提醒共用更新弹窗，可查看 GitHub 发行页、下载及安装。保留安装包大小、SHA-256、包名、版本和签名校验。
- 修复 SugarDot 授权后台任务页没有有效视口的问题；快照回报真实尺寸和位置，滚动区分已移动、已到边界、没有移动及布局异常。

Adds a GitHub release link and a daily foreground update check. New compatible releases show a confirmation dialog; downloading and Android installation require user actions. The existing APK integrity and signature checks remain in place. Authorized background Gecko tasks now have a real layout viewport and report observed scroll positions and outcomes.

沿用 SugarDot 2.7.0 既有发行证书，可覆盖同签名 2.19–2.24。仅提供 ARM64 手机包。

验证：24 项相关 Kotlin 单测、10 项网页脚本检查、ARM64 发行构建及 Lint Vital 通过。同一 ARM64 正式 APK 已在固定 x86_64 模拟器的 ARM 转译环境通过更新弹窗、重复抑制、取消及标签保留定向冒烟；弹窗使用内存演示版本，不下载或发布虚构新版。后台视口此前已在同一固定实例的真实 x86_64 Gecko 演示长页验证。未完成 ARM64 实体手机、真实已登录网站及 SugarDot 跨应用闭环验收。
