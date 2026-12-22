package com.cookiejarapps.android.smartcookieweb.request

import android.content.Context
import androidx.navigation.NavController
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.home.HomeFragmentDirections
import com.cookiejarapps.android.smartcookieweb.ecosystem.BLANK_TASK_URL
import com.cookiejarapps.android.smartcookieweb.ecosystem.backgroundOrigin
import com.cookiejarapps.android.smartcookieweb.ext.components
import mozilla.components.browser.errorpages.ErrorPages
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.request.ErrorType
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.request.RequestInterceptor
import mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse
import java.lang.ref.WeakReference
import androidx.preference.PreferenceManager
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.concept.engine.prompt.PromptRequest
import mozilla.components.lib.state.Middleware


class AppRequestInterceptor(val context: Context) : RequestInterceptor {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    internal val popupGuard: Middleware<BrowserState, BrowserAction> = { _, next, action ->
        val popup = (action as? ContentAction.UpdatePromptRequestAction)?.promptRequest as? PromptRequest.Popup
        if (popup != null && prefs.getBoolean("jian_block_popups", true)) {
            android.os.Handler(android.os.Looper.getMainLooper()).post { popup.onDeny() }
        } else next(action)
    }

    private val internalSchemes = setOf("about", "blob", "data", "javascript", "moz-extension", "resource", "file", "content", "view-source")

    private var navController: WeakReference<NavController>? = null

    fun setNavController(navController: NavController) {
        this.navController = WeakReference(navController)
    }

    override fun onLoadRequest(
        engineSession: EngineSession,
        uri: String,
        lastUri: String?,
        hasUserGesture: Boolean,
        isSameDomain: Boolean,
        isRedirect: Boolean,
        isDirectNavigation: Boolean,
        isSubframeRequest: Boolean
    ): InterceptionResponse? {
        val taskOrigin = context.components.ecosystemPageRead.backgroundOriginFor(engineSession)
        if (taskOrigin != null) {
            if (taskOrigin == BLANK_TASK_URL) return if (uri == BLANK_TASK_URL) null else InterceptionResponse.Deny
            val origin = backgroundOrigin(uri)
            return if (origin == null || (!isSubframeRequest && origin != taskOrigin)) InterceptionResponse.Deny else null
        }
        val scheme = android.net.Uri.parse(uri).scheme?.lowercase()
        val web = scheme == "https" || scheme == "http"
        if (!web && scheme != null && scheme !in internalSchemes &&
            (isSubframeRequest || isRedirect || !hasUserGesture || prefs.getBoolean("jian_deny_apps", false))) {
            return InterceptionResponse.Deny
        }
        // Preserve server redirects, explicit navigation and embedded site content.
        if (web && !isSubframeRequest && !isDirectNavigation && !hasUserGesture && !isRedirect && !isSameDomain &&
            prefs.getBoolean("jian_block_cross_site", true)) {
            // The last request can be a denied app link, not the visible document.
            val source = context.components.store.state.tabs.firstOrNull {
                it.engineState.engineSession === engineSession
            }?.content?.url ?: lastUri
            if (source != null && (source.startsWith("https://") || source.startsWith("http://")) &&
                !android.net.Uri.parse(source).host.equals(android.net.Uri.parse(uri).host, ignoreCase = true)) {
                return InterceptionResponse.Deny
            }
        }
        val response = context.components.appLinksInterceptor.onLoadRequest(
           engineSession, uri, lastUri, hasUserGesture, isSameDomain, isRedirect,
           isDirectNavigation, isSubframeRequest
       )

        if (response == null && !isSubframeRequest && !isDirectNavigation) {
            val components = context.components
            val tab = components.store.state.tabs.firstOrNull { it.engineState.engineSession === engineSession }
            if (tab != null) components.siteMode.beforeWebNavigation(tab, uri, engineSession)
        }

        return response
    }

