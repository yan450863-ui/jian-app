package com.cookiejarapps.android.smartcookieweb.ssl

import com.cookiejarapps.android.smartcookieweb.R
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.browser.engine.gecko.await
import mozilla.components.browser.engine.gecko.ext.geckoTrackingProtectionPermission
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.permission.SitePermissions.Status.ALLOWED
import mozilla.components.concept.engine.permission.SitePermissions.Status.BLOCKED
import mozilla.components.concept.engine.permission.SitePermissions.Status.NO_DECISION
import mozilla.components.concept.engine.permission.SitePermissionsStorage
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
    val trackingEnabled: Boolean,
) {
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
