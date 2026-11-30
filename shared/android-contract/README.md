# 简系列 Android 契约

协议版本 1，2026-11-28 总指挥冻结。共享 Android library，Java 17 / minSdk 26 / compileSdk 35，无第三方依赖。

- `src/main/java/cn/jianapp/contract/`：纯 Java 契约、输入校验、注册发现、任务分发、幂等与所有者隔离。
- `src/main/java/cn/jianapp/contract/android/`：显式 Intent 编解码与同签名客户端。
- `examples/`：可整合到同签名测试 APK 的调用 Activity 和清单样例。
- `tests/run-tests.ps1`：不启动 Gradle 的纯 Java 模拟测试。
- `tests/compile-android.ps1`：Android 35 stub 定向 javac，不启动 Gradle/模拟器。
- 协议：[../../docs/协议_v1.md](../../docs/协议_v1.md)。
- 宿主接入：[../../docs/协作/A-接入接口.md](../../docs/协作/A-接入接口.md)。
- 交付与限制：[../../docs/协作/A-交付.md](../../docs/协作/A-交付.md)。

构建输出由统一 Gradle 管理，`build/` 不属于源码交付。不要直接把 `CallerIdentity` 从 Intent 或 JSON 创建成可信调用方；Android 宿主必须经过系统权限和调用方校验。
