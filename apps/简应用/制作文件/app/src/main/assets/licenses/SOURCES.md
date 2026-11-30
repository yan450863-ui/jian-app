# LibreOffice engine provenance

- Upstream: https://github.com/LibreOffice/core/tree/libreoffice-26.2.6.3
- Source tag: `libreoffice-26.2.6.3`.
- Android package listing, linked by LibreOffice's official download page: https://f-droid.org/packages/org.documentfoundation.libreoffice/
- arm64 APK: https://f-droid.org/repo/org.documentfoundation.libreoffice_131.apk
- x86_64 APK (test/emulator): https://f-droid.org/repo/org.documentfoundation.libreoffice_129.apk
- Matching source tarball: https://f-droid.org/repo/org.documentfoundation.libreoffice_131_src.tar.gz
- Build metadata: https://gitlab.com/fdroid/fdroiddata/-/blob/master/metadata/org.documentfoundation.libreoffice.yml
- Official distribution page: https://www.libreoffice.org/download-other/

The APK's native `lib/<abi>/*.so` and all `assets/` files must remain from the same version. Copy the libraries to `app/src/main/jniLibs/<abi>/` and assets to `app/src/main/assets/`. Do not overwrite the added `share/registry/data/jian-security.xcu` file. Preserve APK-provided license/notice assets.

The four `org.libreoffice.kit` Java files are taken from:
`android/Bootstrap/src/org/libreoffice/kit/` at the exact tag above.
They carry MPL-2.0 notices. `LibreOfficeKit.java` is modified to accept an application Context and private engine directory, fail explicitly on initialization error, and disable stdout/stderr redirection. JNI method names and signatures are unchanged. The other three Java files are unmodified upstream files.

`COPYING.MPL` and `COPYING` are unmodified license texts from the same upstream tag. The project contains multiple licensing notices; these two texts alone do not replace the notices for all bundled libraries and fonts. Distributions must retain the original binary-package notices and provide the covered source, including modified MPL files, as required by the applicable licenses. Upstream source availability is recorded above; no LibreOffice trademark or application icon is reused for the app identity.

## Runtime requirements

- Android API 21 or later, with an ABI for which matching native libraries are bundled.
- Extract all native libraries at install time (`useLegacyPackaging true` / `extractNativeLibs true`); do not strip or rename JNI classes/members.
- Keep assets in the base APK, with upstream engine assets uncompressed (`noCompress`), because the native code memory-maps the APK. Avoid ABI/asset split delivery for this first build.
- Runtime copies only `assets/unpack/` to `files/libreoffice-26.2.6.3/`, preserving relative paths. All other resources remain accessible through the native `/assets` virtual filesystem.
- The adapter patches the upstream font-cache path, includes bundled fonts, and maps the engine's `lib` directory to Android's `nativeLibraryDir`.
- Run `convert` on a background executor. Progress callbacks run on that executor. Input must be a local private copy ending `.doc` or `.docx`; output must not already exist.
- Word conversion uses local document-picker grants and does not need broad storage permissions. Since v0.7.0 the app has INTERNET for the separate Bilibili tool; the conversion engine uses a deliberately unavailable loopback proxy via environment and `share/registry/data/jian-network.xcu`, retaining local document handling. Remote document resources are not guaranteed to display.
- An encrypted or unsupported document reports a failure. Font substitution and layout differences from Microsoft Word remain possible.

## Implementation references

- Bootstrap: https://github.com/LibreOffice/core/blob/libreoffice-26.2.6.3/android/Bootstrap/src/org/libreoffice/kit/LibreOfficeKit.java
- Native initialization: https://github.com/LibreOffice/core/blob/libreoffice-26.2.6.3/sal/android/libreofficekit-jni.c
- Asset/RC generation: https://github.com/LibreOffice/core/blob/libreoffice-26.2.6.3/android/source/build.gradle
- Native document loading defaults (NEVER_EXECUTE macros for Viewer builds): https://github.com/LibreOffice/core/blob/libreoffice-26.2.6.3/desktop/source/lib/init.cxx
- Security configuration keys: https://github.com/LibreOffice/core/blob/libreoffice-26.2.6.3/officecfg/registry/schema/org/openoffice/Office/Common.xcs

Reusing these prebuilt libraries avoids a native Linux/NDK rebuild, but is not an officially supported Android Maven SDK. Device/emulator validation is required before claiming conversion works.
