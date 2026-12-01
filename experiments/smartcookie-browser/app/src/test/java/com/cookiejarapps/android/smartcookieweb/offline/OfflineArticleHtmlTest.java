// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.offline;

import static org.junit.Assert.*;
import org.junit.Test;

public class OfflineArticleHtmlTest {
    private static final String BODY = "A saved article contains meaningful paragraphs that must remain usable with no network. "
        + "The reader can also display headings, lists, tables and already captured images.";

    @Test public void keepsReadableFormattingAndInlinePhoto() {
        String html = OfflineArticleHtml.sanitize("<h2>Notes</h2><p>" + BODY
            + "</p><ul><li>First step</li></ul><img src='data:image/jpeg;base64,/9j/2Q==' alt='Map'>");
        assertNotNull(html);
        assertTrue(html.contains("<h2>Notes</h2>"));
        assertTrue(html.contains("<li>First step</li>"));
        assertTrue(html.contains("data:image/jpeg;base64,/9j/2Q=="));
    }

    @Test public void dropsActiveMarkupAndExternalResources() {
        String html = OfflineArticleHtml.sanitize("<p style='color:red' onclick='alert(1)'>" + BODY + "</p>"
            + "<script>active</script><iframe src='https://example.test/'></iframe>"
            + "<img src='https://example.test/image.png' alt='External image'>"
            + "<img src='data:image/svg+xml;base64,AAAA' alt='Other image'>"
            + "<a href='https://example.test/'>Link label</a><form><input value='private'></form>");
        assertNotNull(html);
        assertTrue(html.contains("External image"));
        assertTrue(html.contains("Other image"));
        assertTrue(html.contains("Link label"));
        for (String token : new String[]{"<script", "<iframe", "<form", "onclick", "style=", "https://", "<input", "data:image/svg"}) {
            assertFalse(token, html.contains(token));
        }
    }

    @Test public void rejectsShortOrOversizeContent() {
        assertNull(OfflineArticleHtml.sanitize("<p>Tiny</p>"));
        assertNull(OfflineArticleHtml.sanitize("字".repeat(OfflineArticleHtml.MAX_BYTES / 2)));
    }

    @Test public void enclosesDocumentInOfflinePolicyAndEscapesLabels() {
        String html = OfflineArticleHtml.document("Title <strong>", "https://example.test/?q=<b>", "<p>Body</p>");
        assertTrue(html.contains("default-src 'none'; img-src data:"));
        assertTrue(html.contains("Title &lt;strong&gt;"));
        assertTrue(html.contains("?q=&lt;b&gt;"));
        assertTrue(html.contains("<p>Body</p>"));
    }
}
