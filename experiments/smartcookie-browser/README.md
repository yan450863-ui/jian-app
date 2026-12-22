# 简浏览器 2.42 | Jian Browser 2.42

简浏览器是一款基于 GeckoView 的 Android 浏览器。可以独立使用，也能与简应用协作。常用功能包括网页翻译、广告拦截、书签分类、离线阅读、视频试看和下载。

A standalone Android browser built on GeckoView with page translation, ad blocking, bookmark folders, offline reading, video previews and downloads.

**Android 8.0+ · ARM64 · versionCode 67**

自 2.24 起仅发行 ARM64 手机版本，历史 x86_64 包保留在旧版发行中。Public releases from 2.24 target ARM64 phones only; historical x86_64 packages remain in older releases.

[ARM64 手机 APK / Phone APK](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.42/jian-browser-2.42-arm64.apk) · [SHA-256](https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.42/SHA256.txt) · [发行说明 / Release notes](https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.42) · [在线更新清单 / Update index](https://raw.githubusercontent.com/yan450863-ui/jian-app/main/updates/browser.json)

## 2.42 使用指南 / Quick start

从 2.30 升级后，网页底栏可以按需显示视频资源。长按网页空白处打开工具箱，长按文字或图片则显示与内容相关的操作。

- **视频**　点菜单里的「嗅探资源」开启识别。长按该按钮查看结果。应用进入后台后自动关闭嗅探。支持的 HLS 视频可选画质、试看和下载。试看缓存上限为 2 GiB，完全退出应用时清理，已下载的文件保留。
- **网页操作**　选中文字后可主动用谷歌翻译，选中的内容会发送给 Google。选中完整网址可在新标签页或后台打开。长按图片可保存图像。
- **书签**　保存前可改标题、网址和文件夹。支持 HTML 书签导入导出，书签、历史和标签页使用统一搜索栏。
- **浏览设置**　可申请设为默认浏览器。点按广告拦截或网页翻译切换状态，长按进入设置。

同签名版本可覆盖安装。建议升级前备份重要书签。不同网站提供的画质和媒体格式各异，直播、加密流和独立音轨的下载受限。

## Jian Browser 2.42

Enable media detection from the menu and hold the same button to inspect results. Detection switches off when the app enters the background. Preview supported HLS streams, choose a resolution and save videos. Exiting the app clears the 2 GiB preview cache and keeps downloaded files.

Hold empty page space for tools, select a URL to open it in another tab, or choose Google Translate to send selected text to Google. Edit bookmark titles, URLs and folders before saving. Settings now includes a default browser request.

## 看图了解常用场景 / Common tasks at a glance

以下截图来自早期版本，菜单位置以当前版本为准。Screenshots show earlier versions.

<table>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/screenshots/home-2.23.png" alt="简浏览器主页：搜索栏、搜索引擎和快捷方式" width="300">
      <p><strong>搜索或打开网页</strong><br>从首页输入关键词或网址，也可添加常用网站快捷方式。<br>Search or enter a web address from the home page, or add a shortcut to a frequently used site.</p>
    </td>
    <td width="50%" valign="top">
      <img src="docs/screenshots/main-menu-layout.png" alt="简浏览器主菜单：书签、历史、下载、翻译和隐私模式" width="300">
      <p><strong>找到常用工具</strong><br>从主菜单进入书签、历史、下载、翻译和隐私浏览。<br>Open bookmarks, history, downloads, translation, and private browsing from the main menu.</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/screenshots/find-in-page.png" alt="简浏览器页内查找：显示匹配次数与上一处、下一处按钮" width="300">
      <p><strong>在长网页里找内容</strong><br>搜索关键词，并逐处查看匹配位置。<br>Search a long page for a word and move between matches.</p>
    </td>
    <td width="50%" valign="top">
      <img src="docs/screenshots/video.png" alt="简浏览器中的网页视频及播放控件" width="300">
      <p><strong>在网页中观看视频</strong><br>网页视频留在浏览器内播放；可从媒体嗅探打开 M3U8 独立播放器。可定位点播支持前后跳 10 秒及画中画。<br>Play web video in the browser. Open detected M3U8 media in the standalone player; seekable on-demand streams support 10-second skips and picture-in-picture.</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/screenshots/keep-alive-2.23.png" alt="长按开启保活后，普通网页标签显示绿色边框" width="300">
      <p><strong>保留常用标签</strong><br>长按选择保持运行或允许休眠，绿框标记保活标签。<br>Long-press a tab to keep it running or allow suspension. A green outline shows kept tabs.</p>
    </td>
    <td width="50%" valign="top">
      <img src="docs/screenshots/native-hls-2.23.png" alt="独立 M3U8 播放器播放来源保护的演示视频" width="300">
      <p><strong>打开嗅探到的视频</strong><br>独立播放器沿用实际来源读取清单和分片。<br>The native player forwards the captured source to the playlist and media segments.</p>
    </td>
  </tr>
</table>

首页、保活和独立播放器来自 2.23；主菜单来自本版承接的 2.22 排版候选，查找和网页视频保留 2.21 功能示例。均为 Android x86_64 演示内容，视频使用 MDN CC0 素材。Home, keep-alive, and native-player images are from 2.23; the menu shows the retained 2.22 layout candidate. Find and web-video images remain 2.21 feature examples. All use demo content on Android x86_64, including an MDN CC0 video.

## 功能 / Features

在「网页工具 → 浏览空间」切换通用、专用 AI、个人、工作或临时空间。各空间分开存放 Cookie 和本地网站数据。离开临时空间时会关闭标签并开始清理数据。网站仍可看到网络地址和设备信息。

搭配[糖点 3.1.14](https://github.com/yan450863-ui/SugarDot/releases/tag/v3.1.14)，可在指令中指定专用 AI 空间或通用空间，也可以等糖点显示选择卡。点浏览器里的「查看糖点任务」即可预览或接管网页。

Open **Page tools → Browsing spaces** to switch between General, Dedicated AI, Personal, Work and Temporary. Each keeps its own cookies and site storage. Leaving Temporary closes its tabs and starts clearing site data. Websites can still see your IP address and device information. With SugarDot 3.1.14, specify General or Dedicated AI in the request or choose when prompted. Use the task bar to preview or take over the page.





- **更新：** 每天自动检查一次 GitHub，有适用新版才提醒；关于页可手动检查或打开发行页。下载后校验，由用户确认安装。**Updates:** a daily foreground check prompts for compatible releases. Check manually or open GitHub from About; downloads are verified before user-confirmed installation.
- **网页浏览：** GeckoView 内核、搜索引擎切换、快捷方式、书签、历史、下载、阅读模式与离线阅读。**Browse:** GeckoView, selectable search engines, shortcuts, bookmarks, history, downloads, reader mode, and offline reading.
- **下载：** 下载前编辑名称，完成后同步重命名文件和记录并支持中断恢复，失败状态区分原因；嗅探传递媒体类型与实际来源，未完成任务跨进程保留来源。无后缀未加密 HLS 交接需简应用 1.7.9 或更新版本。**Downloads:** edit names before downloading, rename completed files and records together with interruption recovery, show failure categories, and preserve detected MIME and source metadata, including sources for unfinished downloads across process restarts. Extensionless unencrypted HLS handoffs require Jian App 1.7.9 or later.
- **标签保活：** 长按普通网页标签设置保持运行，列表和网格以绿框显示，重启后保留选择；防止浏览器主动休眠，不保证 Android 进程常驻。**Keep tabs running:** long-press a normal web tab to exclude it from browser suspension. Green outlines and choices persist across browser restarts; Android can still reclaim the process.
- **页面工具：** 网页翻译、页内查找、站点信息、跟踪保护，以及普通与隐私标签。**Page tools:** translation, find in page, site information, tracking protection, and normal or private tabs.
- **媒体：** 媒体嗅探可查找页面媒体；独立 M3U8 播放器提供可用的清晰度、字幕和音轨选项、画中画，以及可定位点播的前后跳转。来源是否提供这些选项取决于网页和媒体流；独立播放器向清单和分片传递实际嗅探到的 Referer。**Media:** detect page media and open M3U8 streams in a standalone player with available quality, subtitle and audio-track options, picture-in-picture, and seeking for on-demand streams. Options depend on the source. The native player forwards the captured Referer to playlists and segments.
- **配套联通：** 浏览器可独立使用。需要跨应用协作时，需兼容版本、匹配签名和用户授权。**Companion apps:** the browser works on its own; cross-app features require compatible builds, matching signatures, and user authorization.

## 安装与升级 / Install and update

2.42 沿用 SugarDot 2.7.0 发行证书，可覆盖同签名的 2.19 至 2.41。普通浏览时每天自动检查 GitHub，发现新版弹窗提示；也可进入「设置 → 关于 → 检查更新」或「GitHub 更新」。不同证书的历史包不能原位升级；切换前请备份可导出的数据。安装包和校验值见上方链接。

Version 2.42 uses the SugarDot 2.7.0 release certificate and can upgrade same-signed 2.19–2.41 builds in place. A daily foreground check prompts for new releases. Use **Settings → About → Check for updates** or **GitHub updates** at any time. Differently signed builds cannot be upgraded in place. Back up exportable data before switching; download links and checksums are above.

### 配套应用 / Companion apps

- [简应用 1.7.9 / Jian App 1.7.9](https://github.com/yan450863-ui/jian-app/releases/tag/app-v1.7.9)：简下载器可接收浏览器交接的支持下载。Jian Downloader can receive supported browser download handoffs.
- [SugarDot 正式下载 / SugarDot official download](https://github.com/yan450863-ui/SugarDot/releases/latest)：Android AI Agent。An Android AI agent.

## 构建 / Build

需要 JDK 17、Android SDK 37.2 和 SDK Build-Tools 37.0.0。本工程附带 Gradle 9.6.0 Wrapper，依赖从已配置的公开仓库下载。 请克隆完整仓库，保留 apps 下的共享下载、播放和 FFmpeg 依赖。Clone the whole repository to include shared media sources and FFmpeg dependencies.

Use JDK 17, Android SDK 37.2, and SDK Build-Tools 37.0.0. The included Gradle 9.6.0 wrapper resolves dependencies from the configured public repositories.

```sh
./gradlew :app:assembleDebug
```

Windows: `gradlew.bat :app:assembleDebug`. Debug APKs for ARM64 and x86_64 are generated in `app/build/outputs/apk/debug/`. Local builds use your own signing key and cannot overwrite packages signed with a different key.

## 许可 / License

本项目基于 [SmartCookieWeb Preview](https://github.com/CookieJarApps/SmartCookieWeb-Preview/tree/0da126c0dff9b39dc82704f3a6ee1477fe9fdd8b)。上游文件及其修改适用 [MPL-2.0](LICENSE)；独立编写的简浏览器代码适用 [Apache-2.0](LICENSE-APACHE-2.0.txt)。第三方组件保留各自许可与公告。

This project is based on [SmartCookieWeb Preview](https://github.com/CookieJarApps/SmartCookieWeb-Preview/tree/0da126c0dff9b39dc82704f3a6ee1477fe9fdd8b). Upstream files and modifications to them remain under [MPL-2.0](LICENSE); independently authored Jian Browser code is under [Apache-2.0](LICENSE-APACHE-2.0.txt). Third-party components retain their own licenses and notices.

[依赖版本 / Dependency versions](DEPENDENCIES.md) · [第三方许可与源码 / Third-party notices and source](../../THIRD_PARTY.md)

