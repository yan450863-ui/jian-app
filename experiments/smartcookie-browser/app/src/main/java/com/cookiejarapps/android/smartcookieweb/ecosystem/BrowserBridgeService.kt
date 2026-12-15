package com.cookiejarapps.android.smartcookieweb.ecosystem

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import cn.jian.ecosystem.browser.IBrowserBridge
import com.cookiejarapps.android.smartcookieweb.BuildConfig
import com.cookiejarapps.android.smartcookieweb.browser.spaces.BrowseSpace
import com.cookiejarapps.android.smartcookieweb.ext.components
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

class BrowserBridgeService : Service() {
    private val replyDescriptor = ThreadLocal<ParcelFileDescriptor>()
    private val bridge = object : IBrowserBridge.Stub() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = try {
            super.onTransact(code, data, reply, flags)
        } finally {
            replyDescriptor.get()?.let { descriptor -> runCatching { descriptor.close() } }
            replyDescriptor.remove()
        }

        override fun getCapabilities(): Bundle {
            val uid = checkCaller()
            return respond {
                val app = applicationContext.components
                val enabled = MultiAppAccess.enabled(applicationContext)
                bridgeStatus(if (enabled) "OK" else "DISABLED").apply {
                    putInt("protocolVersion", 3)
                    putInt("minPeerProtocol", 2)
                    putStringArray("capabilities", arrayOf(READ_CAPABILITY, "browser.snapshot", "browser.scroll", CLICK_CAPABILITY,
                        BACKGROUND_CAPABILITY, "browser.consent.in_agent", "browser.background.blank",
                        "browser.background.shared", "browser.control.renewable", "browser.scroll.report",
                        "browser.automation.v1", "browser.navigation.https", "browser.background.spaces.v1"))
                    putInt("maxBytes", EcosystemPageRead.MAX_BYTES)
                    putBoolean("enabled", enabled)
                    putString("authorizationState", when {
                        !enabled -> "DISABLED"
                        app.ecosystemPageRead.hasAuthorization(uid, app.taskStore) -> "AUTHORIZED"
                        else -> "PENDING_AUTHORIZATION"
                    })
                }
            }
        }

        override fun readPage(grant: String?): Bundle {
            val uid = checkCaller()
            if (grant == null || !validToken(grant)) return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondWithPage { app.ecosystemPageRead.read(uid, grant, app.store) }
        }

        override fun getSnapshot(session: String?): Bundle {
            val uid = checkCaller()
            if (session == null || !validToken(session)) return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondWithPage { app.ecosystemPageRead.snapshot(uid, session, app.taskStore) }
        }

        override fun scroll(session: String?, deltaY: Int): Bundle {
            val uid = checkCaller()
            if (session == null || !validToken(session) || !validScrollDelta(deltaY)) return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondEnabled {
                val result = app.ecosystemPageRead.scroll(uid, session, deltaY, app.taskStore)
                bridgeStatus(result.status).apply {
                    result.report?.let { report ->
                        putString("scrollState", report.state)
                        report.values.forEach { (key, value) -> putDouble(key, value) }
                    }
                }
            }
        }

        override fun prepareClick(session: String?, snapshot: String?, target: String?): Bundle {
            val uid = checkCaller()
            if (session == null || !validToken(session) || snapshot == null || !validToken(snapshot) ||
                target == null || target.length !in 1..2 || target.any { it !in '0'..'9' }) return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondEnabled {
                val (status, actionGrant) = app.ecosystemPageRead.prepareClick(uid, session, snapshot, target, app.taskStore)
                bridgeStatus(status).apply { actionGrant?.let { putString("actionGrant", it) } }
            }
        }

        override fun revoke(session: String?): Bundle {
            val uid = checkCaller()
            if (session == null || !validToken(session)) return bridgeStatus("BAD_ARGS")
            return respond { bridgeStatus(applicationContext.components.ecosystemPageRead.revoke(uid, session)) }
        }

        override fun openBackground(url: String?): Bundle = openBackgroundInSpace(url, BrowseSpace.AI.key)

        override fun openBackgroundInSpace(url: String?, space: String?): Bundle {
            val uid = checkCaller()
            val target = BrowseSpace.forTask(space) ?: return bridgeStatus("BAD_ARGS")
            if (backgroundTaskUrl(url) == null) return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondEnabled {
                val store = if (target == BrowseSpace.AI) app.spaces.ai.store else app.store
                val (status, session) = app.ecosystemPageRead.openBackground(uid, url, store, app.tabsUseCases, target)
                bridgeStatus(status).apply {
                    putString("space", target.key)
                    session?.let { putString("session", it) }
                }
            }
        }

