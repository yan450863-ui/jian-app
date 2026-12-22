package com.cookiejarapps.android.smartcookieweb.integration

import android.content.Context
import android.os.Environment
import android.view.View
import androidx.fragment.app.FragmentManager
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianCleanLink
import com.cookiejarapps.android.smartcookieweb.databinding.FragmentBrowserBinding
import com.cookiejarapps.android.smartcookieweb.utils.copyCleanLink
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.HitResult
import mozilla.components.feature.app.links.AppLinksUseCases
import mozilla.components.feature.contextmenu.ContextMenuCandidate
import mozilla.components.feature.contextmenu.ContextMenuCandidate.Companion.createAddContactCandidate
import mozilla.components.feature.contextmenu.ContextMenuCandidate.Companion.createCopyEmailAddressCandidate
import mozilla.components.feature.contextmenu.ContextMenuCandidate.Companion.createCopyImageLocationCandidate
import mozilla.components.feature.contextmenu.ContextMenuCandidate.Companion.createCopyLinkCandidate
import mozilla.components.feature.contextmenu.ContextMenuCandidate.Companion.createOpenImageInNewTabCandidate
import mozilla.components.feature.contextmenu.ContextMenuCandidate.Companion.createSaveImageCandidate
import mozilla.components.feature.contextmenu.ContextMenuCandidate.Companion.createShareEmailAddressCandidate
import mozilla.components.feature.contextmenu.ContextMenuCandidate.Companion.createShareLinkCandidate
import mozilla.components.feature.contextmenu.ContextMenuFeature
import mozilla.components.feature.contextmenu.ContextMenuUseCases
import mozilla.components.feature.tabs.TabsUseCases
import mozilla.components.support.base.feature.LifecycleAwareFeature
import mozilla.components.ui.widgets.DefaultSnackbarDelegate
import java.net.URI
import java.net.URISyntaxException

@Suppress("LongParameterList", "UndocumentedPublicClass")
class ContextMenuIntegration(
    context: Context,
    fragmentManager: FragmentManager,
    browserStore: BrowserStore,
    tabsUseCases: TabsUseCases,
    contextMenuUseCases: ContextMenuUseCases,
    parentView: View,
    sessionId: String? = null
) : LifecycleAwareFeature {

    private fun downloadsLocation(): String =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path

    val candidates = run {
        if (sessionId != null) {
            val snackbarDelegate = DefaultSnackbarDelegate()
            listOf(
                createCopyLinkCandidate(context, parentView, snackbarDelegate),
                createShareLinkCandidate(context),
                createOpenImageInNewTabCandidate(context, tabsUseCases, parentView, snackbarDelegate),
                createSaveImageCandidate(context, contextMenuUseCases, downloadsLocation = { downloadsLocation() }),
                createCopyImageLocationCandidate(context, parentView, snackbarDelegate),
                createAddContactCandidate(context),
                createShareEmailAddressCandidate(context),
                createCopyEmailAddressCandidate(context, parentView, snackbarDelegate)
            )
        } else {
            val appLinksCandidate = ContextMenuCandidate.createOpenInExternalAppCandidate(
                context = context,
                appLinksUseCases = AppLinksUseCases(
                    context = context,
                    launchInApp = { true }
                )
            )
            val defaults = ContextMenuCandidate.defaultCandidates(
                context,
                tabsUseCases,
                contextMenuUseCases,
                parentView,
                downloadsLocation = { downloadsLocation() }
            )
            val foreground = defaults.firstOrNull { it.id == PRIVATE_BACKGROUND }?.let { upstream ->
                ContextMenuCandidate(
                    id = "jian.open_link_in_foreground",
                    label = context.getString(R.string.jian_context_open_foreground),
                    showFor = { source, hit -> upstream.showFor(source, hit) && hit.webLinkForNewTab() != null },
                    action = { source, hit ->
                        val address = hit.webLinkForNewTab()
                        if (address != null && browserStore.state.selectedTabId == source.id && upstream.showFor(source, hit)) {
                            tabsUseCases.addTab(
                                url = address,
                                selectTab = true,
                                parentId = source.id,
                                contextId = source.contextId,
                                private = source.content.private,
                                textDirectiveUserActivation = true,
                            )
                        }
                    },
                )
            }
            val siteActions = foreground?.let { base ->
                listOf(
                    base.copy(id = "jian.copy_domain", label = context.getString(R.string.jian_copy_domain), action = { source, hit ->
                        if (browserStore.state.selectedTabId == source.id) hit.webLinkForNewTab()?.let {
                            context.copyCleanLink(URI(it).host, source.content.private)
                        }
                    }),
                    base.copy(id = "jian.link_home", label = context.getString(R.string.jian_link_home), action = { source, hit ->
                        if (browserStore.state.selectedTabId == source.id) hit.webLinkForNewTab()?.let {
                            val url = URI(it)
                            val home = URI(url.scheme, null, url.host, url.port, "/", null, null)
                            tabsUseCases.addTab(url = home.toString(), selectTab = true, parentId = source.id,
                                contextId = source.contextId, private = source.content.private)
                        }
                    })
                )
            }.orEmpty()
            listOfNotNull(foreground) + siteActions + defaults.flatMap { candidate ->
                when (candidate.id) {
                    BACKGROUND -> listOf(candidate.copy(label = context.getString(R.string.jian_context_open_background)))
                    PRIVATE_BACKGROUND -> listOf(candidate.copy(label = context.getString(R.string.jian_context_open_private_background)))
                    COPY_LINK -> listOf(candidate, candidate.copy(
                        id = "jian.copy_clean_link",
                        label = context.getString(R.string.jian_browser_copy_clean_link),
                        showFor = { source, hit -> candidate.showFor(source, hit) && hit.cleanLinkForCopy() != null },
                        action = { source, hit ->
                            val current = browserStore.state.selectedTab
                            if (current?.id == source.id && current.content.url == source.content.url &&
                                current.content.private == source.content.private && candidate.showFor(source, hit)
                            ) {
                                hit.cleanLinkForCopy()?.let { context.copyCleanLink(it, current.content.private) }
                            }
                        },
                    ))
                    else -> listOf(candidate)
                }
            } + appLinksCandidate
        }
    }

    private val feature = ContextMenuFeature(
        fragmentManager, browserStore, candidates, FragmentBrowserBinding.bind(parentView).engineView, contextMenuUseCases
    )

    override fun start() {
        feature.start()
    }

    override fun stop() {
        feature.stop()
    }

    private companion object {
        const val BACKGROUND = "mozac.feature.contextmenu.open_in_new_tab"
        const val PRIVATE_BACKGROUND = "mozac.feature.contextmenu.open_in_private_tab"
        const val COPY_LINK = "mozac.feature.contextmenu.copy_link"
    }
}

internal fun HitResult.cleanLinkForCopy(): String? = webLinkForNewTab()?.let(JianCleanLink::withoutTracking)

internal fun HitResult.webLinkForNewTab(): String? {
    val address = when (this) {
        is HitResult.UNKNOWN -> src
        is HitResult.IMAGE_SRC -> uri
        else -> return null
    }
    val parsed = try {
        URI(address)
    } catch (_: URISyntaxException) {
        return null
    }
    return address.takeIf {
        !parsed.host.isNullOrBlank() && (parsed.scheme.equals("http", true) || parsed.scheme.equals("https", true))
    }
}
