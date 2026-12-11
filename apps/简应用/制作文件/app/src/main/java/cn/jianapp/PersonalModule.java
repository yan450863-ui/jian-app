package cn.jianapp;

import android.util.JsonReader;
import android.util.JsonToken;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** Versioned web program, not a ZIP, APK, file path or executable Android extension. */
final class PersonalModule {
    static final int SCHEMA = 2, MAX_BYTES = 128 * 1024;
    final String id, name, html, css, js;
    final int version;

    private PersonalModule(String id, String name, int version, String html, String css, String js) {
        this.id = id; this.name = name; this.version = version;
        this.html = html; this.css = css; this.js = js;
    }

    static boolean validId(String id) {
        return id != null && id.matches("user\\.[a-z][a-z0-9_]{0,42}");
    }

    static byte[] read(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) != -1;) {
            if (n > limit - out.size()) throw new IOException("网页模块文件过大");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    static PersonalModule parse(byte[] data) throws IOException {
        if (data.length > MAX_BYTES) throw new IOException("网页模块最大 128 KiB");
        try (JsonReader r = new JsonReader(new StringReader(new String(data, StandardCharsets.UTF_8)))) {
            Set<String> keys = new HashSet<>();
            String id = null, name = null, html = null, css = "", js = "";
            int schema = 0, version = 0;
            r.beginObject();
            while (r.hasNext()) {
                String key = r.nextName();
                if (!keys.add(key)) throw new IOException("网页模块字段重复");
                if ("schema".equals(key) || "version".equals(key)) {
                    if (r.peek() != JsonToken.NUMBER) throw new IOException("版本必须是整数");
                    String number = r.nextString();
                    if (!number.matches("[1-9][0-9]{0,5}")) throw new IOException("版本必须在 1 到 999999");
                    if ("schema".equals(key)) schema = Integer.parseInt(number); else version = Integer.parseInt(number);
                    continue;
                }
                if (r.peek() != JsonToken.STRING) throw new IOException("网页模块字段须为文本");
                String value = r.nextString();
                switch (key) {
                    case "id": id = value; break;
                    case "name": name = value.trim(); break;
                    case "html": html = value; break;
                    case "css": css = value; break;
                    case "js": js = value; break;
                    default: throw new IOException("网页模块包含未知字段");
                }
            }
            r.endObject();
            if (r.peek() != JsonToken.END_DOCUMENT || schema != SCHEMA || version == 0 || !validId(id)
                    || name == null || name.isEmpty() || name.length() > 40 || name.matches("(?s).*[\\p{Cc}\\p{Cf}].*")
                    || html == null || html.trim().isEmpty()) throw new IOException("请提供有效的网页模块名称、ID、版本及 HTML");
            PersonalModule module = new PersonalModule(id, name, version, html, css, js);
            if (module.bytes().length > MAX_BYTES) throw new IOException("网页模块最大 128 KiB");
            return module;
        } catch (IllegalStateException | IllegalArgumentException invalid) {
            throw new IOException("网页模块格式无效", invalid);
        }
    }

    byte[] bytes() {
        return json().getBytes(StandardCharsets.UTF_8);
    }

    String json() {
        try {
            return new JSONObject().put("schema", SCHEMA).put("id", id).put("name", name).put("version", version)
                    .put("html", html).put("css", css).put("js", js).toString();
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    PersonalModule revision(int revision) {
        return new PersonalModule(id, name, revision, html, css, js);
    }

    String origin() {
        return "https://m-" + id.substring(5).replace('_', '-') + "-x.jian-modules.invalid";
    }
}
