# B 站下载功能的来源与许可

简应用 Android v0.7.1，2026-10-10。

- Web 二维码申请、轮询、登录状态及操作流程，根据用户提供的 BILIBILIAS 3.1.0 APK 静态分析核对后，使用 Java 和 Android API 重新实现。未将反编译 Java 文件或原 APK 原生程序库直接编入简应用，也不依赖 BILIBILIAS 作者服务器。分析材料在制作目录的 research/BILIBILIAS_3.1.0/。
- BiliClient.java 的 WBI 参数签名及 DASH 音视频解析，参考并改写 yt-dlp 的 Bilibili 提取器： https://github.com/yt-dlp/yt-dlp/blob/2026.08.19/yt_dlp/extractor/bilibili.py 。该源文件属于 yt-dlp，按 Unlicense 发布，许可全文在本目录 yt-dlp-Unlicense.txt。原始参考文件固定保存在制作目录 third-party/bili-reference/，用于核对。
- 二维码在本地使用现有 ZXing 3.5.3 生成，许可证参见 licenses/text-tools/。
- 媒体请求的浏览器标识及页面来源按 BILIBILIAS 3.1.0 APK 的请求流程核对；接口请求与媒体请求分别配置。`n- 下载使用 Android HTTPS API；音视频合并使用现有 FFmpegKit min 6.1.4，来源与许可证参见 licenses/ffmpeg/。
- YTDLnis 源码快照保留在制作目录 third-party/ytdlnis/ 供研究。本版没有将其完整下载运行时或 UI 编入应用，不包含 Python 或 yt-dlp 可执行运行时，也没有实现多站点下载。
- 当前仅处理 B 站普通投稿视频和单个分 P，仅使用接口向当前匿名或已登录用户返回的流；不提供 DRM、受限制内容绕过、直播、番剧、弹幕或字幕下载功能。

在源码目录查看 BiliActivity.java、BiliAccount.java、BiliClient.java、BiliDownload.java 可了解本版实现。登录信息仅加密保存在应用私有目录，退出登录会删除本机凭据。视频 URL 与登录信息不会写入应用日志。

