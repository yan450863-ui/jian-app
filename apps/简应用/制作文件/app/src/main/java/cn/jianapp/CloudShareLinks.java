// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CloudShareLinks {
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"'，。；、]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern CODE = Pattern.compile("(?:提取码|访问码|口令|密码|pwd)\\s*[:：=]\\s*([A-Za-z0-9]{1,16})(?![A-Za-z0-9])", Pattern.CASE_INSENSITIVE);
    private static final String END_PUNCTUATION = ".,;!)]}）】》！";

    enum Provider {
        QUARK("quark", "夸克网盘", "quark.cn", "quark.com"),
        UC("uc", "UC 网盘", "uc.cn", "ucweb.com"),
        XUNLEI("xunlei", "迅雷网盘", "xunlei.com"),
        MOBILE("139", "139 云盘", "139.com", "chinamobile.com", "10086.cn"),
        PAN123("123", "123 云盘", "123pan.com", "123865.com", "123pan.cn", "123684.com"),
        PAN115("115", "115 网盘", "115.com", "115cdn.com", "115rc.com");

        final String key, label;
        private final String[] domains;
        Provider(String key, String label, String... domains) {
            this.key = key;
            this.label = label;
            this.domains = domains;
        }

        boolean owns(URI url) {
            if (!webUrl(url)) return false;
            String host = url.getHost().toLowerCase(Locale.ROOT);
            for (String domain : domains) if (host.equals(domain) || host.endsWith("." + domain)) return true;
            return false;
        }

        boolean sharePage(URI url) {
            String host = url.getHost().toLowerCase(Locale.ROOT);
            String path = url.getRawPath();
            if (path == null) return false;
            boolean standard = path.matches("/s/[A-Za-z0-9_-]+/?");
            return switch (this) {
                case QUARK -> host.equals("pan.quark.cn") && standard;
                case UC -> host.equals("drive.uc.cn") && standard;
                case XUNLEI -> host.equals("pan.xunlei.com") && standard;
                case MOBILE -> host.equals("yun.139.com") && path.startsWith("/shareweb/");
                case PAN123 -> owns(url) && (standard || ((host.equals("share.123pan.cn") || host.endsWith(".share.123pan.cn"))
                        && path.matches("/123pan/[A-Za-z0-9_-]+/?")));
                case PAN115 -> owns(url) && (standard || path.matches("/sw[A-Za-z0-9_-]+/?"));
            };
        }
    }

    record Share(Provider provider, URI uri, String code) { }

    private CloudShareLinks() { }

    static Share parse(String text, Set<String> enabled) {
        if (text == null || text.length() > 8192) return null;
        Matcher matcher = URL.matcher(text);
        while (matcher.find()) {
            String value = matcher.group();
            int end = value.length();
            while (end > 0 && END_PUNCTUATION.indexOf(value.charAt(end - 1)) >= 0) end--;
            URI uri = parseUri(value.substring(0, end));
            if (uri != null && "http".equalsIgnoreCase(uri.getScheme()) && uri.getPort() == -1) {
                uri = parseUri("https" + uri.toString().substring(4));
            }
            if (!webUrl(uri)) continue;
            for (Provider provider : Provider.values()) {
                if (enabled.contains(provider.key) && provider.sharePage(uri)) {
                    Matcher code = CODE.matcher(text);
                    return new Share(provider, uri, code.find() ? code.group(1) : "");
                }
            }
        }
        return null;
    }

    static URI parseUri(String input) {
        try { return input == null ? null : URI.create(input); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    static boolean webUrl(URI uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443) || uri.toString().length() > 32768) return false;
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase(Locale.ROOT);
        return host.matches("(?:[a-z0-9-]+\\.)+[a-z][a-z0-9-]*")
                && !host.endsWith(".localhost") && !host.endsWith(".local") && !host.endsWith(".internal");
    }
}
