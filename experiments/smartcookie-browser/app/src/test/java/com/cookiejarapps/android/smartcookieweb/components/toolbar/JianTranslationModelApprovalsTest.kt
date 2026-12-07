package com.cookiejarapps.android.smartcookieweb.components.toolbar

import mozilla.components.concept.engine.translate.Language
import mozilla.components.concept.engine.translate.TranslationPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JianTranslationModelApprovalsTest {
    private val englishToSimplified = TranslationPair("en", "zh-Hans")
    private val saved = mutableSetOf<String>()

    private fun approvals() = JianTranslationModelApprovals(saved::contains) { saved.add(it) }

    @Test fun approvedPairSurvivesRecreationWithoutAuthorizingOtherDirectionsOrScripts() {
        val first = approvals()
        assertFalse(first.allows(englishToSimplified, privateMode = false))
        first.remember(englishToSimplified, privateMode = false)

        val recreated = approvals()
        assertTrue(recreated.allows(TranslationPair("EN", "zh-hans"), privateMode = false))
        assertFalse(recreated.allows(TranslationPair("zh-Hans", "en"), privateMode = false))
        assertFalse(recreated.allows(TranslationPair("fr", "zh-Hans"), privateMode = false))
        assertFalse(recreated.allows(TranslationPair("en", "zh-Hant"), privateMode = false))
    }

    @Test fun privateApprovalIsSeparateAndNeverPersisted() {
        val active = approvals()
        active.remember(englishToSimplified, privateMode = true)
        assertTrue(active.allows(englishToSimplified, privateMode = true))
        assertFalse(active.allows(englishToSimplified, privateMode = false))
        assertTrue(saved.isEmpty())

        active.clearPrivate()
        active.remember(englishToSimplified, privateMode = false)
        assertFalse(active.allows(englishToSimplified, privateMode = true))
    }

    @Test fun incompleteLanguagePairsCannotBeApproved() {
        val active = approvals()
        val missingSource = TranslationPair(null, "zh-Hans")
        val emptyTarget = TranslationPair("en", "")
        active.remember(missingSource, privateMode = false)
        active.remember(emptyTarget, privateMode = true)
        assertTrue(saved.isEmpty())
        assertFalse(active.allows(missingSource, privateMode = false))
        assertFalse(active.allows(emptyTarget, privateMode = true))
    }

    @Test fun chineseRegionAndScriptSelectTheMatchingModel() {
        val traditional = Language("zh-Hant", "Traditional")
        val simplified = Language("zh-Hans", "Simplified")
        val generic = Language("zh", "Chinese")
        val languages = listOf(traditional, simplified, generic)

        assertEquals(simplified, findTranslationLanguage(languages, "zh-CN"))
        assertEquals(simplified, findTranslationLanguage(languages, "zh-Hans-TW"))
        assertEquals(traditional, findTranslationLanguage(languages, "zh-TW"))
        assertEquals(generic, findTranslationLanguage(listOf(generic), "zh-CN"))
        assertNull(findTranslationLanguage(listOf(traditional), "zh-CN"))
    }
}
