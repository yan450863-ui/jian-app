// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Locale;
import java.util.zip.ZipFile;
import org.json.JSONObject;

/** Trust starts with a user-selected package. A feed cannot introduce a new key or URL. */
record AuthorSource(String feed, String publicKey) {
    private static final int MAX_FEED = 16384;

    static AuthorSource from(MiniStore.Record record) {
        if (record == null || !"share".equals(record.source)) return null;
        return declared(record.info);
    }

    static AuthorSource declared(MiniPackage.Info info) {
        try { return read(new JSONObject(info.json)); }
        catch (Exception oldMetadata) { return null; } // Previously accepted arbitrary extension fields.
    }

    private static AuthorSource read(JSONObject manifest) throws Exception {
        if (!manifest.has("jianUpdates")) return null;
        JSONObject data = manifest.getJSONObject("jianUpdates");
        String feed = data.getString("feed");
        MiniPackage.valid(data.length() == 2 && feed.length() <= 500
                && feed.matches("https://[a-z0-9.-]+/[A-Za-z0-9_./-]+\\.json"), "作者更新地址格式不正确");
        URI uri = new URI(feed);
        String host = uri.getHost();
        MiniPackage.valid(host != null && host.matches(".*\\.[a-z]{2,63}")
                && !host.endsWith(".local") && !host.endsWith(".localhost")
                && uri.normalize().equals(uri), "请使用公开 HTTPS 更新地址");
        AuthorSource source = new AuthorSource(feed, data.getString("publicKey"));
        source.key();
        return source;
    }

