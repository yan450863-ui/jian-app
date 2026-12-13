package cn.jianapp;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

final class AppUpdateFeed {
    static final String RELEASES_URL = "https://github.com/yan450863-ui/jian-app/releases?q=app-v";
    static final String URL = "https://raw.githubusercontent.com/yan450863-ui/jian-app/main/updates/app.json";
    static final String WEB_URL = "https://jian.sugardot.top/updates/app.json";
    static final String API_URL = "https://api.github.com/repos/yan450863-ui/jian-app/contents/updates/app.json?ref=main";
    static final String RELEASE = "https://github.com/yan450863-ui/jian-app/releases/download/";
    static final long MAX_APK = 48L * 1024 * 1024;

    static final class Asset {
        final String url, hash;
        final long size;
        Asset(String url, String hash, long size) { this.url = url; this.hash = hash; this.size = size; }
    }

    static final class Patch {
        final String baseHash;
        final Asset asset;
        Patch(String baseHash, Asset asset) { this.baseHash = baseHash; this.asset = asset; }
    }

    final long code;
    final String version, notes;
    final Asset apk;
    final Map<Long, Patch> patches;

    private AppUpdateFeed(long code, String version, String notes, Asset apk, Map<Long, Patch> patches) {
        this.code = code;
        this.version = version;
        this.notes = notes;
        this.apk = apk;
        this.patches = patches;
    }

    static AppUpdateFeed parse(String json) throws IOException { return parse(json, RELEASE); }
    static AppUpdateFeed parse(String json, String assetPrefix) throws IOException {
        try {
            JSONTokener reader = new JSONTokener(json);
            Object item = reader.nextValue();
            if (!(item instanceof JSONObject) || reader.nextClean() != 0) throw invalid();
            JSONObject root = (JSONObject) item;
            if (integer(root, "schema", 1) != 1) throw invalid();
            long code = integer(root, "versionCode", Integer.MAX_VALUE);
            String version = text(root, "versionName", "[0-9]{1,8}(?:\\.[0-9]{1,8}){1,3}");
            String tag = text(root, "tag", "(?:app-)?v[0-9.]{3,35}");
            if (!tag.equals("v" + version) && !tag.equals("app-v" + version)) throw invalid();
            Object rawNotes = root.opt("notes");
            String notes = rawNotes == null ? "" : text(root, "notes", "(?s).{0,2000}");
            String prefix = assetPrefix.endsWith("/") ? assetPrefix : assetPrefix + "/";
            if (RELEASE.equals(assetPrefix)) prefix += tag + "/";
            Asset apk = asset(root.getJSONObject("apk"), prefix + "jian-app-" + version + ".apk", MAX_APK);
            Map<Long, Patch> patches = new LinkedHashMap<>();
            if (root.has("patches")) {
                JSONArray list = root.getJSONArray("patches");
                if (list.length() > 8) throw invalid();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject entry = list.getJSONObject(i);
                    long from = integer(entry, "fromVersionCode", code - 1);
                    if (patches.containsKey(from)) throw invalid();
                    String hash = hash(entry, "baseSha256");
                    Asset asset = asset(entry, prefix + "jian-app-" + from + "-to-" + code + ".bsdiff", apk.size - 1);
                    patches.put(from, new Patch(hash, asset));
                }
            }
            return new AppUpdateFeed(code, version, notes, apk, patches);
        } catch (JSONException malformed) {
            throw new IOException("GitHub 更新清单格式无效。", malformed);
        }
    }

    private static Asset asset(JSONObject entry, String url, long maximum) throws JSONException, IOException {
        return new Asset(url, hash(entry, "sha256"), integer(entry, "size", maximum));
    }

    private static String hash(JSONObject item, String key) throws JSONException, IOException {
        return text(item, key, "[a-fA-F0-9]{64}").toLowerCase(Locale.ROOT);
    }

    private static String text(JSONObject item, String key, String pattern) throws JSONException, IOException {
        Object value = item.get(key);
        if (!(value instanceof String) || !((String) value).matches(pattern)) throw invalid();
        return (String) value;
    }

    private static long integer(JSONObject item, String key, long maximum) throws JSONException, IOException {
        Object value = item.get(key);
        if (!(value instanceof Integer) && !(value instanceof Long)) throw invalid();
        long result = ((Number) value).longValue();
        if (result < 1 || result > maximum) throw invalid();
        return result;
    }

    private static IOException invalid() { return new IOException("GitHub 更新清单格式无效。"); }
}
