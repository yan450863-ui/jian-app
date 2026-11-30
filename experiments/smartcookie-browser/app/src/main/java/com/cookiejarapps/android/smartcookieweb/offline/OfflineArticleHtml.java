// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.offline;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Entities;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

final class OfflineArticleHtml {
    static final int MAX_BYTES = 1_400_000;
    private static final Pattern JPEG = Pattern.compile("data:image/jpeg;base64,[A-Za-z0-9+/]+={0,2}");
    private static final Safelist FORMATTING = new Safelist().addTags(
        "p", "div", "span", "section", "article", "h1", "h2", "h3", "h4", "h5", "h6", "br", "hr",
        "ul", "ol", "li", "dl", "dt", "dd", "blockquote", "pre", "code", "b", "strong", "em", "i", "s", "u",
        "sub", "sup", "figure", "figcaption", "img", "table", "thead", "tbody", "tr", "th", "td")
        .addAttributes("img", "src", "alt").addProtocols("img", "src", "data");

    static String sanitize(String html) {
        if (html.length() > MAX_BYTES || html.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) return null;
        Document cleaned = new Cleaner(FORMATTING).clean(Jsoup.parseBodyFragment(html));
        cleaned.outputSettings().prettyPrint(false);
        int count = 0;
        for (var image : cleaned.select("img")) {
            String src = image.attr("src");
            if (count >= 6 || src.length() > 120_000 || !JPEG.matcher(src).matches()) {
                image.replaceWith(new org.jsoup.nodes.TextNode(image.attr("alt")));
            } else {
                count++;
            }
        }
        if (cleaned.body().text().trim().length() < 80) return null;
        String result = cleaned.body().html();
        return result.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES ? result : null;
    }

    static String document(String title, String source, String body) {
        return "<!doctype html><html><head><meta charset='utf-8'>"
            + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
            + "<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'\">"
            + "<style>body{margin:0 auto;padding:1.5rem 1rem 2rem;max-width:40rem;color:#1F2A37;background:#fff;"
            + "font:1.0625rem/1.7 system-ui,sans-serif;overflow-wrap:anywhere}"
            + "header{margin-bottom:1.25rem}header h1{margin:0 0 .4rem;font-size:1.5rem;line-height:1.35}"
            + "header small,figcaption{display:block;font-size:.875rem;line-height:1.5;color:#526278}"
            + "main h1,main h2{font-size:1.25rem}main h3{font-size:1.125rem}main h4,main h5,main h6{font-size:1rem}"
            + "main :is(h1,h2,h3,h4,h5,h6){line-height:1.4;margin:1.25em 0 .4em}main p{margin:.75em 0}"
            + "img{max-width:100%;height:auto}figure{margin:1em 0}pre{white-space:pre-wrap}"
            + "blockquote{border-inline-start:3px solid #81561C;padding-inline-start:1em;margin-inline:0}"
            + "table{border-collapse:collapse;display:block;overflow:auto}th,td{padding:.4em;border:1px solid #ccc}"
            + "th{background:#FCEFD9;color:#81561C}</style>"
            + "</head><body><header><h1 dir='auto'>" + Entities.escape(title) + "</h1><small dir='ltr'>" + Entities.escape(source)
            + "</small></header><main dir='auto'>" + body + "</main></body></html>";
    }

    private OfflineArticleHtml() {}
}