    override fun onErrorRequest(
        session: EngineSession,
        errorType: ErrorType,
        uri: String?
    ): RequestInterceptor.ErrorResponse {
        val riskLevel = getErrorCategory(errorType)

        if (uri == "about:homepage") {
            /* This needs to be in onErrorRequest because onLoadRequest doesn't load on about pages due to a GeckoView bug
            * We don't need to (and can't) check whether the URL was loaded by a link, whether the user entered the URL, or whether the browser opened it
            * This doesn't matter though - GeckoView blocks web pages from loading about URLs already
            */
            val selected = context.components.store.state.selectedTab
            val navigation = navController?.get()
            if (selected?.engineState?.engineSession === session && selected.content.url == uri &&
                navigation?.currentDestination?.id == R.id.browserFragment) {
                navigation.navigate(
                    HomeFragmentDirections.actionGlobalHome(focusOnAddressBar = false)
                )
            }

            return RequestInterceptor.ErrorResponse("resource://android/assets/homepage.html")
        }

        val errorPageUri = ErrorPages.createUrlEncodedErrorPage(
            context = context,
            errorType = errorType,
            uri = uri,
            htmlResource = riskLevel.htmlRes
        )

        return RequestInterceptor.ErrorResponse(errorPageUri)
    }

    private fun getErrorCategory(errorType: ErrorType): ErrorCategory = when (errorType) {
        ErrorType.UNKNOWN,
        ErrorType.ERROR_CORRUPTED_CONTENT,
        ErrorType.ERROR_CONTENT_CRASHED,
        ErrorType.ERROR_CONNECTION_REFUSED,
        ErrorType.ERROR_LOCAL_NETWORK_ACCESS_DENIED,
        ErrorType.ERROR_NO_INTERNET,
        ErrorType.ERROR_NET_INTERRUPT,
        ErrorType.ERROR_NET_TIMEOUT,
        ErrorType.ERROR_NET_RESET,
        ErrorType.ERROR_UNSAFE_CONTENT_TYPE,
        ErrorType.ERROR_REDIRECT_LOOP,
        ErrorType.ERROR_INVALID_CONTENT_ENCODING,
        ErrorType.ERROR_MALFORMED_URI,
        ErrorType.ERROR_FILE_NOT_FOUND,
        ErrorType.ERROR_FILE_ACCESS_DENIED,
        ErrorType.ERROR_PROXY_CONNECTION_REFUSED,
        ErrorType.ERROR_OFFLINE,
        ErrorType.ERROR_UNKNOWN_HOST,
        ErrorType.ERROR_UNKNOWN_SOCKET_TYPE,
        ErrorType.ERROR_UNKNOWN_PROXY_HOST,
        ErrorType.ERROR_HTTPS_ONLY,
        ErrorType.ERROR_UNKNOWN_PROTOCOL -> ErrorCategory.Network

        ErrorType.ERROR_SECURITY_BAD_CERT,
        ErrorType.ERROR_SECURITY_SSL,
        ErrorType.ERROR_BAD_HSTS_CERT,
        ErrorType.ERROR_PORT_BLOCKED -> ErrorCategory.SSL

        ErrorType.ERROR_HARMFULADDON_URI,
        ErrorType.ERROR_SAFEBROWSING_HARMFUL_URI,
        ErrorType.ERROR_SAFEBROWSING_PHISHING_URI,
        ErrorType.ERROR_SAFEBROWSING_MALWARE_URI,
        ErrorType.ERROR_SAFEBROWSING_UNWANTED_URI -> ErrorCategory.Malware
    }

    internal enum class ErrorCategory(val htmlRes: String) {
        Network(NETWORK_ERROR_PAGE),
        SSL(SSL_ERROR_PAGE),
        Malware(MALWARE_ERROR_PAGE),
    }

    companion object {
        internal const val NETWORK_ERROR_PAGE = "network_error_page.html"
        internal const val SSL_ERROR_PAGE = "ssl_error_page.html"
        internal const val MALWARE_ERROR_PAGE = "malware_error_page.html"
    }
}
