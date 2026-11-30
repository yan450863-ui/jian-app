package com.simpleplayer.app;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Explicit, user-selected JSON backup for player preferences, scanned library,
 * recent item and selected online lyrics.
 *
 * The store never reads another application's private storage and never
 * exports or recreates Android URI grants. Imported local URIs are reported as
 * requiring user re-selection.
 */
public final class PlayerBackupStore {
    static final String FORMAT = "jian-player-backup";
    static final int SCHEMA_VERSION = 1;

    private static final int MAX_BACKUP_BYTES = 24 * 1024 * 1024;
    private static final int MAX_TRANSACTION_BYTES = 64 * 1024 * 1024;
    private static final int MAX_LIBRARY_ITEMS = 10_000;
    private static final int MAX_LYRICS_ITEMS = 1_000;
    private static final int MAX_LYRICS_FILE_BYTES = 256 * 1024;
    private static final int MAX_LYRICS_TOTAL_BYTES = 4 * 1024 * 1024;
    private static final int MAX_URI_CHARS = 16 * 1024;
    private static final int MAX_METADATA_CHARS = 4 * 1024;
    private static final int MAX_LYRICS_CHARS = 100_000;

    private static final String SETTINGS_VIDEO = "video_playback";
    private static final String SETTINGS_MUSIC = "music_playback";
    private static final String SETTINGS_RECENT = "simple_player_recent";
    private static final String LIBRARY_FILE = "music_library.json";
    private static final String BACKUP_DIR = "player-backup";
    private static final String MARKER_FILE = "transaction.json";
    private static final String SNAPSHOT_FILE = "snapshot.json";
    private static final String LAST_IMPORT_FILE = "last-import.json";
    private static final String LAST_IMPORT_NEXT_FILE = "last-import.next.json";
    private static final String EXPORT_TEMP_FILE = "export-temp.json";

    private static final String[] VIDEO_USER_KEYS = {
            "backgroundPlay", "normalSpeed", "holdSpeed", "jumpSeconds", "aspectMode"
    };
    private static final String[] VIDEO_FULL_KEYS = {
            "backgroundPlay", "normalSpeed", "holdSpeed", "jumpSeconds", "aspectMode",
            "migrated", "fitDefaultApplied"
    };
    private static final String[] MUSIC_USER_KEYS = {
            "backgroundPlay", "normalSpeed", "repeatMode"
    };
    private static final String[] MUSIC_FULL_KEYS = {
            "backgroundPlay", "normalSpeed", "repeatMode", "migrated"
    };

    private static final Pattern LYRICS_FILE_PATTERN =
            Pattern.compile("lyrics-[0-9a-f]{32}\\.json");

