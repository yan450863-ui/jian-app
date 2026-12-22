@file:Suppress("INLINE_FROM_HIGHER_PLATFORM")
package com.cookiejarapps.android.smartcookieweb

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.lifecycle.ProcessLifecycleOwner
import com.cookiejarapps.android.smartcookieweb.browser.tabs.BackgroundTabSleep
import com.cookiejarapps.android.smartcookieweb.components.Components
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import androidx.appcompat.app.AppCompatDelegate
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.SystemAction
import mozilla.components.feature.addons.update.GlobalAddonDependencyProvider
import mozilla.components.support.base.facts.Facts
import mozilla.components.support.base.facts.processor.LogFactProcessor
import mozilla.components.support.base.log.logger.Logger
import mozilla.components.support.ktx.android.content.isMainProcess
import mozilla.components.support.ktx.android.content.runOnlyInMainProcess
import mozilla.components.support.locale.LocaleManager
import mozilla.components.support.webextensions.WebExtensionSupport
import java.util.concurrent.TimeUnit

class BrowserApp : Application() {

    private val logger = Logger("BrowserApp")

    val components by lazy { Components(this) }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LocaleManager.updateResources(base))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        LocaleManager.updateResources(this)
    }

    override fun onCreate() {
        super.onCreate()

        if (!isMainProcess()) {
            return
        }

        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        com.cookiejarapps.android.smartcookieweb.media.PreviewCache.install(this)
        Facts.registerProcessor(LogFactProcessor())

        components.engine.warmUp()
        components.offlineCapture.start(components.engine, components.store)
        components.mediaSniffer.start(components.engine, components.store)
        if (BuildConfig.JIAN_ECOSYSTEM) components.ecosystemPageRead.start(components.engine, components.store, components.spaces.ai.store)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                components.mediaSniffer.setActive(false)
            }
        })
        val preferences = UserPreferences(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            BackgroundTabSleep(components.store, components.applicationScope, components.tabKeepAlive, components.tabSleepStatus,
                { if (BuildConfig.JIAN_ECOSYSTEM) components.ecosystemPageRead.taskTab.value else null }) {
                preferences.backgroundTabSleep
            },
        )
        restoreBrowserState()

        components.downloadsUseCases.restoreDownloads()

        run {
            try {
                GlobalAddonDependencyProvider.initialize(
                    components.addonManager,
                    components.addonUpdater,
                    onCrash = { logger.error("Addon dependency provider crashed", it) },
                )
                WebExtensionSupport.initialize(
                    components.engine,
                    components.store,
                    onNewTabOverride = { _, engineSession, url, active, private ->
                        components.tabsUseCases.addTab(
                            url = url,
                            selectTab = active,
                            engineSession = engineSession,
                            private = private,
                        )
                    },
                    onCloseTabOverride = { _, sessionId ->
                        components.tabsUseCases.removeTab(sessionId)
                    },
                    onSelectTabOverride = { _, sessionId ->
                        components.tabsUseCases.selectTab(sessionId)
                    },
                    onExtensionsLoaded = { extensions ->
                        components.addonUpdater.registerForFutureUpdates(extensions)
                    },
                    onUpdatePermissionRequest = components.addonUpdater::onUpdatePermissionRequest,
                )
            } catch (e: UnsupportedOperationException) {
                Logger.error("Failed to initialize web extension support", e)
            }
        }
    }

    private fun restoreBrowserState() = components.applicationScope.launch {
        components.restoreSessions()

        components.autoSaveSessions()
            .periodicallyInForeground(interval = 30, unit = TimeUnit.SECONDS)
            .whenSessionsChange()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)

        runOnlyInMainProcess {
            components.icons.onTrimMemory(level)
            components.store.dispatch(SystemAction.LowMemoryAction(level))
        }
    }
}
