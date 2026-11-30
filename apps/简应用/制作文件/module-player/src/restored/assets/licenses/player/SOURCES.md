# 播放器来源

本功能移植用户已有的简播放 Android v0.8.3，来源目录：工作间/轻量视频播放器/开发文件/项目。
保留其视频比例、缩放、手势、长按加速与快退、媒体信息、文件位置和音频播放代码。
简应用新增模块入口、播放记录，控制界面参考 Just Player v0.197 的中心播放键与底部紧凑布局。
没有将 Just Player 播放实现或原生解码器编入当前主程序，旧源码保留于 module-player/src/main。
原项目及移植中的自有代码统一采用 Apache-2.0，允许按该许可商用。历史版本的「不允许商用」声明不适用于这些自有代码的现行发布。第三方组件和参考资料保留各自许可。

- Just Player 界面参考：https://github.com/moneytoo/Player/tree/v0.197 （Unlicense，原文见 JustPlayer-Unlicense.txt）。
- 实际播放引擎：AndroidX Media3 1.8.0，https://github.com/androidx/media （Apache-2.0）。
- AndroidX Core、DocumentFile：Apache-2.0，https://android.googlesource.com/platform/frameworks/support/ 。
- Media3 传递依赖按其独立许可提供；见 Apache-2.0.txt、Guava-NOTICE.txt、CheckerFramework-MIT.txt。
- ZIP 提供可更新的默认播放配置及许可，Java 代码随主程序；不包含原生解码器，格式依赖系统解码器。

简播放的在线歌词匹配使用 LRCLIB；联网仅在用户请求时进行。本地视频播放无需联网。
