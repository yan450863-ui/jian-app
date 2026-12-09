# 简浏览器 2.23 | Jian Browser 2.23

2026-12-10 · Android 8.0+ · versionCode 48

[ARM64 手机 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.23/jian-browser-2.23-arm64.apk) · [x86_64 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.23/jian-browser-2.23-x86_64.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.23/SHA256.txt)

- 长按普通网页标签可选择“保持运行／允许休眠”。保活标签显示绿色边框，列表和网格同步更新，浏览器重启后保留选择。保活用于阻止浏览器主动休眠标签，Android 仍可能回收应用进程。
- 参考 X 浏览器调整书签、历史、菜单、工具箱及标签排版：菜单四列滑动分页、工具箱右侧单列、少量标签按内容收缩。保留旧图标和后退、前进、网址、标签、菜单底栏。
- 内置 M3U8 播放器携带嗅探实际采集到的来源，作用于清单和分片；没有来源时不捏造，不新增 Cookie 或 Authorization 传递。
- 下载失败在原状态行区分原因，普通失败任务重启后保留原因，重试成功后清理。完成文件改名前保存恢复意图，启动时核对实际文件摘要，修正中断后仍为旧名的记录。
- 包含已合入的 SugarDot 浏览器端权限衔接：任务页复用普通站点数据，同站导航可保留标签授权，成功操作延长 5 分钟空闲期限。跨应用使用仍需兼容版本、同签名、开启联通及用户授权；本轮未重新验证真实登录和三端联调。

Long-press a normal web tab to keep it running or allow suspension. Kept tabs have a green outline in both list and grid views, and the choice survives a browser restart. This prevents the browser's own tab suspension; it does not prevent Android from reclaiming the process.

Bookmarks, history, menus, the right-side toolbox, and the tab panel have a more compact layout inspired by X Browser. Existing icons and the back, forward, address, tabs, and menu bottom bar are retained. Native HLS playback forwards the captured source Referer to playlists and segments. Download errors now retain a useful failure category, while completed-file renames use a durable intent and content-digest checks to recover a stale record after interruption.

沿用 SugarDot 2.7.0 固定发行证书，可覆盖同签名版本并保留数据。完整 APK，无增量补丁。已装本地 2.23 候选的用户无需重复安装：本次公开的是同一批已验收文件。不同证书的历史包不能直接覆盖。

Uses the existing SugarDot 2.7.0 release certificate for in-place upgrades of same-signed builds. Full APKs only. This release contains the exact APKs from the verified local 2.23 candidate; existing trial users do not need to install them again. Historical builds with other certificates cannot be upgraded in place.

33 项本轮相关单测、双架构构建、Lint Vital 及验签通过。Android 15 x86_64 已验证保活绿框及进程重启保留、来源保护 HLS 点播完整播放、503 原因跨进程保留与同任务重试、真实改名及可控重建中断状态后的记录恢复。此前排版候选的 20 项相关单测与设备检查已有记录。本次发布未重跑无关测试。

ARM64 真机、长期功耗、多站点兼容、大文件摘要耗时及其他 DocumentsProvider 待验；HLS 仅验未加密点播，不代表直播、加密流、凭据站点或转 MP4 全部兼容。The verified scope is Android 15 x86_64 with focused tests and controlled fixtures. Physical ARM64 devices, long-term power usage, broad site compatibility, large-file rename cost, other document providers, encrypted/live HLS, and credential-dependent sources remain unverified.

[简应用 1.7.8 / Jian App](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.8) · [SugarDot](https://github.com/yan450863-ui/SugarDot/releases/latest) · [源码与项目介绍 / Source and overview](https://github.com/yan450863-ui/jian-app/tree/main/experiments/smartcookie-browser)
