package com.cookiejarapps.android.smartcookieweb.settings.fragment

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchMatcherTest {
    @Test fun requiresEachTermAcrossDifferentFields() {
        val fields = listOf("Default search engine", null, "Browsing", "Bing")

        assertTrue(settingsSearchMatcher("BING engine")(fields))
        assertFalse(settingsSearchMatcher("bing translation")(fields))
    }

    @Test fun fullWidthWhitespaceSeparatesChineseTerms() {
        val fields = listOf("\u62E6\u622A\u8BBE\u7F6E", "\u5E7F\u544A\u89C4\u5219 uBlock")

        assertTrue(settingsSearchMatcher("\u5E7F\u544A\u3000\u62E6\u622A")(fields))
        assertFalse(settingsSearchMatcher("\u7FFB\u8BD1")(fields))
    }

    @Test fun blankQueryKeepsEligibleRows() {
        assertTrue(settingsSearchMatcher(" \t\u3000")(listOf("About")))
    }
}
