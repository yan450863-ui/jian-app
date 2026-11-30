# 文档编辑核心

使用 marktext-android 社区项目 v0.2.1 快照内的 Muya 编辑核心和中文词条；原件在 third-party/marktext-android/marktext-android-main/，压缩包 SHA-256 为 5A0CDE45A95927251F5E09EB8E5913F20A9D6BD894B1A369CA41683CC6A069D3。

并未嵌入整款 MarkText Android。简应用自己的桥接与界面维护在 frontend/documents/，文件读写与保存由 module-documents 的 Android 代码提供；构建后的页面、样式、字体和脚本随签名 ZIP 文档数据包分发，不通过网络下载。Android v0.12.0 的多标签、草稿存储、保存退出及原生标题目录由简应用维护；编辑引擎仍为 Muya。原件的 MIT 许可和字体许可保留在本目录，完整依赖源码在上述工程目录。

