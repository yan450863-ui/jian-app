package com.cookiejarapps.android.smartcookieweb.ssl

import com.cookiejarapps.android.smartcookieweb.R
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.browser.engine.gecko.await
import mozilla.components.browser.engine.gecko.ext.geckoTrackingProtectionPermission
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.permission.SitePermissions.Status.ALLOWED
import mozilla.components.concept.engine.permission.SitePermissions.Status.BLOCKED
import mozilla.components.concept.engine.permission.SitePermissions.Status.NO_DECISION
import mozilla.components.concept.engine.permission.SitePermissionsStorage
import mozilla.components.lib.publicsuffixlist.PublicSuffixList
import mozilla.components.support.ktx.kotlin.getOrigin
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION
import org.mozilla.geckoview.StorageController

internal class JianSiteControls(
    private val storage: StorageController,
    private val sitePermissions: SitePermissionsStorage,
    private val savedPermissions: SitePermissionsStorage,
    private val publicSuffixList: PublicSuffixList,
    val trackingEnabled: Boolean,
) {
    suspend fun siteDataDomain(page: SessionState): String? {
        val host = page.siteDataHost() ?: return null
        return publicSuffixList.getPublicSuffixPlusOne(host).await()
    }

    suspend fun openSiteDataDomains(pages: List<SessionState>): List<String> = withTimeout(3_000) {
        siteDataDomains(pages) { host -> publicSuffixList.getPublicSuffixPlusOne(host).await() }
    }

    suspend fun siteDataDomainForInput(input: String): String? = withTimeout(3_000) {
        val host = siteDataInputHost(input) ?: return@withTimeout null
        publicSuffixList.getPublicSuffixPlusOne(host).await()
    }

    suspend fun clearSiteData(domain: String) = withTimeout(CLEAR_DATA_TIMEOUT_MS) {
        val flags = StorageController.ClearFlags.COOKIES or StorageController.ClearFlags.DOM_STORAGES
        storage.clearDataFromBaseDomain(domain, flags).await()
        Unit
    }

    suspend fun clearLoginCookies() = withTimeout(CLEAR_DATA_TIMEOUT_MS) {
        val flags = StorageController.ClearFlags.COOKIES or StorageController.ClearFlags.AUTH_SESSIONS
        storage.clearData(flags).await()
        Unit
    }

    suspend fun decisions(origin: String): List<Pair<Int, Int>> {
        val record = sitePermissions.findSitePermissionsBy(origin, includeTemporary = false, private = false)
        return listOf(
            R.string.jian_site_camera to record?.camera,
            R.string.jian_site_microphone to record?.microphone,
            R.string.jian_site_location to record?.location,
            R.string.jian_site_notifications to record?.notification,
        ).mapNotNull { (label, decision) ->
            when (decision) {
                ALLOWED -> label to R.string.jian_site_permission_allowed
                BLOCKED -> label to R.string.jian_site_permission_blocked
                else -> null
            }
        }
    }

    suspend fun resetDecisions(origin: String, isCurrent: () -> Boolean): Boolean {
        val saved = savedPermissions.findSitePermissionsBy(origin, private = false) ?: return false
        val permissions = withTimeoutOrNull(3000) { storage.getPermissions(origin, false).await() ?: emptyList() }
            ?: return false
        val content = permissions.filter { permission ->
            !permission.privateMode && permission.uri.getOrigin() == origin &&
                (permission.permission == PERMISSION_GEOLOCATION || permission.permission == PERMISSION_DESKTOP_NOTIFICATION)
        }
        if (!isCurrent()) return false
        withContext(NonCancellable) {
            savedPermissions.update(
                saved.copy(camera = NO_DECISION, microphone = NO_DECISION, location = NO_DECISION, notification = NO_DECISION),
                private = false,
            )
            content.forEach { storage.setPermission(it, VALUE_PROMPT) }
        }
        return true
    }

    fun trackingPermission(page: SessionState): ContentPermission? {
        val session = page.engineState.engineSession as? GeckoEngineSession ?: return null
        return session.geckoTrackingProtectionPermission?.takeIf { permission ->
            permission.privateMode == page.content.private &&
                trackingOrigin(page.content.url)?.let { it == trackingOrigin(permission.uri) } == true
        }
    }

    fun setTracking(page: SessionState, permission: ContentPermission, enabled: Boolean): Boolean {
        if (!trackingEnabled || page.content.private || trackingPermission(page) !== permission) return false
        storage.setPermission(permission, if (enabled) VALUE_DENY else VALUE_ALLOW)
        return true
    }

    private fun trackingOrigin(url: String): URI? {
        val uri = try { URI(url) } catch (_: URISyntaxException) { return null }
        val host = uri.host ?: return null
        val defaultPort = when (uri.scheme?.lowercase(Locale.ROOT)) {
            "http" -> 80
            "https" -> 443
            else -> return null
        }
        val port = uri.port.takeUnless { it == defaultPort || it == 443 } ?: -1
        return URI("https", null, host, port, null, null, null)
    }
}

private const val CLEAR_DATA_TIMEOUT_MS = 10_000L

internal suspend fun siteDataDomains(
    pages: List<SessionState>,
    resolve: suspend (String) -> String?,
): List<String> = pages.asSequence()
    .mapNotNull { it.siteDataHost() }
    .distinct()
    .toList()
    .mapNotNull { resolve(it) }
    .distinct()
    .sorted()

private fun SessionState.siteDataHost(): String? =
    if (content.private || contextId != null) null else siteDataHost(content.url)

internal fun siteDataHost(url: String): String? {
    val uri = try { URI(url) } catch (_: URISyntaxException) { return null }
    return siteDataHost(uri)
}

private fun siteDataHost(uri: URI): String? {
    if (!uri.scheme.equals("http", true) && !uri.scheme.equals("https", true)) return null
    if (uri.rawUserInfo != null) return null
    val host = uri.host?.trimEnd('.')?.lowercase(Locale.ROOT) ?: return null
    return host.takeIf { '.' in it && ':' !in it && it.substringAfterLast('.').any(Char::isLetter) }
}

private val bareSiteHost = Regex("[A-Za-z0-9.-]+")

internal fun siteDataInputHost(input: String): String? {
    val value = input.trim()
    if (value.length !in 1..4096) return null
    val url = if (bareSiteHost.matches(value)) "https://$value" else value
    val uri = try { URI(url) } catch (_: URISyntaxException) { return null }
    if (uri.port !in -1..65535 || uri.port == 0 || uri.rawAuthority?.endsWith(':') == true) return null
    return siteDataHost(uri)?.takeIf { it.length <= 253 }
}

internal suspend fun <T> siteControlResult(block: suspend () -> T): T? = try {
    block()
} catch (_: TimeoutCancellationException) {
    null
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
