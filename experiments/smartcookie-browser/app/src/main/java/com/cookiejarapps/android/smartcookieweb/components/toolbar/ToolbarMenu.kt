package com.cookiejarapps.android.smartcookieweb.components.toolbar

import mozilla.components.browser.menu.BrowserMenuBuilder
import mozilla.components.browser.menu.item.BrowserMenuItemToolbar

interface ToolbarMenu {
    sealed class Item {
        data object Settings : Item()
        data class RequestDesktop(val isChecked: Boolean) : Item()
        data class SiteDisplay(val tabId: String, val host: String) : Item()
        data object SiteInformation : Item()
        data object FindInPage : Item()
        data class ReaderMode(val tabId: String) : Item()
        data class SaveOffline(val tabId: String, val url: String) : Item()
        data object Share : Item()
        data class Back(val viewHistory: Boolean) : Item()
        data class Forward(val viewHistory: Boolean) : Item()
        data class Reload(val bypassCache: Boolean) : Item()
        data object Stop : Item()
        data class AddToHomeScreen(val tabId: String, val url: String) : Item()
        data class InstallWebsite(val tabId: String, val url: String) : Item()
        data object NewTab : Item()
        data object NewPrivateTab : Item()
        data object OpenInApp : Item()
        data object Bookmarks : Item()
        data object Home : Item()
        data object History : Item()
        data object Print : Item()
        data object PDF : Item()
    }

    val menuBuilder: BrowserMenuBuilder
    val menuToolbar: BrowserMenuItemToolbar
}
