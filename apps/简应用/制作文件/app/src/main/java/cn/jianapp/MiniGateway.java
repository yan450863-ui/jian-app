// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.UUID;

/** schema 3 package boundary. Activity launch remains an explicit returned PendingIntent. */
final class MiniGateway {
    static final String REPORT = "internal.report", RESOLVE = "internal.resolve";
    static final String LEGACY_READ = "internal.legacyRead", LEGACY_DONE = "internal.legacyDone";
    private MiniGateway() { }

    private static Bundle out(String code) {
        Bundle result = new Bundle();
        result.putInt("schemaVersion", 3);
        result.putString("code", code);
        return result;
    }

    // Only called by the host UID. Index reads and receipt writes stay in the
    // provider process, which owns the locks protecting both AtomicFiles.
    static Bundle internal(Context context, String method, String arg, Bundle extras) {
        try {
            if (REPORT.equals(method) && extras != null) {
                new MiniRunStore(context).update(arg, extras.getString("id"), extras.getInt("version"),
                        extras.getBoolean("preview"), extras.getString("state"), extras.getString("detail"));
                return out("ok");
            }
            boolean legacy = LEGACY_READ.equals(method) || LEGACY_DONE.equals(method);
            if (!PersonalModule.validId(arg) || (legacy ? extras == null : !RESOLVE.equals(method) || extras != null))
                return out("invalid_request");
            MiniStore store = new MiniStore(context);
            MiniStore.Entry entry = store.entry(arg);
            if (entry == null) return out("not_found");
            MiniStore.Record record = entry.current;
            if (!record.available()) return out("storage_error");
            record.info.requireRunnable();
            Bundle result = out("ok");
            boolean eligible = entry.legacyStorage && record.info.capabilities.contains("storage");
            if (legacy) {
                if (!eligible || record.version != extras.getInt("version") || !record.hash.equals(extras.getString("sha256")))
                    return out("version_conflict");
                if (LEGACY_DONE.equals(method)) store.imported(arg, record.version, record.hash);
                else result.putByteArray("snapshot", MiniLegacyStorage.read(context, arg));
                return result;
            }
            result.putBoolean("legacyStorage", eligible);
            result.putString("shareSpace", entry.shareSpace);
            result.putString("file", record.file.getAbsolutePath());
            result.putString("manifest", record.info.json);
            result.putString("sha256", record.hash);
            result.putInt("version", record.version);
            return result;
        } catch (MiniPackage.Failure failure) { return out(failure.code); }
        catch (IOException failure) { return out("storage_error"); }
    }