        override fun offerExistingTabs(control: Boolean): Bundle {
            val uid = checkCaller()
            val app = applicationContext.components
            return respondEnabled { localConsent.offer(uid, control, app.store) }
        }

        override fun grantExistingTab(offer: String?, index: Int): Bundle {
            val uid = checkCaller()
            val app = applicationContext.components
            return respondEnabled {
                localConsent.grant(uid, offer, index, app.store, app.ecosystemPageRead) {
                    MultiAppAccess.enabled(applicationContext)
                }
            }
        }

        override fun describeClick(grant: String?): Bundle {
            val uid = checkCaller()
            if (grant == null || !validToken(grant)) return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondEnabled {
                val click = app.ecosystemPageRead.peekClick(uid, grant, app.taskStore) ?: return@respondEnabled bridgeStatus("STALE")
                bridgeStatus("OK").apply {
                    putString("origin", click.origin)
                    putString("label", click.target.label)
                }
            }
        }

        override fun finishClick(grant: String?, approved: Boolean): Bundle {
            val uid = checkCaller()
            if (grant == null || !validToken(grant)) return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respond {
                if (approved && !MultiAppAccess.enabled(applicationContext)) return@respond bridgeStatus("DISABLED")
                val page = app.ecosystemPageRead
                val click = page.claimClick(uid, grant, app.taskStore) ?: return@respond bridgeStatus("STALE")
                if (approved) bridgeStatus(page.confirmClick(uid, click, app.taskStore))
                else {
                    page.dismissClick(uid, click)
                    bridgeStatus("DENIED")
                }
            }
        }

        override fun readAutomation(session: String?, options: Bundle?): Bundle {
            val uid = checkCaller()
            if (session == null || !validToken(session) || options?.keySet() != setOf("json")) return bridgeStatus("BAD_ARGS")
            val query = automationReadOptions(options.getString("json")) ?: return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondJson { app.ecosystemPageRead.readAutomation(uid, session, query, app.taskStore) }
        }

        override fun prepareAction(session: String?, snapshot: String?, target: String?, action: Bundle?): Bundle {
            val uid = checkCaller()
            if (session == null || !validToken(session) || snapshot == null || !validToken(snapshot) ||
                target != null && target.isNotEmpty() && target.toIntOrNull()?.takeIf { it > 0 } == null ||
                action?.keySet() != setOf("json")) return bridgeStatus("BAD_ARGS")
            val command = automationCommand(action.getString("json")) ?: return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondEnabled {
                val (status, grant) = app.ecosystemPageRead.prepareAction(uid, session, snapshot, target, command, app.taskStore)
                bridgeStatus(status).apply { grant?.let { putString("actionGrant", it) } }
            }
        }

        override fun describeAction(grant: String?): Bundle {
            val uid = checkCaller()
            if (grant == null || !validToken(grant)) return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondEnabled {
                val consent = app.ecosystemPageRead.peekAction(uid, grant, app.taskStore) ?: return@respondEnabled bridgeStatus("STALE")
                bridgeStatus("OK").apply {
                    putString("origin", consent.origin)
                    putString("label", consent.target?.label?.takeIf(String::isNotBlank) ?: consent.command.optString("action"))
                    putString("action", consent.command.optString("action"))
                    putBoolean("submit", consent.command.optBoolean("submit"))
                }
            }
        }

        override fun finishAction(grant: String?, approved: Boolean): Bundle {
            val uid = checkCaller()
            if (grant == null || !validToken(grant)) return bridgeStatus("BAD_ARGS")
            val app = applicationContext.components
            return respondJson {
                val consent = app.ecosystemPageRead.claimAction(uid, grant, app.taskStore)
                    ?: return@respondJson automationFailure("stale_snapshot", "stale")
                if (approved) app.ecosystemPageRead.confirmAction(uid, consent, app.taskStore)
                else {
                    app.ecosystemPageRead.dismissAction(uid, consent)
                    automationFailure("user_declined", "rejected")
                }
            }
        }

        private fun respondJson(operation: suspend () -> JSONObject): Bundle = try {
            val result = onMain {
                if (!MultiAppAccess.enabled(applicationContext)) return@onMain automationFailure("multi_app_disabled", "rejected")
                val value = operation()
                if (MultiAppAccess.enabled(applicationContext)) value else automationFailure("multi_app_disabled", "rejected")
            } ?: return bridgeBusyStatus()
            val descriptor = openReadOnly(result.toString())
            replyDescriptor.set(descriptor)
            bridgeStatus("OK").apply {
                putString("mimeType", "application/json; charset=utf-8")
                putParcelable("body", descriptor)
            }
        } catch (_: IOException) {
            bridgeStatus("INTERNAL")
        } catch (_: RuntimeException) {
            bridgeStatus("INTERNAL")
        }

