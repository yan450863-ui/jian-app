package com.cookiejarapps.android.smartcookieweb.settings.fragment

import com.cookiejarapps.android.smartcookieweb.browser.JianPasswords.SavedAccount
import org.junit.Assert.assertEquals
import org.junit.Test

class JianPasswordSearchTest {
    private val first = SavedAccount("entry-one", "https://mail.example.test", "ExampleUser")
    private val second = SavedAccount("entry-two", first.origin, "OtherUser")
    private val third = SavedAccount("entry-three", "https://files.example.test:8443", "")
    private val accounts = listOf(first, second, third)

    @Test fun matchesMixedCaseTermsAcrossSiteAndUsername() {
        assertEquals(listOf(first), filterSavedAccounts(accounts, "MAIL　exampleUSER"))
        assertEquals(listOf(third), filterSavedAccounts(accounts, "files 8443"))
    }

    @Test fun keepsOrderAndDistinctAccountsForOneSite() {
        assertEquals(listOf(first, second), filterSavedAccounts(accounts, "mail.example"))
        assertEquals(accounts, filterSavedAccounts(accounts, " \t　"))
    }

    @Test fun ignoresInternalIdsAndRequiresEveryTerm() {
        assertEquals(emptyList<SavedAccount>(), filterSavedAccounts(accounts, "entry-one"))
        assertEquals(emptyList<SavedAccount>(), filterSavedAccounts(accounts, "ExampleUser files"))
    }
}
