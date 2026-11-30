# FFmpegKit / FFmpeg sources and licenses

The video feature dynamically uses the unmodified LGPL min build:
- Maven: io.github.jamaismagic.ffmpeg:ffmpeg-kit-main-min-16kb:6.1.4
- https://repo.maven.apache.org/maven2/io/github/jamaismagic/ffmpeg/ffmpeg-kit-main-min-16kb/6.1.4/
- AAR SHA-256: 9F7BBF88628A8C0C5B30063E545C25D78183971EB088635CA11D1112950F3518
- Runtime tested FFmpeg version: n6.1.4.
- Fork: https://github.com/JamaisMagic/ffmpeg-kit-16KB
- Build source snapshot: tag ffmpeg-kit-android-min-2026-01-27T12-15-17, commit 35e92da3b02af89272f1d623c58ac0c3cf9dfc2c. This is the dated min-build snapshot; byte-for-byte reproducibility of the published AAR has not been established.
- Upstream FFmpeg source: https://ffmpeg.org/releases/ffmpeg-6.1.4.tar.xz
- Smart Exception 0.2.1 Java/common: BSD-3-Clause, https://github.com/tanersener/smart-exception ; matching binary and source JARs are retained from Maven Central.

The AAR license and CPU features notices, GNU GPL v3 (referenced by LGPL v3), and Smart Exception license accompany this file. No FFmpeg or FFmpegKit source modifications were made.

The project source distribution retains these artifacts and source archives under 制作文件/third-party/ffmpeg/. The exact published Java sources are in the corresponding sources.jar. Source URLs are supplied for access to upstream build scripts and native sources.

To rebuild with a modified engine, replace the local AAR in that directory and build the Android project using Java 17 / Gradle 8.10.2. The app source is provided in 制作文件/app. A personal signing key may be used for a separately installed build; the original private signing key is not needed to build the source. Do not publish the original signing materials.
