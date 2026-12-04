package com.cookiejarapps.android.smartcookieweb.ecosystem

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.cookiejarapps.android.smartcookieweb.BuildConfig

internal const val JIAN_APP_PACKAGE = "cn.jianapp.offline"

internal object MultiAppAccess {
    private fun preferences(context: Context) = context.getSharedPreferences("multi-app-connectivity", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = preferences(context).getBoolean("enabled", true)

    fun setEnabled(context: Context, enabled: Boolean) = preferences(context).edit().putBoolean("enabled", enabled).apply()
}

class MultiAppStatusProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val app = requireNotNull(context)
        val uid = Binder.getCallingUid()
        val caller = app.packageManager.getPackagesForUid(uid)?.singleOrNull()
        if (caller !in setOf(DOT_PACKAGE, JIAN_APP_PACKAGE, app.packageName) ||
            app.packageManager.checkSignatures(app.applicationInfo.uid, uid) != PackageManager.SIGNATURE_MATCH
        ) throw SecurityException("Multi-app status caller is not allowed")
        if (method != "status") return null
        return Bundle().apply {
            putInt("schemaVersion", 1)
            putBoolean("enabled", MultiAppAccess.enabled(app))
            putString("packageName", app.packageName)
            putString("versionName", BuildConfig.VERSION_NAME)
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