    static Bundle call(Context context, String method, String arg, Bundle extras) {
        try {
            // Turning off cross-app linking blocks new work. A trusted caller may
            // still read the receipt for a run that was already accepted.
            if (!"result3".equals(method)) {
                if (!MultiAppLinks.enabled(context)) return out("link_disabled");
                if (Build.VERSION.SDK_INT < 28) return out("android_unsupported");
            }
            MiniStore store = new MiniStore(context);
            if ("capabilities".equals(method)) {
                if (arg != null || extras != null) return out("invalid_request");
                Bundle result = out("ok");
                result.putStringArrayList("capabilities", new ArrayList<>(MiniPackage.SUPPORTED_CAPS));
                result.putInt("maxPackageBytes", MiniPackage.MAX);
                result.putInt("maxExpandedBytes", MiniPackage.EXPANDED);
                result.putInt("maxFiles", MiniPackage.FILES);
                result.putBoolean("preview", true);
                result.putBoolean("stream", true);
                result.putBoolean("result3", true);
                return result;
            }
            if ("list3".equals(method)) {
                if (arg != null || extras != null) return out("invalid_request");
                JSONArray modules = new JSONArray();
                for (MiniStore.Record record : store.list()) {
                    modules.put(new JSONObject().put("id", record.info.id).put("name", record.info.name)
                            .put("version", record.version).put("dataVersion", record.info.dataVersion)
                            .put("category", record.info.category).put("source", record.source)
                            .put("runnable", record.info.runnable() && record.available()));
                }
                Bundle result = out("ok");
                result.putString("modules", modules.toString());
                return result;
            }
            if ("inspect3".equals(method)) {
                if (!PersonalModule.validId(arg) || extras != null) return out("invalid_request");
                MiniStore.Record record = store.get(arg);
                if (record == null) return out("not_found");
                Bundle result = out("ok");
                result.putString("manifest", record.info.json);
                result.putString("sha256", record.hash);
                result.putString("source", record.source);
                result.putBoolean("runnable", record.info.runnable() && record.available());
                result.putInt("version", record.version);
                return result;
            }
            if ("check3".equals(method)) {
                if (extras == null) return out("invalid_request");
                try (MiniPackage staged = stage(context, arg, extras)) {
                    Bundle result = out("ok");
                    result.putString("manifest", staged.info.json);
                    result.putString("sha256", staged.hash);
                    result.putInt("version", staged.info.version);
                    return result;
                }
            }
            if ("preview3".equals(method)) return preview(context, arg, extras);
            if ("install3".equals(method)) return install(context, store, arg, extras);
            if ("export3".equals(method)) {
                if (!PersonalModule.validId(arg) || extras != null) return out("invalid_request");
                MiniStore.Record record = store.get(arg);
                if (record == null) return out("not_found");
                MiniStore.verify(record);
                if (!MultiAppLinks.enabled(context)) return out("link_disabled");
                ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(record.file,
                        ParcelFileDescriptor.MODE_READ_ONLY);
                Bundle result = out("ok");
                result.putParcelable("package", descriptor);
                result.putString("sha256", record.hash);
                result.putLong("size", descriptor.getStatSize());
                return result;
            }
            if ("result3".equals(method)) {
                if (arg == null || extras != null) return out("invalid_request");
                JSONObject record = new MiniRunStore(context).get(arg);
                if (record == null) return out("not_found");
                Bundle result = out("ok");
                result.putString("id", record.getString("id"));
                result.putString("state", record.getString("state"));
                result.putString("detail", record.optString("detail", ""));
                result.putInt("version", record.getInt("version"));
                result.putLong("updatedAt", record.getLong("updatedAt"));
                result.putBoolean("preview", record.optBoolean("preview", false));
                return result;
            }
            if ("open3".equals(method)) {
                if (!PersonalModule.validId(arg) || extras != null) return out("invalid_request");
                MiniStore.Record record = store.get(arg);
                if (record == null) return out("not_found");
                if (!record.available()) return out("storage_error");
                record.info.requireRunnable();
                return prepareLaunch(context, record.info, record.hash, null);
            }
            return out("unsupported_method");
        } catch (MiniPackage.Failure failure) {
            Bundle result = out(failure.code);
            result.putString("detail", failure.getMessage());
            return result;
        } catch (MiniStore.Conflict conflict) {
            Bundle result = out("version_conflict");
            result.putString("detail", conflict.getMessage());
            return result;
        } catch (Exception failure) {
            Bundle result = out("storage_error");
            result.putString("detail", "小应用文件暂不可用，请重试");
            return result;
        } finally {
            // A rejected request may return before stage() takes ownership of its Binder copy.
            if (extras != null && ("check3".equals(method) || "preview3".equals(method) || "install3".equals(method))) {
                try {
                    Object received = extras.getParcelable("package");
                    if (received instanceof ParcelFileDescriptor pfd) pfd.close();
                } catch (IOException | RuntimeException ignored) { }
            }
        }
    }

    private static Bundle prepareLaunch(Context context, MiniPackage.Info info, String hash, File preview) throws IOException {
        if (!MultiAppLinks.enabled(context)) throw new MiniPackage.Failure("link_disabled", "多应用联通已关闭");
        String runId = UUID.randomUUID().toString();
        Intent intent = MiniPackageRunActivity.intent(context, info.id)
                .setData(Uri.parse("jianapp://run/" + runId)).putExtra("runId", runId)
                .putExtra("version", info.version).putExtra("sha256", hash);
        if (preview != null) intent.putExtra("preview", true).putExtra("file", preview.getAbsolutePath());
        PendingIntent token = launch(context, intent, runId.hashCode());
        try { new MiniRunStore(context).create(runId, info.id, info.version, preview != null); }
        catch (IOException failure) { token.cancel(); throw failure; }
        Bundle result = out("ok");
        result.putString("runId", runId);
        result.putParcelable("launch", token);
        return result;
    }

