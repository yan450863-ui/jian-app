package com.cookiejarapps.android.smartcookieweb.browser

import android.content.Context
import androidx.annotation.MainThread
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.cookiejarapps.android.smartcookieweb.ssl.SiteConnection
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.SecurityInfo
import mozilla.components.concept.engine.prompt.PromptRequest.SaveLoginPrompt
import mozilla.components.concept.engine.prompt.PromptRequest.SelectLoginPrompt
import mozilla.components.concept.storage.LoginEntry
import mozilla.components.concept.storage.Login
import mozilla.components.lib.dataprotect.SecureAbove22Preferences
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store
import mozilla.components.service.sync.logins.SyncableLoginsStorage

internal class JianPasswords(context: Context, private val scope: CoroutineScope) : Middleware<BrowserState, BrowserAction> {
    private val preferences = UserPreferences(context)
    private val storage by lazy {
        SyncableLoginsStorage(context, lazy { SecureAbove22Preferences(context, "jian_password_keys") })
    }

    @get:MainThread
    @set:MainThread
    var presenter: Presenter? = null

    interface Presenter {
        fun show(offer: Offer)
        fun remove(sessionId: String, promptId: String)
    }

    class Offer(
        val sessionId: String,
        val site: String,
        val request: SaveLoginPrompt,
        val entry: LoginEntry,
        val isCurrent: () -> Boolean,
    )

    data class SavedAccount(val id: String, val origin: String, val username: String)

    suspend fun accounts(): List<SavedAccount> = withContext(Dispatchers.IO) {
        storage.list().map { SavedAccount(it.guid, it.origin, it.username) }
            .sortedWith(compareBy(SavedAccount::origin, SavedAccount::username))
    }

    suspend fun remove(id: String): Boolean = withContext(Dispatchers.IO) { storage.delete(id) }

    suspend fun reveal(id: String): String? = withContext(Dispatchers.IO) { storage.get(id)?.password }

    suspend fun accountsForSite(site: String): List<SavedAccount> = withContext(Dispatchers.IO) {
        val host = URI(site).host ?: return@withContext emptyList()
        storage.getByBaseDomain(host).filter { it.matchesFillSite(site) }
            .map { SavedAccount(it.guid, it.origin, it.username) }.sortedBy(SavedAccount::username)
    }

    suspend fun accountForFill(id: String, site: String): Login? = withContext(Dispatchers.IO) {
        storage.get(id)?.takeIf { it.matchesFillSite(site) }
    }

    @MainThread
    fun save(offer: Offer, onResult: (Boolean) -> Unit) {
        if (!offer.isCurrent()) {
            offer.request.onDismiss()
            return
        }
        scope.launch {
            val saved = passwordResult {
                withContext(Dispatchers.IO) { storage.addOrUpdate(offer.entry) }
            } != null
            if (saved) offer.request.onConfirm(offer.entry) else offer.request.onDismiss()
            onResult(saved)
        }
    }

    override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
        when (action) {
            is ContentAction.UpdatePromptRequestAction -> when (val prompt = action.promptRequest) {
                is SaveLoginPrompt -> {
                    val stateAtRequest = store.state
                    scope.launch { offer(store, stateAtRequest, action.sessionId, prompt) }
                    return
                }
                is SelectLoginPrompt -> {
                    scope.launch { prompt.onDismiss() }
                    return
                }
                else -> Unit
            }
            is ContentAction.ConsumePromptRequestAction -> if (action.promptRequest is SaveLoginPrompt) {
                scope.launch { presenter?.remove(action.sessionId, action.promptRequest.uid) }
                return
            }
            is ContentAction.ReplacePromptRequestAction -> {
                val prompt = action.promptRequest
                if (prompt is SaveLoginPrompt || prompt is SelectLoginPrompt) {
                    val stateAtRequest = store.state
                    scope.launch {
                        presenter?.remove(action.sessionId, action.previousPromptUid)
                        if (prompt is SaveLoginPrompt) offer(store, stateAtRequest, action.sessionId, prompt)
                        if (prompt is SelectLoginPrompt) prompt.onDismiss()
                    }
                    return
                }
            }
            else -> Unit
        }
        next(action)
    }

    private fun offer(
        store: Store<BrowserState, BrowserAction>,
        stateAtRequest: BrowserState,
        sessionId: String,
        request: SaveLoginPrompt,
    ) {
        val tab = stateAtRequest.selectedTab?.takeIf { it.id == sessionId }
        val engine = tab?.engineState?.engineSession
        val entry = request.logins.singleOrNull()
        val site = tab?.let { passwordOrigin(it.content.url) }
        val target = presenter
        if (tab == null || tab.content.private || tab.contextId != null || engine == null || entry == null ||
            site == null || target == null || !maySavePasswordForSite(site, entry)
        ) {
            request.onDismiss()
            return
        }

        fun isCurrent(): Boolean {
            if (!preferences.saveSitePasswords || presenter !== target) return false
            val current = store.state.selectedTab ?: return false
            if (current.id != sessionId || current.content.private || current.contextId != null ||
                current.engineState.engineSession !== engine || current.engineState.crashed
            ) return false
            val content = current.content
            val security = content.securityInfo as? SecurityInfo.Secure ?: return false
            return passwordOrigin(content.url) == site &&
                SiteConnection.forPage(content.url, security.host, true, false).status == SiteConnection.Status.VERIFIED
        }

        if (isCurrent()) target.show(Offer(sessionId, site, request, entry, ::isCurrent)) else request.onDismiss()
    }
}

internal fun passwordOrigin(url: String): String? {
    val uri = try { URI(url) } catch (_: URISyntaxException) { return null }
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    val port = uri.port
    if (port !in -1..65535 || port == 0) return null
    return if (port == -1 || port == 443) "https://$host" else "https://$host:$port"
}

internal fun maySavePasswordForSite(site: String, entry: LoginEntry): Boolean =
    entry.password.isNotEmpty() && entry.httpRealm == null && passwordOrigin(entry.origin) == site &&
        entry.formActionOrigin?.let(::passwordOrigin) == site

private fun Login.matchesFillSite(site: String): Boolean =
    password.isNotEmpty() && httpRealm == null && passwordOrigin(origin) == site &&
        formActionOrigin?.let(::passwordOrigin) == site

internal suspend fun <Result : Any> passwordResult(block: suspend () -> Result?): Result? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
