# 网页模块与更新弹窗定向验收

`app/src/ecosystemTest/java/cn/jianapp/WebModulesUpdateRunner.java` 在正式 APK 内通过不同 UID 的同签夹具调用生产 Provider，操作真实 WebView，并验证本地数据、版本和更新弹窗。夹具源码在 `probe/`；不会随正式 APK 发出。23 项通过日志与测试边界见 `docs/协作/F-简应用1.7.9-模块运行台与自动更新.md`。

夹具使用实际 SugarDot 包名，仅允许在确认 `pm path io.github.jackwener.dsh.linux.standalone` 为空的独立验收机安装。禁止覆盖真实 SugarDot；夹具不包含 AI、用户账号或联网业务。正式包、测试包及夹具使用同一测试证书，Provider 仍核验真实 UID/包名/权限/签名和联通开关。测试后先核对夹具 APK 的摘要再卸载。

本地主工程入口：`:app:assembleDebugAndroidTest -PtestReleaseSigning=true`；设备入口：`am instrument -w -r cn.jianapp.offline.test/cn.jianapp.WebModulesUpdateRunner`。测试目标为已安装的同签 Release，不能清数据。公开源码可用 `-PtestRunner=cn.jianapp.WebModulesUpdateRunner` 注册该入口；现有主工程测试源集和 Android 测试清单由集成环境管理，夹具应按自己的 SDK 和同签密钥编译签名，不分发本机签名材料。

本轮不调用真实模型；更新弹窗以合成较高版本清单触发。网络下载/安装内核沿用原更新器，设备结果不能代替实体手机和 SugarDot 模型完整链路验收。模块程序清理后保留本轮合成模块 ID 的少量本地 WebView 数据，与生产移除语义一致。