    // MusicCatalog load/replaceSource already synchronize on this monitor.
    private static final Object LOCK = MusicCatalog.class;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "player-backup-io");
                thread.setDaemon(true);
                return thread;
            });

    private PlayerBackupStore() {
    }

    /**
     * Starts recovery of an interrupted import on the store's I/O thread.
     * This method returns immediately and is safe to call from an entry Activity.
     */
    public static void recoverPending(Context context) {
        Context app = context.getApplicationContext();
        IO.execute(() -> {
            try {
                RecoveryResult result;
                synchronized (LOCK) {
                    result = recoverPendingLocked(app);
                }
                if (result.recovered) {
                    toast(app, result.conflicts == 0
                            ? "已恢复上次未完成的数据导入"
                            : "已恢复上次未完成的数据导入，保留了 " + result.conflicts
                                    + " 项后续修改");
                }
            } catch (Exception error) {
                toast(app, "检测到未完成导入，但自动恢复失败；现有数据未被清空");
            }
        });
    }

    static void runBackground(Runnable runnable) {
        IO.execute(runnable);
    }

    static RecoveryResult recoverPendingNow(Context context) throws IOException {
        synchronized (LOCK) {
            return recoverPendingLocked(context.getApplicationContext());
        }
    }

    static void exportTo(Context context, Uri destination) throws IOException {
        if (destination == null || !"content".equalsIgnoreCase(destination.getScheme())) {
            throw new IOException("导出位置无效");
        }
        synchronized (LOCK) {
            if (hasPendingTransaction(context)) {
                throw new IOException("存在未完成导入事务，请先重新打开本页完成恢复");
            }
            byte[] data = createBackup(context).getBytes(StandardCharsets.UTF_8);
            if (data.length > MAX_BACKUP_BYTES) {
                throw new IOException("备份超过大小上限");
            }

            File temp = new File(backupDirectory(context), EXPORT_TEMP_FILE);
            try {
                writeAtomic(temp, data);
                ContentResolver resolver = context.getContentResolver();
                OutputStream output = resolver.openOutputStream(destination, "wt");
                if (output == null) {
                    throw new IOException("无法写入所选位置");
                }
                try (OutputStream stream = output) {
                    stream.write(data);
                    stream.flush();
                }
            } finally {
                new AtomicFile(temp).delete();
            }
        }
    }

    static BackupData readBackup(Context context, Uri source) throws IOException {
        if (source == null || !"content".equalsIgnoreCase(source.getScheme())) {
            throw new IOException("请通过系统文件选择器选择 JSON 备份");
        }
        try (InputStream input = context.getContentResolver().openInputStream(source)) {
            if (input == null) {
                throw new IOException("无法读取所选备份");
            }
            byte[] bytes = readBounded(input, MAX_BACKUP_BYTES);
            return parseBackup(decodeUtf8Strict(bytes));
        }
    }

    static Preview preview(BackupData data) {
        Set<String> localUris = new LinkedHashSet<>();
        for (Track track : data.library) {
            if (isLocalUri(track.uri)) {
                localUris.add(track.uri);
            }
        }
        if (!data.recent.uri.isEmpty() && isLocalUri(data.recent.uri)) {
            localUris.add(data.recent.uri);
        }
        return new Preview(data, localUris.size());
    }

    static ImportResult importBackup(Context context, BackupData data, boolean replaceSettings) {
        synchronized (LOCK) {
            try {
                if (hasPendingTransaction(context)) {
                    return ImportResult.failure(
                            "存在未完成导入事务，本次没有修改任何数据；请先重新打开本页完成恢复");
                }

                SettingsFull baselineSettings = currentSettings(context);
                List<Track> baselineLibrary = loadCurrentLibrary(context);
                Recent baselineRecent = currentRecent(context);

                SettingsFull expectedSettings = replaceSettings
                        ? settingsFromBackup(baselineSettings, data)
                        : baselineSettings;
                List<Track> expectedLibrary = mergeLibrary(baselineLibrary, data.library);
                Recent expectedRecent = baselineRecent.uri.isEmpty()
                        ? data.recent : baselineRecent;
                List<LyricsRecord> addedLyrics = missingLyrics(context, data.lyrics);

                boolean settingsChanged = !sameSettings(baselineSettings, expectedSettings);
                boolean libraryChanged = !sameTracks(baselineLibrary, expectedLibrary);
                boolean recentChanged = !sameRecent(baselineRecent, expectedRecent);

                int libraryAdded = expectedLibrary.size() - baselineLibrary.size();
                int lyricsAdded = addedLyrics.size();
                boolean recentImported = !sameRecent(baselineRecent, expectedRecent);
                int reauthCount = countLocalUris(
                        expectedLibrary.subList(baselineLibrary.size(), expectedLibrary.size()),
                        recentImported ? expectedRecent : Recent.empty());

                if (!settingsChanged && !libraryChanged && !recentChanged && lyricsAdded == 0) {
                    return ImportResult.success(0, 0, false, false, 0, 0);
                }
                if (!sameTracks(loadCurrentLibrary(context), baselineLibrary)) {
                    return ImportResult.failure(
                            "音乐库正在被其他播放器页面修改，本次没有写入");
                }

                Snapshot snapshot = new Snapshot(
                        UUID.randomUUID().toString(),
                        baselineSettings,
                        expectedSettings,
                        baselineLibrary,
                        expectedLibrary,
                        baselineRecent,
                        expectedRecent,
                        addedLyrics);
                byte[] snapshotBytes = beginTransaction(context, snapshot);

                try {
                    if (settingsChanged) {
                        applySettings(context, expectedSettings);
                    }
                    if (libraryChanged) {
                        if (!sameTracks(loadCurrentLibrary(context), baselineLibrary)) {
                            throw new IOException("音乐库正在被其他播放器页面修改");
                        }
                        writeLibrary(context, expectedLibrary);
                        if (!sameTracks(loadCurrentLibrary(context), expectedLibrary)) {
                            throw new IOException("音乐库写入后校验失败");
                        }
                    }
                    if (recentChanged) {
                        applyRecent(context, expectedRecent);
                    }
                    for (LyricsRecord record : addedLyrics) {
                        writeLyrics(context, record);
                    }
                    writeAtomic(new File(backupDirectory(context), LAST_IMPORT_NEXT_FILE),
                            snapshotBytes);
                    markCommitted(context, snapshot.transactionId);
                    promoteLastImport(context, snapshot.transactionId);
                    cleanupTransaction(context);
                    return ImportResult.success(
                            libraryAdded, lyricsAdded, settingsChanged,
                            recentImported, reauthCount, 0);
                } catch (Exception applyError) {
                    discardPendingUndo(context);
                    int conflicts = 0;
                    String rollbackError = null;
                    try {
                        conflicts = rollbackSnapshot(context, snapshot);
                    } catch (Exception error) {
                        rollbackError = error.getMessage();
                    }
                    if (rollbackError == null) {
                        cleanupTransaction(context);
                        return ImportResult.failure(
                                "导入未完成，已回滚；保留了 " + conflicts
                                        + " 项后续修改，现有数据未被清空");
                    }
                    return ImportResult.failure(
                            "导入未完成，自动回滚也未全部完成；数据未被清空，请重新打开播放器恢复");
                }
            } catch (Exception error) {
                String message = error.getMessage();
                return ImportResult.failure(
                        message == null || message.trim().isEmpty()
                                ? "导入失败，现有数据未被清空"
                                : "导入失败：" + message + "；现有数据未被清空");
            }
        }
    }

    static boolean hasUndoSnapshot(Context context) {
        File file = new File(new File(context.getFilesDir(), BACKUP_DIR), LAST_IMPORT_FILE);
        return file.exists() || new File(file.getPath() + ".bak").exists();
    }

    static UndoResult undoLastImport(Context context) {
        synchronized (LOCK) {
            if (hasPendingTransaction(context)) {
                return UndoResult.failure(
                        "存在未完成导入事务，本次没有撤销；请先重新打开本页完成恢复");
            }
            File directory = new File(context.getFilesDir(), BACKUP_DIR);
            File last = new File(directory, LAST_IMPORT_FILE);
            File next = new File(directory, LAST_IMPORT_NEXT_FILE);
            if (!last.exists() && !new File(last.getPath() + ".bak").exists()) {
                new AtomicFile(next).delete();
                return UndoResult.failure("没有可撤销的上次导入");
            }
            if (next.exists() || new File(next.getPath() + ".bak").exists()) {
                new AtomicFile(next).delete();
            }
            try {
                Snapshot snapshot = parseSnapshot(
                        readJsonAtomic(last, MAX_TRANSACTION_BYTES));
                int conflicts = rollbackSnapshot(context, snapshot);
                new AtomicFile(last).delete();
                return UndoResult.success(conflicts);
            } catch (Exception error) {
                String message = error.getMessage();
                return UndoResult.failure(
                        message == null || message.trim().isEmpty()
                                ? "撤销失败，可撤销快照已保留"
                                : "撤销失败：" + message + "；可撤销快照已保留");
            }
        }
    }

    private static boolean hasPendingTransaction(Context context) {
        File directory = new File(context.getFilesDir(), BACKUP_DIR);
        File marker = new File(directory, MARKER_FILE);
        return marker.exists() || new File(marker.getPath() + ".bak").exists();
    }

    private static String createBackup(Context context) throws IOException {
        JSONObject root = new JSONObject();
        try {
            root.put("format", FORMAT);
            root.put("schemaVersion", SCHEMA_VERSION);
            root.put("exportedAt", Instant.now().toString());

            JSONObject settings = new JSONObject();
            settings.put("video", userVideoSettings(context));
            settings.put("music", userMusicSettings(context));
            root.put("settings", settings);
            root.put("library", tracksToJson(loadCurrentLibrary(context)));
            Recent recent = currentRecent(context);
            root.put("recent", recentToJson(recent));

            List<LyricsRecord> lyrics = loadCurrentLyrics(context);
            if (!lyrics.isEmpty()) {
                root.put("lyrics", lyricsToJson(lyrics));
            }
        } catch (JSONException error) {
            throw new IOException("无法生成备份 JSON", error);
        }
        try {
            return root.toString(2);
        } catch (JSONException error) {
            throw new IOException("无法输出备份 JSON", error);
        }
    }

    private static BackupData parseBackup(String text) throws IOException {
        JSONObject root = parseJsonObjectExact(text);
        Set<String> allowed = setOf(
                "format", "schemaVersion", "exportedAt", "settings",
                "library", "recent", "lyrics");
        exactKeys(root, allowed);
        requireKeys(root, "format", "schemaVersion", "exportedAt",
                "settings", "library", "recent");
        if (!FORMAT.equals(requireString(root, "format", 64))) {
            throw invalid("不是简播放备份文件");
        }
        long version = requireLong(root, "schemaVersion", 1, SCHEMA_VERSION);
        if (version != SCHEMA_VERSION) {
            throw invalid("不支持的备份版本");
        }
        requireString(root, "exportedAt", 64);

        JSONObject settings = requireObject(root, "settings");
        exactKeys(settings, setOf("video", "music"));
        requireKeys(settings, "video", "music");
        JSONObject video = requireObject(settings, "video");
        JSONObject music = requireObject(settings, "music");
        validateUserSettings(video, true);
        validateUserSettings(music, false);

        List<Track> library = parseTracks(requireArray(root, "library"));
        Recent recent = parseRecent(requireObject(root, "recent"));
        List<LyricsRecord> lyrics = root.has("lyrics")
                ? parseLyrics(requireArray(root, "lyrics"))
                : Collections.emptyList();
        return new BackupData(video, music, library, recent, lyrics);
    }

    private static SettingsFull currentSettings(Context context) throws IOException {
        try {
            SharedPreferences videoPrefs =
                    context.getSharedPreferences(SETTINGS_VIDEO, Context.MODE_PRIVATE);
            SharedPreferences musicPrefs =
                    context.getSharedPreferences(SETTINGS_MUSIC, Context.MODE_PRIVATE);

            JSONObject video = new JSONObject();
            video.put("backgroundPlay", videoPrefs.getBoolean("backgroundPlay", false));
            video.put("normalSpeed", boundedFloat(
                    videoPrefs.getFloat("normalSpeed", 1f), 0.1f, 5f));
            video.put("holdSpeed", boundedFloat(
                    videoPrefs.getFloat("holdSpeed", 2f), 1f, 5f));
            video.put("jumpSeconds", validJump(videoPrefs.getInt("jumpSeconds", 10)));
            video.put("aspectMode", clamp(videoPrefs.getInt("aspectMode", 1), 0, 4));
            video.put("migrated", videoPrefs.getBoolean("migrated", false));
            video.put("fitDefaultApplied", videoPrefs.getBoolean("fitDefaultApplied", false));

            JSONObject music = new JSONObject();
            music.put("backgroundPlay", musicPrefs.getBoolean("backgroundPlay", true));
            music.put("normalSpeed", boundedFloat(
                    musicPrefs.getFloat("normalSpeed", 1f), 0.1f, 5f));
            music.put("repeatMode", clamp(musicPrefs.getInt("repeatMode", 0), 0, 2));
            music.put("migrated", musicPrefs.getBoolean("migrated", false));
            return new SettingsFull(video, music);
        } catch (JSONException error) {
            throw new IOException("无法读取播放设置", error);
        }
    }

    private static JSONObject userVideoSettings(Context context) throws JSONException {
        SharedPreferences prefs =
                context.getSharedPreferences(SETTINGS_VIDEO, Context.MODE_PRIVATE);
        JSONObject result = new JSONObject();
        result.put("backgroundPlay", prefs.getBoolean("backgroundPlay", false));
        result.put("normalSpeed", boundedFloat(prefs.getFloat("normalSpeed", 1f), 0.1f, 5f));
        result.put("holdSpeed", boundedFloat(prefs.getFloat("holdSpeed", 2f), 1f, 5f));
        result.put("jumpSeconds", validJump(prefs.getInt("jumpSeconds", 10)));
        result.put("aspectMode", clamp(prefs.getInt("aspectMode", 1), 0, 4));
        return result;
    }

    private static JSONObject userMusicSettings(Context context) throws JSONException {
        SharedPreferences prefs =
                context.getSharedPreferences(SETTINGS_MUSIC, Context.MODE_PRIVATE);
        JSONObject result = new JSONObject();
        result.put("backgroundPlay", prefs.getBoolean("backgroundPlay", true));
        result.put("normalSpeed", boundedFloat(prefs.getFloat("normalSpeed", 1f), 0.1f, 5f));
        result.put("repeatMode", clamp(prefs.getInt("repeatMode", 0), 0, 2));
        return result;
    }

    private static void validateUserSettings(JSONObject settings, boolean video)
            throws IOException {
        exactKeys(settings, video
                ? setOf(VIDEO_USER_KEYS) : setOf(MUSIC_USER_KEYS));
        requireKeys(settings, video ? VIDEO_USER_KEYS : MUSIC_USER_KEYS);
        requireBoolean(settings, "backgroundPlay");
        requireNumber(settings, "normalSpeed", 0.1d, 5d);
        if (video) {
            requireNumber(settings, "holdSpeed", 1d, 5d);
            long jump = requireLong(settings, "jumpSeconds", 10, 60);
            if (jump != 10 && jump != 20 && jump != 30 && jump != 60) {
                throw invalid("双击跳转时长无效");
            }
            requireLong(settings, "aspectMode", 0, 4);
        } else {
            requireLong(settings, "repeatMode", 0, 2);
        }
    }

    private static SettingsFull settingsFromBackup(
            SettingsFull baseline, BackupData backup) throws IOException {
        try {
            JSONObject video = new JSONObject(baseline.video.toString());
            for (String key : VIDEO_USER_KEYS) {
                video.put(key, backup.video.get(key));
            }
            video.put("migrated", true);
            video.put("fitDefaultApplied", true);

            JSONObject music = new JSONObject(baseline.music.toString());
            for (String key : MUSIC_USER_KEYS) {
                music.put(key, backup.music.get(key));
            }
            music.put("migrated", true);
            return new SettingsFull(video, music);
        } catch (JSONException error) {
            throw new IOException("无法合并播放设置", error);
        }
    }

    private static void applySettings(Context context, SettingsFull settings)
            throws IOException {
        SharedPreferences.Editor video =
                context.getSharedPreferences(SETTINGS_VIDEO, Context.MODE_PRIVATE).edit();
        putBoolean(video, settings.video, "backgroundPlay");
        video.putFloat("normalSpeed", (float) requireNumber(
                settings.video, "normalSpeed", 0.1d, 5d));
        video.putFloat("holdSpeed", (float) requireNumber(
                settings.video, "holdSpeed", 1d, 5d));
        video.putInt("jumpSeconds", (int) requireLong(
                settings.video, "jumpSeconds", 10, 60));
        video.putInt("aspectMode", (int) requireLong(
                settings.video, "aspectMode", 0, 4));
        putBoolean(video, settings.video, "migrated");
        putBoolean(video, settings.video, "fitDefaultApplied");

        SharedPreferences.Editor music =
                context.getSharedPreferences(SETTINGS_MUSIC, Context.MODE_PRIVATE).edit();
        putBoolean(music, settings.music, "backgroundPlay");
        music.putFloat("normalSpeed", (float) requireNumber(
                settings.music, "normalSpeed", 0.1d, 5d));
        music.putInt("repeatMode", (int) requireLong(
                settings.music, "repeatMode", 0, 2));
        putBoolean(music, settings.music, "migrated");
        if (!video.commit() || !music.commit()) {
            throw new IOException("播放设置写入失败");
        }
    }

    private static void putBoolean(
            SharedPreferences.Editor editor, JSONObject object, String key)
            throws IOException {
        editor.putBoolean(key, requireBoolean(object, key));
    }

    private static Recent currentRecent(Context context) throws IOException {
        SharedPreferences prefs =
                context.getSharedPreferences(SETTINGS_RECENT, Context.MODE_PRIVATE);
        String uri = prefs.getString("uri", "");
        if (uri == null) {
            uri = "";
        }
        String type = prefs.getString("type", "");
        if (type == null) {
            type = "";
        }
        if (type.length() > 256) {
            throw new IOException("现有最近播放类型异常");
        }
        long position = Math.max(0L, prefs.getInt("position", 0));
        if (!uri.isEmpty()) {
            validateUri(uri, false);
        } else if (!type.isEmpty() || position != 0) {
            throw new IOException("现有最近播放记录不完整");
        }
        return new Recent(uri, type, position);
    }

    private static void applyRecent(Context context, Recent recent) throws IOException {
        SharedPreferences.Editor editor =
                context.getSharedPreferences(SETTINGS_RECENT, Context.MODE_PRIVATE).edit();
        if (recent.uri.isEmpty()) {
            editor.remove("uri").remove("type").remove("position");
        } else {
            editor.putString("uri", recent.uri)
                    .putString("type", recent.mimeType)
                    .putInt("position", (int) Math.min(Integer.MAX_VALUE, recent.positionMs));
        }
        if (!editor.commit()) {
            throw new IOException("最近播放记录写入失败");
        }
    }

    private static List<Track> loadCurrentLibrary(Context context) throws IOException {
        File file = new File(context.getFilesDir(), LIBRARY_FILE);
        AtomicFile atomic = new AtomicFile(file);
        if (!file.exists() && !new File(file.getPath() + ".bak").exists()) {
            return new ArrayList<>();
        }
        byte[] bytes;
        try (FileInputStream input = atomic.openRead()) {
            bytes = readBounded(input, MAX_BACKUP_BYTES);
        } catch (IOException error) {
            throw new IOException("现有音乐库无法读取，未执行导入", error);
        }
        return parseTracks(parseJsonArrayExact(decodeUtf8Strict(bytes)));
    }

    private static void writeLibrary(Context context, List<Track> tracks)
            throws IOException {
        try {
            writeAtomic(new File(context.getFilesDir(), LIBRARY_FILE),
                    tracksToJson(tracks).toString().getBytes(StandardCharsets.UTF_8));
        } catch (JSONException error) {
            throw new IOException("音乐库序列化失败", error);
        }
    }

    private static List<Track> mergeLibrary(List<Track> current, List<Track> imported) {
        return Core.mergeLibrary(current, imported);
    }

    private static List<LyricsRecord> loadCurrentLyrics(Context context)
            throws IOException {
        File[] files = context.getFilesDir().listFiles(
                file -> file.isFile() && LYRICS_FILE_PATTERN.matcher(file.getName()).matches());
        if (files == null || files.length == 0) {
            return new ArrayList<>();
        }
        Arrays.sort(files, Comparator.comparing(File::getName));
        if (files.length > MAX_LYRICS_ITEMS) {
            throw new IOException("歌词缓存数量超过导出上限");
        }
        ArrayList<LyricsRecord> result = new ArrayList<>();
        int total = 0;
        for (File file : files) {
            if (file.length() > MAX_LYRICS_FILE_BYTES) {
                throw new IOException("歌词缓存文件过大，无法完整导出");
            }
            total += (int) file.length();
            if (total > MAX_LYRICS_TOTAL_BYTES) {
                throw new IOException("歌词缓存总量超过导出上限");
            }
            byte[] bytes;
            try (FileInputStream input = new AtomicFile(file).openRead()) {
                bytes = readBounded(input, MAX_LYRICS_FILE_BYTES);
            }
            result.add(parseLyricsRecord(
                    file.getName(), parseJsonObjectExact(decodeUtf8Strict(bytes))));
        }
        return result;
    }

    private static List<LyricsRecord> missingLyrics(
            Context context, List<LyricsRecord> imported) {
        ArrayList<LyricsRecord> missing = new ArrayList<>();
        for (LyricsRecord record : imported) {
            File file = new File(context.getFilesDir(), record.fileName);
            if (!file.exists() && !new File(file.getPath() + ".bak").exists()) {
                missing.add(record);
            }
        }
        return missing;
    }

    private static void writeLyrics(Context context, LyricsRecord record)
            throws IOException {
        try {
            byte[] bytes = record.toJson().toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_LYRICS_FILE_BYTES) {
                throw new IOException("歌词缓存超过大小上限");
            }
            writeAtomic(new File(context.getFilesDir(), record.fileName), bytes);
        } catch (JSONException error) {
            throw new IOException("歌词缓存序列化失败", error);
        }
    }

    private static List<Track> parseTracks(JSONArray rows) throws IOException {
        if (rows.length() > MAX_LIBRARY_ITEMS) {
            throw invalid("音乐库条目过多");
        }
        ArrayList<Track> tracks = new ArrayList<>(rows.length());
        HashSet<String> uris = new HashSet<>();
        try {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                exactKeys(row, setOf(
                        "id", "title", "artist", "duration",
                        "uri", "source", "identity"));
                requireKeys(row, "id", "title", "artist", "duration",
                        "uri", "source", "identity");
                long id = requireLong(row, "id", Long.MIN_VALUE, Long.MAX_VALUE);
                String title = requireString(row, "title", MAX_METADATA_CHARS);
                String artist = requireString(row, "artist", MAX_METADATA_CHARS);
                long duration = requireLong(row, "duration", 0, Long.MAX_VALUE);
                String uri = requireUri(row, "uri", false);
                String scheme = Uri.parse(uri).getScheme();
                if (!"content".equalsIgnoreCase(scheme)
                        && !"file".equalsIgnoreCase(scheme)) {
                    throw invalid("音乐库仅接受本地 content 或 file URI");
                }
                String source = requireString(row, "source", MAX_URI_CHARS + 8);
                validateLibrarySource(source);
                String identity = requireString(row, "identity", MAX_URI_CHARS);
                if (!uris.add(uri)) {
                    throw invalid("音乐库包含重复 URI");
                }
                tracks.add(new Track(id, title, artist, duration, uri, source, identity));
            }
            return tracks;
        } catch (JSONException error) {
            throw invalid("音乐库条目格式错误");
        }
    }

    private static JSONArray tracksToJson(List<Track> tracks) throws JSONException {
        JSONArray rows = new JSONArray();
        for (Track track : tracks) {
            JSONObject row = new JSONObject();
            row.put("id", track.id);
            row.put("title", track.title);
            row.put("artist", track.artist);
            row.put("duration", track.duration);
            row.put("uri", track.uri);
            row.put("source", track.source);
            row.put("identity", track.identity);
            rows.put(row);
        }
        return rows;
    }

    private static Recent parseRecent(JSONObject row) throws IOException {
        exactKeys(row, setOf("uri", "mimeType", "positionMs"));
        requireKeys(row, "uri", "mimeType", "positionMs");
        String uri = requireString(row, "uri", MAX_URI_CHARS);
        String mime = requireString(row, "mimeType", 256);
        long position = requireLong(row, "positionMs", 0, Integer.MAX_VALUE);
        if (uri.isEmpty()) {
            if (!mime.isEmpty() || position != 0) {
                throw invalid("空最近播放记录仍包含类型或位置");
            }
        } else {
            validateUri(uri, false);
        }
        return new Recent(uri, mime, position);
    }

    private static JSONObject recentToJson(Recent recent) throws JSONException {
        JSONObject row = new JSONObject();
        row.put("uri", recent.uri);
        row.put("mimeType", recent.mimeType);
        row.put("positionMs", recent.positionMs);
        return row;
    }

    private static List<LyricsRecord> parseLyrics(JSONArray rows) throws IOException {
        if (rows.length() > MAX_LYRICS_ITEMS) {
            throw invalid("歌词缓存条目过多");
        }
        ArrayList<LyricsRecord> result = new ArrayList<>(rows.length());
        HashSet<String> names = new HashSet<>();
        try {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                exactKeys(row, setOf(
                        "fileName", "source", "id", "title", "artist", "lyrics"));
                requireKeys(row, "fileName", "source", "id", "title", "artist", "lyrics");
                String fileName = requireString(row, "fileName", 64);
                if (!LYRICS_FILE_PATTERN.matcher(fileName).matches()) {
                    throw invalid("歌词缓存文件名无效");
                }
                if (!names.add(fileName)) {
                    throw invalid("歌词缓存文件名重复");
                }
                String source = requireString(row, "source", 64);
                if (!"LRCLIB".equals(source)) {
                    throw invalid("不支持的歌词来源");
                }
                long id = requireLong(row, "id", 0, Long.MAX_VALUE);
                String title = requireString(row, "title", MAX_METADATA_CHARS);
                String artist = requireString(row, "artist", MAX_METADATA_CHARS);
                String lyrics = requireString(row, "lyrics", MAX_LYRICS_CHARS);
                result.add(new LyricsRecord(
                        fileName, source, id, title, artist, lyrics));
            }
            return result;
        } catch (JSONException error) {
            throw invalid("歌词缓存条目格式错误");
        }
    }

    private static LyricsRecord parseLyricsRecord(String fileName, JSONObject row)
            throws IOException {
        exactKeys(row, setOf("source", "id", "title", "artist", "lyrics"));
        requireKeys(row, "source", "id", "title", "artist", "lyrics");
        String source = requireString(row, "source", 64);
        if (!"LRCLIB".equals(source)) {
            throw invalid("不支持的歌词来源");
        }
        long id = requireLong(row, "id", 0, Long.MAX_VALUE);
        String title = requireString(row, "title", MAX_METADATA_CHARS);
        String artist = requireString(row, "artist", MAX_METADATA_CHARS);
        String lyrics = requireString(row, "lyrics", MAX_LYRICS_CHARS);
        return new LyricsRecord(fileName, source, id, title, artist, lyrics);
    }

    private static JSONArray lyricsToJson(List<LyricsRecord> rows) throws JSONException {
        JSONArray result = new JSONArray();
        for (LyricsRecord record : rows) {
            JSONObject row = record.toJson();
            row.put("fileName", record.fileName);
            result.put(row);
        }
        return result;
    }

    private static void validateLibrarySource(String source) throws IOException {
        if ("global".equals(source)) {
            return;
        }
        if (source.startsWith("folder:")) {
            validateUri(source.substring("folder:".length()), true);
            return;
        }
        throw invalid("音乐库来源无效");
    }

    private static String requireUri(
            JSONObject row, String key, boolean contentOnly) throws IOException {
        String value = requireString(row, key, MAX_URI_CHARS);
        validateUri(value, contentOnly);
        return value;
    }

    private static void validateUri(String value, boolean contentOnly) throws IOException {
        Uri uri = Uri.parse(value);
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw invalid("URI 缺少 scheme");
        }
        scheme = scheme.toLowerCase(Locale.ROOT);
        if (contentOnly) {
            if (!"content".equals(scheme) || uri.getAuthority() == null
                    || uri.getAuthority().isEmpty()) {
                throw invalid("音乐库仅接受有效的 content URI");
            }
            return;
        }
        if ("content".equals(scheme)) {
            if (uri.getAuthority() == null || uri.getAuthority().isEmpty()) {
                throw invalid("content URI 无效");
            }
            return;
        }
        if ("file".equals(scheme)) {
            if (uri.getPath() == null || !uri.getPath().startsWith("/")) {
                throw invalid("file URI 无效");
            }
            return;
        }
        if ("http".equals(scheme) || "https".equals(scheme)) {
            if (uri.getHost() == null || uri.getHost().isEmpty()
                    || uri.getUserInfo() != null) {
                throw invalid("网络 URI 无效或包含账号信息");
            }
            return;
        }
        throw invalid("不支持的 URI 类型");
    }

    private static boolean isLocalUri(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        String scheme = Uri.parse(value).getScheme();
        return "content".equalsIgnoreCase(scheme) || "file".equalsIgnoreCase(scheme);
    }

    private static int countLocalUris(List<Track> tracks, Recent recent) {
        LinkedHashSet<String> uris = new LinkedHashSet<>();
        for (Track track : tracks) {
            if (isLocalUri(track.uri)) {
                uris.add(track.uri);
            }
        }
        if (!recent.uri.isEmpty() && isLocalUri(recent.uri)) {
            uris.add(recent.uri);
        }
        return uris.size();
    }

    private static byte[] beginTransaction(Context context, Snapshot snapshot)
            throws IOException {
        File directory = backupDirectory(context);
        File marker = new File(directory, MARKER_FILE);
        File snapshotFile = new File(directory, SNAPSHOT_FILE);
        if (marker.exists() || new File(marker.getPath() + ".bak").exists()) {
            throw new IOException("已有未完成事务");
        }
        byte[] snapshotBytes =
                snapshot.toJson().toString().getBytes(StandardCharsets.UTF_8);
        if (snapshotBytes.length > MAX_TRANSACTION_BYTES) {
            throw new IOException("事务快照超过大小上限，未修改现有数据");
        }
        writeAtomic(snapshotFile, snapshotBytes);
        writeAtomic(marker, markerJson(
                snapshot.transactionId, "APPLYING").toString().getBytes(StandardCharsets.UTF_8));
        return snapshotBytes;
    }

    private static void markCommitted(Context context, String transactionId)
            throws IOException {
        writeAtomic(new File(backupDirectory(context), MARKER_FILE),
                markerJson(transactionId, "COMMITTED")
                        .toString().getBytes(StandardCharsets.UTF_8));
    }

    private static JSONObject markerJson(String transactionId, String phase)
            throws IOException {
        try {
            JSONObject marker = new JSONObject();
            marker.put("format", FORMAT);
            marker.put("schemaVersion", SCHEMA_VERSION);
            marker.put("transactionId", transactionId);
            marker.put("phase", phase);
            marker.put("createdAt", Instant.now().toString());
            return marker;
        } catch (JSONException error) {
            throw new IOException("无法生成事务标记", error);
        }
    }

    private static RecoveryResult recoverPendingLocked(Context context) throws IOException {
        File directory = backupDirectory(context);
        File marker = new File(directory, MARKER_FILE);
        File snapshotFile = new File(directory, SNAPSHOT_FILE);
        if (!marker.exists() && !new File(marker.getPath() + ".bak").exists()) {
            if (snapshotFile.exists() || new File(snapshotFile.getPath() + ".bak").exists()) {
                new AtomicFile(snapshotFile).delete();
            }
            discardPendingUndo(context);
            return RecoveryResult.none();
        }

        JSONObject markerJson = readJsonAtomic(marker, 4096);
        exactKeys(markerJson, setOf(
                "format", "schemaVersion", "transactionId", "phase", "createdAt"));
        requireKeys(markerJson, "format", "schemaVersion", "transactionId",
                "phase", "createdAt");
        if (!FORMAT.equals(requireString(markerJson, "format", 64))
                || requireLong(markerJson, "schemaVersion", 1, SCHEMA_VERSION)
                        != SCHEMA_VERSION) {
            throw invalid("事务标记版本无效");
        }
        String transactionId = requireString(markerJson, "transactionId", 128);
        requireString(markerJson, "createdAt", 64);
        String phase = requireString(markerJson, "phase", 16);
        if ("COMMITTED".equals(phase)) {
            promoteLastImport(context, transactionId);
            cleanupTransaction(context);
            return RecoveryResult.committed();
        }
        if (!"APPLYING".equals(phase)) {
            throw new IOException("未知事务阶段");
        }

        Snapshot snapshot = parseSnapshot(readJsonAtomic(snapshotFile, MAX_TRANSACTION_BYTES));
        discardPendingUndo(context);
        int conflicts = rollbackSnapshot(context, snapshot);
        cleanupTransaction(context);
        return RecoveryResult.recovered(conflicts);
    }

    private static void promoteLastImport(
            Context context, String expectedTransactionId) throws IOException {
        File directory = backupDirectory(context);
        File next = new File(directory, LAST_IMPORT_NEXT_FILE);
        if (!next.exists() && !new File(next.getPath() + ".bak").exists()) {
            return;
        }
        byte[] bytes;
        try (FileInputStream input = new AtomicFile(next).openRead()) {
            bytes = readBounded(input, MAX_TRANSACTION_BYTES);
        }
        Snapshot snapshot = parseSnapshot(
                parseJsonObjectExact(decodeUtf8Strict(bytes)));
        if (!expectedTransactionId.equals(snapshot.transactionId)) {
            throw new IOException("待撤销快照与事务标识不一致");
        }
        writeAtomic(new File(directory, LAST_IMPORT_FILE), bytes);
        new AtomicFile(next).delete();
    }

    private static void discardPendingUndo(Context context) {
        File directory = new File(context.getFilesDir(), BACKUP_DIR);
        new AtomicFile(new File(directory, LAST_IMPORT_NEXT_FILE)).delete();
    }

    private static int rollbackSnapshot(Context context, Snapshot snapshot)
            throws IOException {
        int conflicts = 0;

        SettingsFull currentSettings = currentSettings(context);
        JSONObject rollbackVideo = rollbackSettingsObject(
                currentSettings.video, snapshot.baseline.video, snapshot.expected.video);
        JSONObject rollbackMusic = rollbackSettingsObject(
                currentSettings.music, snapshot.baseline.music, snapshot.expected.music);
        conflicts += settingsConflictCount(
                currentSettings.video, snapshot.baseline.video, snapshot.expected.video);
        conflicts += settingsConflictCount(
                currentSettings.music, snapshot.baseline.music, snapshot.expected.music);
        SettingsFull rollback = new SettingsFull(rollbackVideo, rollbackMusic);
        if (!sameSettings(currentSettings, rollback)) {
            applySettings(context, rollback);
        }

        List<Track> currentLibrary = loadCurrentLibrary(context);
        List<Track> rollbackLibrary = rollbackLibrary(
                currentLibrary, snapshot.baselineLibrary, snapshot.expectedLibrary);
        if (!sameTracks(currentLibrary, snapshot.expectedLibrary)
                && !sameTracks(currentLibrary, snapshot.baselineLibrary)) {
            conflicts += changedImportedTracks(
                    currentLibrary, snapshot.baselineLibrary, snapshot.expectedLibrary);
        }
        if (!sameTracks(currentLibrary, rollbackLibrary)) {
            writeLibrary(context, rollbackLibrary);
        }

        Recent currentRecent = currentRecent(context);
        if (sameRecent(currentRecent, snapshot.expectedRecent)
                && !sameRecent(snapshot.baselineRecent, snapshot.expectedRecent)) {
            applyRecent(context, snapshot.baselineRecent);
        } else if (!sameRecent(currentRecent, snapshot.baselineRecent)
                && !sameRecent(currentRecent, snapshot.expectedRecent)) {
            conflicts++;
        }

        for (LyricsRecord record : snapshot.addedLyrics) {
            File file = new File(context.getFilesDir(), record.fileName);
            if (!file.exists() && !new File(file.getPath() + ".bak").exists()) {
                continue;
            }
            try {
                JSONObject current = readJsonAtomic(file, MAX_LYRICS_FILE_BYTES);
                String currentCanonical = canonicalLyrics(parseLyricsRecord(
                        record.fileName, current));
                if (currentCanonical.equals(canonicalLyrics(record))) {
                    new AtomicFile(file).delete();
                } else {
                    conflicts++;
                }
            } catch (Exception changedOrDamaged) {
                conflicts++;
            }
        }
        return conflicts;
    }

    private static JSONObject rollbackSettingsObject(
            JSONObject current, JSONObject baseline, JSONObject expected)
            throws IOException {
        try {
            JSONObject rollback = new JSONObject(current.toString());
            Set<String> keys = unionKeys(current, baseline, expected);
            for (String key : keys) {
                if (sameJsonValue(valueOf(current, key), valueOf(expected, key))
                        && !sameJsonValue(valueOf(current, key), valueOf(baseline, key))) {
                    if (baseline.has(key)) {
                        rollback.put(key, baseline.get(key));
                    } else {
                        rollback.remove(key);
                    }
                }
            }
            return rollback;
        } catch (JSONException error) {
            throw new IOException("设置回滚失败", error);
        }
    }

    private static int settingsConflictCount(
            JSONObject current, JSONObject baseline, JSONObject expected) {
        int conflicts = 0;
        for (String key : unionKeys(current, baseline, expected)) {
            Object currentValue = valueOf(current, key);
            if (!sameJsonValue(currentValue, valueOf(expected, key))
                    && !sameJsonValue(currentValue, valueOf(baseline, key))) {
                conflicts++;
            }
        }
        return conflicts;
    }

    private static List<Track> rollbackLibrary(
            List<Track> current, List<Track> baseline, List<Track> expected) {
        return Core.rollbackLibrary(current, baseline, expected);
    }

    private static int changedImportedTracks(
            List<Track> current, List<Track> baseline, List<Track> expected) {
        return Core.changedImportedTracks(current, baseline, expected);
    }

    private static Snapshot parseSnapshot(JSONObject root) throws IOException {
        exactKeys(root, setOf(
                "format", "schemaVersion", "transactionId", "createdAt",
                "replaceSettings", "baseline", "expected", "addedLyrics"));
        requireKeys(root, "format", "schemaVersion", "transactionId", "createdAt",
                "replaceSettings", "baseline", "expected", "addedLyrics");
        if (!FORMAT.equals(requireString(root, "format", 64))
                || requireLong(root, "schemaVersion", 1, SCHEMA_VERSION)
                        != SCHEMA_VERSION) {
            throw invalid("事务快照版本无效");
        }
        String transactionId = requireString(root, "transactionId", 128);
        requireString(root, "createdAt", 64);
        requireBoolean(root, "replaceSettings");

        JSONObject baseline = requireObject(root, "baseline");
        JSONObject expected = requireObject(root, "expected");
        SnapshotParts baselineParts = parseSnapshotParts(baseline);
        SnapshotParts expectedParts = parseSnapshotParts(expected);
        List<LyricsRecord> addedLyrics =
                parseLyrics(requireArray(root, "addedLyrics"));
        return new Snapshot(
                transactionId,
                baselineParts.settings,
                expectedParts.settings,
                baselineParts.library,
                expectedParts.library,
                baselineParts.recent,
                expectedParts.recent,
                addedLyrics);
    }

    private static SnapshotParts parseSnapshotParts(JSONObject row) throws IOException {
        exactKeys(row, setOf("settings", "library", "recent"));
        requireKeys(row, "settings", "library", "recent");
        SettingsFull settings = parseFullSettings(requireObject(row, "settings"));
        List<Track> library = parseTracks(requireArray(row, "library"));
        Recent recent = parseRecent(requireObject(row, "recent"));
        return new SnapshotParts(settings, library, recent);
    }

    private static SettingsFull parseFullSettings(JSONObject settings) throws IOException {
        exactKeys(settings, setOf("video", "music"));
        requireKeys(settings, "video", "music");
        JSONObject video = requireObject(settings, "video");
        JSONObject music = requireObject(settings, "music");
        exactKeys(video, setOf(VIDEO_FULL_KEYS));
        requireKeys(video, VIDEO_FULL_KEYS);
        requireBoolean(video, "backgroundPlay");
        requireNumber(video, "normalSpeed", 0.1d, 5d);
        requireNumber(video, "holdSpeed", 1d, 5d);
        requireLong(video, "jumpSeconds", 10, 60);
        requireLong(video, "aspectMode", 0, 4);
        requireBoolean(video, "migrated");
        requireBoolean(video, "fitDefaultApplied");

        exactKeys(music, setOf(MUSIC_FULL_KEYS));
        requireKeys(music, MUSIC_FULL_KEYS);
        requireBoolean(music, "backgroundPlay");
        requireNumber(music, "normalSpeed", 0.1d, 5d);
        requireLong(music, "repeatMode", 0, 2);
        requireBoolean(music, "migrated");
        return new SettingsFull(video, music);
    }

    private static JSONObject readJsonAtomic(File file, int maxBytes) throws IOException {
        if (!file.exists() && !new File(file.getPath() + ".bak").exists()) {
            throw new IOException("事务文件缺失");
        }
        byte[] bytes;
        try (FileInputStream input = new AtomicFile(file).openRead()) {
            bytes = readBounded(input, maxBytes);
        }
        return parseJsonObjectExact(decodeUtf8Strict(bytes));
    }

    private static void cleanupTransaction(Context context) {
        File directory = new File(context.getFilesDir(), BACKUP_DIR);
        new AtomicFile(new File(directory, MARKER_FILE)).delete();
        new AtomicFile(new File(directory, SNAPSHOT_FILE)).delete();
    }

    private static File backupDirectory(Context context) throws IOException {
        File directory = new File(context.getFilesDir(), BACKUP_DIR);
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("无法创建备份事务目录");
        }
        return directory;
    }

    private static void writeAtomic(File file, byte[] bytes) throws IOException {
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream output = null;
        try {
            output = atomic.startWrite();
            output.write(bytes);
            atomic.finishWrite(output);
        } catch (Exception error) {
            if (output != null) {
                atomic.failWrite(output);
            }
            throw error instanceof IOException
                    ? (IOException) error
                    : new IOException("文件写入失败", error);
        }
    }

    private static byte[] readBounded(InputStream input, int maximum) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(maximum, 8192));
        byte[] buffer = new byte[16 * 1024];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > maximum) {
                throw new IOException("文件超过大小上限");
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static String decodeUtf8Strict(byte[] bytes) throws IOException {
        return Core.decodeUtf8Strict(bytes);
    }

    private static JSONObject parseJsonObjectExact(String text) throws IOException {
        return Core.parseJsonObjectExact(text);
    }

    private static JSONArray parseJsonArrayExact(String text) throws IOException {
        return Core.parseJsonArrayExact(text);
    }

    private static void exactKeys(JSONObject row, Set<String> allowed) throws IOException {
        Iterator<String> iterator = row.keys();
        while (iterator.hasNext()) {
            String key = iterator.next();
            if (!allowed.contains(key)) {
                throw invalid("包含未知字段：" + key);
            }
        }
    }

    private static void requireKeys(JSONObject row, String... required)
            throws IOException {
        for (String key : required) {
            if (!row.has(key)) {
                throw invalid("缺少字段：" + key);
            }
        }
    }

    private static JSONObject requireObject(JSONObject row, String key)
            throws IOException {
        Object value = row.opt(key);
        if (!(value instanceof JSONObject)) {
            throw invalid(key + " 必须是对象");
        }
        return (JSONObject) value;
    }

    private static JSONArray requireArray(JSONObject row, String key)
            throws IOException {
        Object value = row.opt(key);
        if (!(value instanceof JSONArray)) {
            throw invalid(key + " 必须是数组");
        }
        return (JSONArray) value;
    }

    private static String requireString(JSONObject row, String key, int maximum)
            throws IOException {
        Object value = row.opt(key);
        if (!(value instanceof String)) {
            throw invalid(key + " 必须是字符串");
        }
        String text = (String) value;
        if (text.length() > maximum) {
            throw invalid(key + " 过长");
        }
        if (text.indexOf('\0') >= 0) {
            throw invalid(key + " 包含无效字符");
        }
        return text;
    }

    private static boolean requireBoolean(JSONObject row, String key)
            throws IOException {
        Object value = row.opt(key);
        if (!(value instanceof Boolean)) {
            throw invalid(key + " 必须是布尔值");
        }
        return (Boolean) value;
    }

    private static long requireLong(
            JSONObject row, String key, long minimum, long maximum) throws IOException {
        Object value = row.opt(key);
        if (!(value instanceof Number)) {
            throw invalid(key + " 必须是整数");
        }
        double numeric = ((Number) value).doubleValue();
        if (Double.isNaN(numeric) || Double.isInfinite(numeric)
                || numeric != Math.rint(numeric)
                || numeric < minimum || numeric > maximum) {
            throw invalid(key + " 数值无效");
        }
        return ((Number) value).longValue();
    }

    private static double requireNumber(
            JSONObject row, String key, double minimum, double maximum)
            throws IOException {
        Object value = row.opt(key);
        if (!(value instanceof Number)) {
            throw invalid(key + " 必须是数字");
        }
        double numeric = ((Number) value).doubleValue();
        if (Double.isNaN(numeric) || Double.isInfinite(numeric)
                || numeric < minimum || numeric > maximum) {
            throw invalid(key + " 数值无效");
        }
        return numeric;
    }

    private static Set<String> setOf(String... values) {
        return new HashSet<>(Arrays.asList(values));
    }

    private static Set<String> unionKeys(JSONObject... objects) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (JSONObject object : objects) {
            Iterator<String> iterator = object.keys();
            while (iterator.hasNext()) {
                result.add(iterator.next());
            }
        }
        return result;
    }

    private static Object valueOf(JSONObject object, String key) {
        return object.has(key) ? object.opt(key) : null;
    }

    private static boolean sameJsonValue(Object left, Object right) {
        if (left == null || right == null) {
            return left == right;
        }
        if (left instanceof Number && right instanceof Number) {
            return Double.compare(
                    ((Number) left).doubleValue(),
                    ((Number) right).doubleValue()) == 0;
        }
        return Objects.equals(left, right);
    }

    private static boolean sameSettings(SettingsFull left, SettingsFull right) {
        return left.video.toString().equals(right.video.toString())
                && left.music.toString().equals(right.music.toString());
    }

    private static boolean sameTracks(List<Track> left, List<Track> right) {
        if (left.size() != right.size()) {
            return false;
        }
        for (int i = 0; i < left.size(); i++) {
            if (!sameTrack(left.get(i), right.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameTrack(Track left, Track right) {
        return left.id == right.id
                && left.duration == right.duration
                && left.title.equals(right.title)
                && left.artist.equals(right.artist)
                && left.uri.equals(right.uri)
                && left.source.equals(right.source)
                && left.identity.equals(right.identity);
    }

    private static boolean sameRecent(Recent left, Recent right) {
        return left.uri.equals(right.uri)
                && left.mimeType.equals(right.mimeType)
                && left.positionMs == right.positionMs;
    }

    private static String canonicalLyrics(LyricsRecord record) {
        return record.source + "\n" + record.id + "\n" + record.title + "\n"
                + record.artist + "\n" + record.lyrics;
    }

    private static int validJump(int seconds) {
        return seconds == 20 || seconds == 30 || seconds == 60 ? seconds : 10;
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static float boundedFloat(float value, float minimum, float maximum) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            return minimum;
        }
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static IOException invalid(String message) {
        return new IOException(message);
    }

    private static void toast(Context context, String message) {
        MAIN.post(() -> Toast.makeText(
                context.getApplicationContext(), message, Toast.LENGTH_LONG).show());
    }

    static final class BackupData {
        final JSONObject video;
        final JSONObject music;
        final List<Track> library;
        final Recent recent;
        final List<LyricsRecord> lyrics;

        BackupData(
                JSONObject video,
                JSONObject music,
                List<Track> library,
                Recent recent,
                List<LyricsRecord> lyrics) {
            this.video = video;
            this.music = music;
            this.library = Collections.unmodifiableList(new ArrayList<>(library));
            this.recent = recent;
            this.lyrics = Collections.unmodifiableList(new ArrayList<>(lyrics));
        }
    }

    static final class Preview {
        final BackupData data;
        final int localUriCount;

        Preview(BackupData data, int localUriCount) {
            this.data = data;
            this.localUriCount = localUriCount;
        }
    }

    static final class ImportResult {
        final boolean success;
        final String message;
        final int libraryAdded;
        final int lyricsAdded;
        final boolean settingsReplaced;
        final boolean recentImported;
        final int reauthUriCount;
        final int rollbackConflicts;

        ImportResult(
                boolean success,
                String message,
                int libraryAdded,
                int lyricsAdded,
                boolean settingsReplaced,
                boolean recentImported,
                int reauthUriCount,
                int rollbackConflicts) {
            this.success = success;
            this.message = message;
            this.libraryAdded = libraryAdded;
            this.lyricsAdded = lyricsAdded;
            this.settingsReplaced = settingsReplaced;
            this.recentImported = recentImported;
            this.reauthUriCount = reauthUriCount;
            this.rollbackConflicts = rollbackConflicts;
        }

        static ImportResult success(
                int libraryAdded,
                int lyricsAdded,
                boolean settingsReplaced,
                boolean recentImported,
                int reauthUriCount,
                int rollbackConflicts) {
            return new ImportResult(
                    true, "导入完成", libraryAdded, lyricsAdded, settingsReplaced,
                    recentImported, reauthUriCount, rollbackConflicts);
        }

        static ImportResult failure(String message) {
            return new ImportResult(false, message, 0, 0, false, false, 0, 0);
        }
    }

    static final class UndoResult {
        final boolean success;
        final String message;
        final int preservedConflicts;

        UndoResult(boolean success, String message, int preservedConflicts) {
            this.success = success;
            this.message = message;
            this.preservedConflicts = preservedConflicts;
        }

        static UndoResult success(int preservedConflicts) {
            return new UndoResult(
                    true,
                    preservedConflicts == 0
                            ? "已撤销上次导入"
                            : "已撤销上次导入，并保留了 " + preservedConflicts
                                    + " 项导入后的修改",
                    preservedConflicts);
        }

        static UndoResult failure(String message) {
            return new UndoResult(false, message, 0);
        }
    }

    static final class RecoveryResult {
        final boolean recovered;
        final int conflicts;
        final String failure;

        RecoveryResult(boolean recovered, int conflicts, String failure) {
            this.recovered = recovered;
            this.conflicts = conflicts;
            this.failure = failure;
        }

        static RecoveryResult none() {
            return new RecoveryResult(false, 0, null);
        }

        static RecoveryResult committed() {
            return new RecoveryResult(true, 0, null);
        }

        static RecoveryResult recovered(int conflicts) {
            return new RecoveryResult(true, conflicts, null);
        }
    }

    static final class Track {
        final long id;
        final String title;
        final String artist;
        final long duration;
        final String uri;
        final String source;
        final String identity;

        Track(
                long id,
                String title,
                String artist,
                long duration,
                String uri,
                String source,
                String identity) {
            this.id = id;
            this.title = title;
            this.artist = artist;
            this.duration = duration;
            this.uri = uri;
            this.source = source;
            this.identity = identity;
        }
    }

    static final class Recent {
        final String uri;
        final String mimeType;
        final long positionMs;

        Recent(String uri, String mimeType, long positionMs) {
            this.uri = uri;
            this.mimeType = mimeType;
            this.positionMs = positionMs;
        }

        static Recent empty() {
            return new Recent("", "", 0);
        }
    }

    private static final class LyricsRecord {
        final String fileName;
        final String source;
        final long id;
        final String title;
        final String artist;
        final String lyrics;

        LyricsRecord(
                String fileName,
                String source,
                long id,
                String title,
                String artist,
                String lyrics) {
            this.fileName = fileName;
            this.source = source;
            this.id = id;
            this.title = title;
            this.artist = artist;
            this.lyrics = lyrics;
        }

        JSONObject toJson() throws JSONException {
            JSONObject row = new JSONObject();
            row.put("source", source);
            row.put("id", id);
            row.put("title", title);
            row.put("artist", artist);
            row.put("lyrics", lyrics);
            return row;
        }
    }

    private static final class SettingsFull {
        final JSONObject video;
        final JSONObject music;

        SettingsFull(JSONObject video, JSONObject music) {
            this.video = video;
            this.music = music;
        }
    }

    private static final class SnapshotParts {
        final SettingsFull settings;
        final List<Track> library;
        final Recent recent;

        SnapshotParts(SettingsFull settings, List<Track> library, Recent recent) {
            this.settings = settings;
            this.library = library;
            this.recent = recent;
        }
    }

    private static final class Snapshot {
        final String transactionId;
        final SettingsFull baseline;
        final SettingsFull expected;
        final List<Track> baselineLibrary;
        final List<Track> expectedLibrary;
        final Recent baselineRecent;
        final Recent expectedRecent;
        final List<LyricsRecord> addedLyrics;

        Snapshot(
                String transactionId,
                SettingsFull baseline,
                SettingsFull expected,
                List<Track> baselineLibrary,
                List<Track> expectedLibrary,
                Recent baselineRecent,
                Recent expectedRecent,
                List<LyricsRecord> addedLyrics) {
            this.transactionId = transactionId;
            this.baseline = baseline;
            this.expected = expected;
            this.baselineLibrary = baselineLibrary;
            this.expectedLibrary = expectedLibrary;
            this.baselineRecent = baselineRecent;
            this.expectedRecent = expectedRecent;
            this.addedLyrics = addedLyrics;
        }

        JSONObject toJson() throws IOException {
            try {
                JSONObject root = new JSONObject();
                root.put("format", FORMAT);
                root.put("schemaVersion", SCHEMA_VERSION);
                root.put("transactionId", transactionId);
                root.put("createdAt", Instant.now().toString());
                root.put("replaceSettings", !sameSettings(baseline, expected));
                root.put("baseline", partsJson(
                        baseline, baselineLibrary, baselineRecent));
                root.put("expected", partsJson(
                        expected, expectedLibrary, expectedRecent));
                root.put("addedLyrics", lyricsToJson(addedLyrics));
                return root;
            } catch (JSONException error) {
                throw new IOException("无法生成事务快照", error);
            }
        }

        private static JSONObject partsJson(
                SettingsFull settings, List<Track> library, Recent recent)
                throws IOException {
            try {
                JSONObject result = new JSONObject();
                JSONObject settingsJson = new JSONObject();
                settingsJson.put("video", settings.video);
                settingsJson.put("music", settings.music);
                result.put("settings", settingsJson);
                result.put("library", tracksToJson(library));
                result.put("recent", recentToJson(recent));
                return result;
            } catch (JSONException error) {
                throw new IOException("无法生成事务数据", error);
            }
        }
    }

    /** Pure-Java pieces reused by the production store and its focused checks. */
    static final class Core {
        private static final int CORE_MAX_JSON_DEPTH = 32;

        private Core() {
        }

        static List<Track> mergeLibrary(List<Track> current, List<Track> imported) {
            ArrayList<Track> merged = new ArrayList<>(current);
            HashSet<String> seen = new HashSet<>();
            for (Track track : current) {
                seen.add(track.uri);
            }
            for (Track track : imported) {
                if (seen.add(track.uri)) {
                    merged.add(track);
                }
            }
            return merged;
        }

        static List<Track> rollbackLibrary(
                List<Track> current, List<Track> baseline, List<Track> expected) {
            if (sameTracks(current, expected)) {
                return new ArrayList<>(baseline);
            }
            LinkedHashMap<String, Track> currentByUri = tracksByUri(current);
            LinkedHashMap<String, Track> baselineByUri = tracksByUri(baseline);
            LinkedHashMap<String, Track> expectedByUri = tracksByUri(expected);
            for (Map.Entry<String, Track> entry : expectedByUri.entrySet()) {
                if (!baselineByUri.containsKey(entry.getKey())) {
                    Track currentTrack = currentByUri.get(entry.getKey());
                    if (currentTrack != null && sameTrack(currentTrack, entry.getValue())) {
                        currentByUri.remove(entry.getKey());
                    }
                }
            }
            for (Map.Entry<String, Track> entry : baselineByUri.entrySet()) {
                if (!currentByUri.containsKey(entry.getKey())) {
                    currentByUri.put(entry.getKey(), entry.getValue());
                }
            }
            return new ArrayList<>(currentByUri.values());
        }

        static int changedImportedTracks(
                List<Track> current, List<Track> baseline, List<Track> expected) {
            LinkedHashMap<String, Track> currentByUri = tracksByUri(current);
            LinkedHashMap<String, Track> baselineByUri = tracksByUri(baseline);
            int conflicts = 0;
            for (Track expectedTrack : expected) {
                if (baselineByUri.containsKey(expectedTrack.uri)) {
                    continue;
                }
                Track currentTrack = currentByUri.get(expectedTrack.uri);
                if (currentTrack != null && !sameTrack(currentTrack, expectedTrack)) {
                    conflicts++;
                }
            }
            return conflicts;
        }

        static String decodeUtf8Strict(byte[] bytes) throws IOException {
            int offset = bytes.length >= 3
                    && (bytes[0] & 0xff) == 0xef
                    && (bytes[1] & 0xff) == 0xbb
                    && (bytes[2] & 0xff) == 0xbf ? 3 : 0;
            CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            try {
                return decoder.decode(ByteBuffer.wrap(
                        bytes, offset, bytes.length - offset)).toString();
            } catch (CharacterCodingException error) {
                throw new IOException("文件不是有效的 UTF-8", error);
            }
        }

        static JSONObject parseJsonObjectExact(String text) throws IOException {
            Object value = parseJsonValueExact(text);
            if (!(value instanceof JSONObject)) {
                throw new IOException("JSON 根节点必须是对象");
            }
            return (JSONObject) value;
        }

        static JSONArray parseJsonArrayExact(String text) throws IOException {
            Object value = parseJsonValueExact(text);
            if (!(value instanceof JSONArray)) {
                throw new IOException("JSON 根节点必须是数组");
            }
            return (JSONArray) value;
        }

        private static Object parseJsonValueExact(String text) throws IOException {
            validateJsonNesting(text);
            try {
                JSONTokener tokener = new JSONTokener(text);
                Object value = tokener.nextValue();
                if (tokener.nextClean() != 0) {
                    throw new IOException("JSON 末尾包含多余内容");
                }
                return value;
            } catch (JSONException error) {
                throw new IOException("JSON 格式错误", error);
            }
        }

        private static void validateJsonNesting(String text) throws IOException {
            int depth = 0;
            int first = -1;
            int topLevelEnd = -1;
            boolean inString = false;
            boolean escaped = false;
            for (int i = 0; i < text.length(); i++) {
                char value = text.charAt(i);
                if (inString) {
                    if (escaped) {
                        escaped = false;
                    } else if (value == '\\') {
                        escaped = true;
                    } else if (value == '"') {
                        inString = false;
                    }
                    continue;
                }
                if (value == '"') {
                    inString = true;
                } else if (value == '{' || value == '[') {
                    if (first < 0) {
                        first = i;
                    }
                    if (++depth > CORE_MAX_JSON_DEPTH) {
                        throw new IOException("JSON 嵌套过深");
                    }
                } else if (value == '}' || value == ']') {
                    if (--depth < 0) {
                        throw new IOException("JSON 结构错误");
                    }
                    if (depth == 0 && first >= 0 && topLevelEnd < 0) {
                        topLevelEnd = i + 1;
                    }
                } else if (first < 0 && !Character.isWhitespace(value)) {
                    throw new IOException("JSON 根节点必须是对象或数组");
                }
            }
            if (inString || depth != 0 || topLevelEnd < 0) {
                throw new IOException("JSON 不完整");
            }
            for (int i = topLevelEnd; i < text.length(); i++) {
                if (!Character.isWhitespace(text.charAt(i))) {
                    throw new IOException("JSON 末尾包含多余内容");
                }
            }
        }

        private static LinkedHashMap<String, Track> tracksByUri(List<Track> tracks) {
            LinkedHashMap<String, Track> result = new LinkedHashMap<>();
            for (Track track : tracks) {
                result.put(track.uri, track);
            }
            return result;
        }

        private static boolean sameTracks(List<Track> left, List<Track> right) {
            if (left.size() != right.size()) {
                return false;
            }
            for (int i = 0; i < left.size(); i++) {
                if (!sameTrack(left.get(i), right.get(i))) {
                    return false;
                }
            }
            return true;
        }

        private static boolean sameTrack(Track left, Track right) {
            return left.id == right.id
                    && left.duration == right.duration
                    && left.title.equals(right.title)
                    && left.artist.equals(right.artist)
                    && left.uri.equals(right.uri)
                    && left.source.equals(right.source)
                    && left.identity.equals(right.identity);
        }
    }
}