    private static Bundle preview(Context context, String id, Bundle extras) throws Exception {
        if (extras == null) return out("invalid_request");
        MiniPackage staged = stage(context, id, extras);
        File preview = null;
        try {
            File dir = MiniPackage.directory(context);
            // Unsent launch tokens do not get an Activity.onDestroy callback.
            long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
            File[] abandoned = dir.listFiles((parent, name) -> isPreviewName(name));
            if (abandoned != null) for (File old : abandoned) {
                if (old.isFile() && old.lastModified() < cutoff) old.delete();
            }
            preview = new File(dir, "preview-" + UUID.randomUUID() + ".jianapp");
            java.nio.file.Files.move(staged.file.toPath(), preview.toPath());
            return prepareLaunch(context, staged.info, staged.hash, preview);
        } catch (Exception failure) {
            if (preview != null) preview.delete();
            throw failure;
        } finally { staged.close(); }
    }

    static boolean isPreviewName(String name) {
        return name.matches("preview-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jianapp");
    }

    private static Bundle install(Context context, MiniStore store, String id, Bundle extras) throws Exception {
        if (extras == null || !PersonalModule.validId(id)) return out("invalid_request");
        if (!extras.getBoolean("confirmed", false)) return out("confirmation_required");
        int expected = extras.getInt("expectedVersion", -1);
        if (expected < 0 || expected >= 999999) return out("invalid_request");
        try (MiniPackage staged = stage(context, id, extras)) {
            MiniStore.Install saved;
            synchronized (PersonalModuleStore.LOCK) {
                if (!MultiAppLinks.enabled(context)) return out("link_disabled");
                if (new PersonalModuleStore(context).get(id) != null) return out("source_conflict");
                saved = store.install(staged, "sugardot", expected, true);
            }
            MiniStore.Record installed = saved.record();
            Bundle result = out(saved.changed() ? "ok" : "already_saved");
            result.putString("id", installed.info.id);
            result.putString("name", installed.info.name);
            result.putString("sha256", installed.hash);
            result.putInt("version", installed.version);
            result.putInt("dataVersion", installed.info.dataVersion);
            return result;
        }
    }

    private static PendingIntent launch(Context context, Intent intent, int requestCode) {
        Bundle options = null;
        if (Build.VERSION.SDK_INT >= 35) {
            options = ActivityOptions.makeBasic()
                    .setPendingIntentCreatorBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle();
        }
        return PendingIntent.getActivity(context, requestCode, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT, options);
    }

    private static MiniPackage stage(Context context, String id, Bundle extras) throws Exception {
        if (!MultiAppLinks.enabled(context))
            throw new MiniPackage.Failure("link_disabled", "多应用联通已关闭");
        ParcelFileDescriptor descriptor = extras.getParcelable("package");
        if (descriptor == null) throw new MiniPackage.Failure("invalid_request", "缺少工程文件");
        String hash = extras.getString("sha256");
        try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
            if (!PersonalModule.validId(id) || hash == null || !hash.matches("[0-9a-f]{64}"))
                throw new MiniPackage.Failure("invalid_request", "请提供程序标识和完整摘要");
            java.io.FileDescriptor fd = descriptor.getFileDescriptor();
            android.system.StructStat stat = Os.fstat(fd);
            if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_size < 1 ||
                    (Build.VERSION.SDK_INT >= 30 && (Os.fcntlInt(fd, OsConstants.F_GETFL, 0)
                            & OsConstants.O_ACCMODE) != OsConstants.O_RDONLY))
                throw new MiniPackage.Failure("invalid_request", "请传入只读的本地工程文件");
            MiniPackage.require(stat.st_size <= MiniPackage.MAX, "limit_exceeded", "安装包不能超过 16 MiB");
            MiniPackage staged = MiniPackage.stage(context, input, hash);
            if (!id.equals(staged.info.id)) {
                staged.close();
                throw new MiniPackage.Failure("invalid_request", "工程标识与清单不一致");
            }
            if (!MultiAppLinks.enabled(context)) {
                staged.close();
                throw new MiniPackage.Failure("link_disabled", "多应用联通已关闭");
            }
            return staged;
        }
    }
}
