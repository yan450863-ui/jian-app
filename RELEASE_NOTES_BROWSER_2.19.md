# 简浏览器 2.19 / Jian Browser 2.19

Android 8.0+ · `versionCode 44` · [ARM64 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.19/jian-browser-2.19-arm64.apk) · [x86_64 APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.19/jian-browser-2.19-x86_64.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.19/SHA256.txt)

## 本版更新

- 标签面板更精简，支持搜索、批量关闭和撤销单页关闭。启用后台标签休眠后，可长按普通标签为单页设置保活。保活只避免浏览器主动休眠，不能阻止 Android 回收进程。
- 全屏网页视频支持系统画中画；「网页播放」可在网页明确提供可用档位时切换清晰度，支持匹配到的当前视频进入下载确认。不承诺支持所有网站、私有播放器或受保护内容。
- 「隐私与安全」提供按站点清理登录数据和本地密码管理。密码保存询问默认关闭，自动填充未启用。
- SugarDot 可按授权在独立后台普通标签读页，用户仍可使用当前标签。读页限指定普通标签，不提供密码、Cookie 或无痕数据。受控点击仍走确认；任务旁观为独立只读快照，只有显式接管才会打断控制。端到端旁观、接管和真实网站流程仍待配套设备复验。

## 安装与签名

本版是唯一维护的联通版本，沿用 [SugarDot 2.7.0](https://github.com/yan450863-ui/SugarDot/releases/tag/v2.7.0) 的发布证书。后续同包名、同证书版本可原位升级，可在「设置 → 关于 → 检查更新」查询。2.18 历史公开版和此前使用另一张生态证书的 2.18 联调候选都不能直接覆盖，应用内更新的证书检查也会拒绝。请先保留旧安装并备份可导出的数据，再决定是否迁移；不保证浏览历史、登录态和其他私有数据可迁移。旧公开版附件仍可在[历史发行](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.18)找到。

## 配套应用

- [SugarDot 3.0.0](https://github.com/yan450863-ui/SugarDot/releases/tag/v3.0.0) · [发行列表 / Releases](https://github.com/yan450863-ui/SugarDot/releases)：Android AI Agent，支持自选模型、项目文件与任务操作。
- [简应用 1.7.4](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.4)：包含简下载器、文件、文档和可选模块。

简浏览器可独立使用。SugarDot 直接联动须使用兼容接口并匹配签名；三端联通请配套安装使用共同签名的版本。

## English Summary

This release improves tab management, adds per-tab keep-alive, and adds picture-in-picture, source quality selection, and download confirmation where supported. Local password saving is opt-in; autofill is off. Compatible SugarDot builds can read user-authorized normal tabs, including a separate background task tab. Controlled clicks require confirmation. End-to-end observation and takeover remain subject to device verification.

This is the only maintained release and uses the original SugarDot 2.7.0 signing certificate. Future builds with the same package and certificate can update it in place. It cannot replace the historical 2.18 public build or older integration candidates signed with a different certificate. Keep the old installation and back up exportable data before moving. Jian Browser works independently. Direct integration with [SugarDot 3.0.0](https://github.com/yan450863-ui/SugarDot/releases/tag/v3.0.0) and [Jian App 1.7.4](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.4) requires compatible interfaces and matching signing certificates.