    private PublicKey key() throws GeneralSecurityException, IOException {
        MiniPackage.valid(publicKey.length() <= 1024, "作者公钥过长");
        PublicKey key = KeyFactory.getInstance("RSA").generatePublic(
                new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)));
        MiniPackage.valid(((RSAPublicKey) key).getModulus().bitLength() >= 2048, "作者公钥无效");
        return key;
    }

    String host() { return URI.create(feed).getHost(); }
    String fingerprint() {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(publicKey));
            StringBuilder result = new StringBuilder();
            for (byte b : bytes) result.append(String.format(Locale.ROOT, "%02X", b & 255));
            return result.toString();
        } catch (GeneralSecurityException impossible) { throw new AssertionError(impossible); }
    }

    private Signature verifier(String label) throws Exception {
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(key());
        signature.update((label + "\n").getBytes(StandardCharsets.UTF_8));
        return signature;
    }

    static void verifyPackage(MiniPackage.Info info, ZipFile zip) throws Exception {
        JSONObject manifest = new JSONObject(info.json);
        AuthorSource source = read(manifest);
        if (source == null) return;
        String proof = manifest.getString("authorSignature");
        String tail = ",\"authorSignature\":\"" + proof + "\"}";
        MiniPackage.valid(info.json.endsWith(tail), "作者签名格式不正确");
        Signature signature = source.verifier("jian-package-v1");
        signature.update((info.json.substring(0, info.json.length() - tail.length()) + "}\n")
                .getBytes(StandardCharsets.UTF_8));
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[16384];
        for (String path : info.files) {
            try (InputStream in = zip.getInputStream(zip.getEntry(path))) {
                for (int n; (n = in.read(buffer)) != -1;) hash.update(buffer, 0, n);
            }
            signature.update(hash.digest());
        }
        MiniPackage.valid(signature.verify(Base64.getDecoder().decode(proof)), "作者签名验证失败");
    }

    static void requireContinuity(MiniStore.Record current, MiniPackage next) throws IOException {
        AuthorSource pinned = from(current);
        if (pinned == null) return;
        try {
            if (pinned.equals(read(new JSONObject(next.info.json)))) return;
        } catch (Exception ignored) { }
        throw new MiniStore.Conflict("作者公钥或发布地址已变化，已保留原版本。");
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("author-subscriptions-v1", Context.MODE_PRIVATE);
    }
    boolean enabled(Context c, String id) {
        return (feed + "\n" + publicKey).equals(prefs(c).getString(id, ""));
    }
    static void forget(Context c, String id) { prefs(c).edit().remove(id).apply(); }

    void subscribe(Context c, String id, String hash, boolean enable) throws Exception {
        synchronized (MiniStore.LOCK) {
            MiniStore.Record current = new MiniStore(c).get(id);
            if (!equals(from(current)) || !hash.equals(current.hash)) throw new IOException("模块已变化，请重试。");
            if (enable) {
                // Also verify packages imported by hosts that predate signed subscriptions.
                MiniStore.verify(current);
                try (ZipFile zip = new ZipFile(current.file)) { verifyPackage(current.info, zip); }
                prefs(c).edit().putString(id, feed + "\n" + publicKey).apply();
            } else forget(c, id);
        }
    }

    // Both files must be served directly by the same HTTPS directory. Redirects are rejected.
    private HttpURLConnection open(String address, int max) throws IOException {
        for (InetAddress ip : InetAddress.getAllByName(host())) {
            if (ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isLinkLocalAddress()
                    || ip.isSiteLocalAddress() || ip.isMulticastAddress()
                    || ip instanceof Inet6Address && (ip.getAddress()[0] & 0xfe) == 0xfc)
                throw new IOException("更新地址不是公网地址");
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(max == MAX_FEED ? 6000 : 15000);
        connection.setRequestProperty("Accept-Encoding", "identity");
        try {
            if (connection.getResponseCode() != 200 || connection.getContentLengthLong() > max)
                throw new IOException("作者更新文件暂不可用");
            return connection;
        } catch (IOException failure) { connection.disconnect(); throw failure; }
    }

    record Release(int version, int size, String sha256) {}
    Release parse(byte[] envelope, String id) throws Exception {
        JSONObject wrapper = json(envelope);
        byte[] payload = Base64.getDecoder().decode(wrapper.getString("payload"));
        Signature verifier = verifier("jian-release-v1");
        verifier.update(payload);
        MiniPackage.valid(verifier.verify(Base64.getDecoder().decode(wrapper.getString("signature"))),
                "作者更新清单签名无效");
        JSONObject release = json(payload);
        MiniPackage.valid(release.get("schema").equals(1) && release.get("id").equals(id)
                && release.get("size") instanceof Integer && release.get("version") instanceof Integer,
                "清单与已安装模块不匹配");
        int version = release.getInt("version"), size = release.getInt("size");
        String hash = release.getString("sha256");
        MiniPackage.valid(version > 0 && version <= 999999 && size > 0 && size <= MiniPackage.MAX
                && hash.matches("[0-9a-f]{64}"), "版本、大小或摘要无效");
        return new Release(version, size, hash);
    }

    private static JSONObject json(byte[] bytes) throws Exception {
        String body = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        MiniPackage.Info.validateJson(body);
        return new JSONObject(body);
    }

    Release fetch(Context c, MiniStore.Record current) throws Exception {
        if (!enabled(c, current.info.id)) return null;
        HttpURLConnection h = open(feed, MAX_FEED);
        try (InputStream in = h.getInputStream()) {
            Release result = parse(PersonalModule.read(in, MAX_FEED), current.info.id);
            return result.version > current.version && enabled(c, current.info.id) ? result : null;
        } finally { h.disconnect(); }
    }

    MiniPackage download(Context c, MiniStore.Record old, Release release) throws Exception {
        String id = old.info.id;
        MiniPackage.valid(enabled(c, id), "已取消订阅");
        String url = URI.create(feed).resolve(id + "-v" + release.version + ".jianapp").toString();
        HttpURLConnection h = open(url, release.size);
        try (InputStream in = h.getInputStream()) {
            MiniPackage staged = MiniPackage.stage(c, in, release.sha256);
            try {
                MiniPackage.valid(staged.file.length() == release.size && staged.info.id.equals(id)
                        && staged.info.version == release.version && release.version > old.version
                        && enabled(c, id), "更新包与已确认的版本不符");
                MiniStore.Record current = new MiniStore(c).checkShare(staged);
                MiniPackage.valid(current != null && old.hash.equals(current.hash), "本地模块已变化，请重新检查。");
                return staged;
            } catch (Exception failure) { staged.close(); throw failure; }
        } finally { h.disconnect(); }
    }
}