        private fun respondWithPage(operation: suspend () -> PageReadResult): Bundle {
            return try {
                val result = onMain {
                    if (!MultiAppAccess.enabled(applicationContext)) return@onMain PageReadResult("DISABLED")
                    val page = operation()
                    if (MultiAppAccess.enabled(applicationContext)) page else PageReadResult("DISABLED")
            } ?: return bridgeBusyStatus()
                val body = result.text ?: return bridgeStatus(result.status)
                bridgeStatus("OK").apply {
                    putString("mimeType", "text/plain; charset=utf-8")
                    val descriptor = openReadOnly(body)
                    replyDescriptor.set(descriptor)
                    putParcelable("body", descriptor)
                    result.nextAction?.let { putString("nextAction", it) }
                    result.targetState?.let { putString("targetState", it) }
                    result.viewport?.values?.forEach { (key, value) -> putDouble(key, value) }
                    result.snapshot?.let {
                        putString("snapshot", it)
                        putParcelableArrayList("targets", ArrayList(result.targets.map { target ->
                            Bundle().apply {
                                putString("id", target.id)
                                putString("kind", target.kind)
                                putString("label", target.label)
                            }
                        }))
                    }
                }
            } catch (_: IOException) {
                bridgeStatus("INTERNAL")
            } catch (_: RuntimeException) {
                bridgeStatus("INTERNAL")
            }
        }
    }

    private fun respondEnabled(operation: suspend () -> Bundle): Bundle = respond {
        if (MultiAppAccess.enabled(applicationContext)) operation() else bridgeStatus("DISABLED")
    }

    private fun respond(operation: suspend () -> Bundle): Bundle = try {
        onMain(operation) ?: bridgeBusyStatus()
    } catch (_: RuntimeException) {
        bridgeStatus("INTERNAL")
    }

    private fun <Result> onMain(operation: suspend () -> Result): Result? = runBlocking {
        withTimeoutOrNull(1_250) { withContext(Dispatchers.Main.immediate) { operation() } }
    }

    override fun onBind(intent: Intent?): IBinder? =
        bridge.takeIf { BuildConfig.JIAN_ECOSYSTEM && intent?.action == BRIDGE_ACTION }

    private fun checkCaller(): Int {
        val uid = Binder.getCallingUid()
        if (!BuildConfig.JIAN_ECOSYSTEM || !packageManager.isBridgePeer(packageName, uid)) {
            throw SecurityException("Browser bridge caller is not allowed")
        }
        return uid
    }

    private fun openReadOnly(text: String): ParcelFileDescriptor {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > EcosystemPageRead.MAX_BYTES) throw IOException("Page exceeds bridge limit")
        val backing = File.createTempFile("jian-page-", null, cacheDir)
        try {
            val output = backing.outputStream()
            try {
                val input = ParcelFileDescriptor.open(backing, ParcelFileDescriptor.MODE_READ_ONLY)
                try {
                    if (!backing.delete()) throw IOException("Could not unlink bridge buffer")
                    output.write(bytes)
                    return input
                } catch (error: Exception) {
                    input.close()
                    throw error
                }
            } finally {
                output.close()
            }
        } finally {
            if (backing.exists()) backing.delete()
        }
    }
}

internal const val DOT_PACKAGE = "io.github.jackwener.dsh.linux.standalone"
internal const val READ_CAPABILITY = "browser.read"
internal const val CONTROL_CAPABILITY = "browser.control"
internal const val CLICK_CAPABILITY = "browser.click"
internal const val BACKGROUND_CAPABILITY = "browser.background.open"
internal const val BRIDGE_ACTION = "cn.jian.ecosystem.BROWSER_BRIDGE"

internal fun validToken(token: String): Boolean = token.length == 36 && token.all { it in '0'..'9' || it in 'a'..'f' || it == '-' }

internal fun PackageManager.isBridgePeer(browserPackage: String, uid: Int): Boolean = try {
    getPackagesForUid(uid)?.singleOrNull() == DOT_PACKAGE &&
        getPackageUid(DOT_PACKAGE, 0) == uid && checkSignatures(browserPackage, DOT_PACKAGE) == PackageManager.SIGNATURE_MATCH
} catch (_: PackageManager.NameNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

internal val localConsent = InAgentConsent()

internal fun bridgeStatus(status: String): Bundle = Bundle().apply { putString("status", status) }

internal fun bridgeBusyStatus(): Bundle = bridgeStatus("BUSY").apply {
    // Binder methods are synchronous. Give callers a stable retry hint when the
    // page operation could not finish within the bounded main-thread window.
    putLong("retryAfterMs", 350L)
}
