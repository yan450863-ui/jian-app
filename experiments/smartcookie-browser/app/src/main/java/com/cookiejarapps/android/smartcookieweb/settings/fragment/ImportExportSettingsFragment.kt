package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.viewModels
import androidx.preference.Preference
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.io.*


class ImportExportSettingsFragment : BaseSettingsFragment() {
    private val transfer: BookmarkTransferViewModel by viewModels()
    private val htmlImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { transfer.importBookmarks(it, allowBackup = false) }
    }
    private val htmlExport = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        uri?.let { transfer.export(it, html = true) }
    }
    private val backupImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { transfer.importBookmarks(it, allowBackup = true) }
    }
    private val backupExport = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let { transfer.export(it, html = false) }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, s: String?) {
        addPreferencesFromResource(R.xml.preferences_import_export)

        findPreference<Preference>("bookmarks_busy")?.isVisible = false
        clickablePreference("import_html_bookmarks") {
            openPicker { htmlImport.launch(arrayOf("*/*")) }
        }
        clickablePreference("export_html_bookmarks") { requestExport(html = true) }
        clickablePreference(getString(R.string.key_import_bookmarks)) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.import_backup)
                .setMessage(R.string.jian_bookmarks_restore_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    openPicker { backupImport.launch(arrayOf("*/*")) }
                }.show()
        }
        clickablePreference(getString(R.string.key_export_bookmarks)) { requestExport(html = false) }

        clickablePreference(
            preference = requireContext().resources.getString(R.string.key_clear_bookmarks),
            onClick = { clearBookmarks() }
        )

        clickablePreference(
            preference = requireContext().resources.getString(R.string.key_import_settings),
            onClick = { requestSettingsImport() }
        )

        clickablePreference(
            preference = requireContext().resources.getString(R.string.key_export_settings),
            onClick = { requestSettingsExport() }
        )

        clickablePreference(
            preference = requireContext().resources.getString(R.string.key_clear_settings),
            onClick = { clearSettings() }
        )
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        transfer.busy.observe(viewLifecycleOwner) { busy ->
            findPreference<Preference>("bookmarks_busy")?.isVisible = busy
            preferenceScreen.isEnabled = !busy
        }
    }

    private fun openPicker(launch: () -> Unit) {
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.jian_bookmarks_no_picker, Toast.LENGTH_LONG).show()
        }
    }

    private fun requestExport(html: Boolean) {
        if (BookmarkManager.getInstance(requireContext()).root.itemList.isEmpty()) {
            Toast.makeText(requireContext(), R.string.jian_html_no_export, Toast.LENGTH_SHORT).show()
            return
        }
        openPicker {
            if (html) htmlExport.launch("bookmarks.html") else backupExport.launch("BookmarkExport.txt")
        }
    }

    private fun clearBookmarks() {
        val builder = MaterialAlertDialogBuilder(activity as Activity)
        builder.setTitle(getString(R.string.clear_bookmarks))
        builder.setMessage(getString(R.string.clear_bookmarks_confirm))

        builder.setPositiveButton(resources.getString(R.string.mozac_feature_prompts_ok)) { dialogInterface, which ->
            Toast.makeText(
                activity,
                R.string.successful, Toast.LENGTH_LONG
            ).show()

            val manager = BookmarkManager.getInstance(requireActivity())
            manager.file.delete()
            manager.initialize()
        }
        builder.setNegativeButton(resources.getString(R.string.cancel)) { dialogInterface, which ->

        }
        val alertDialog: AlertDialog = builder.create()
        alertDialog.setCancelable(true)
        alertDialog.show()
    }

    private fun requestSettingsImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/*"
            putExtra("android.content.extra.SHOW_ADVANCED", true)
        }
        startActivityForResult(intent, IMPORT_SETTINGS)
    }

    private fun requestSettingsExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/*"
            putExtra(Intent.EXTRA_TITLE, "SettingsExport.txt")
            putExtra("android.content.extra.SHOW_ADVANCED", true)
        }
        startActivityForResult(intent, EXPORT_SETTINGS)
    }

    private fun clearSettings() {
        val builder = MaterialAlertDialogBuilder(activity as Activity)
        builder.setTitle(getString(R.string.clear_settings))

        builder.setPositiveButton(resources.getString(R.string.mozac_feature_prompts_ok)) { dialogInterface, which ->
            Toast.makeText(
                activity,
                R.string.successful, Toast.LENGTH_LONG
            ).show()

            requireContext().getSharedPreferences(SCW_PREFERENCES, 0).edit().clear().apply()
            Toast.makeText(
                context,
                requireContext().resources.getText(R.string.app_restart),
                Toast.LENGTH_LONG
            ).show()
        }
        builder.setNegativeButton(resources.getString(R.string.cancel)) { dialogInterface, which ->

        }
        val alertDialog: AlertDialog = builder.create()
        alertDialog.setCancelable(true)
        alertDialog.show()
    }

    private fun exportSettings(uri: Uri) {
        val userPref = requireActivity().getSharedPreferences(SCW_PREFERENCES, 0)
        val allEntries: Map<String, *> = userPref!!.all
        var string = "{"
        for (entry in allEntries.entries) {
            string += "\"${entry.key}\"=\"${entry.value}\","
        }

        string = string.substring(0, string.length - 1) + "}"

        try {
            val output: OutputStream? = requireActivity().contentResolver.openOutputStream(uri)

            output?.write(string.toByteArray())
            output?.flush()
            output?.close()
        } catch (e: IOException) {
            Log.e("Exception", "File write failed: " + e.toString())
        }
    }

    private fun importSettings(uri: Uri) {
        val input: InputStream? = requireActivity().contentResolver.openInputStream(uri)

        val bufferSize = 1024
        val buffer = CharArray(bufferSize)
        val out = StringBuilder()
        val `in`: Reader = InputStreamReader(input, "UTF-8")
        while (true) {
            val rsz = `in`.read(buffer, 0, buffer.size)
            if (rsz < 0) break
            out.appendRange(buffer, 0, rsz)
        }

        val content = out.toString()

        val answer = JSONObject(content)
        val keys: JSONArray = answer.names()
        val userPref = requireActivity().getSharedPreferences(SCW_PREFERENCES, 0)
        for (i in 0 until keys.length()) {
            val key: String = keys.getString(i) // Here's your key
            val value: String = answer.getString(key) // Here's your value
            with(userPref.edit()) {
                if (value.matches("-?\\d+".toRegex())) {
                    putInt(key, value.toInt())
                } else if (value == "true" || value == "false") {
                    putBoolean(key, value.toBoolean())
                } else {
                    putString(key, value)
                }
                apply()
            }

        }
        Toast.makeText(
            context,
            requireContext().resources.getText(R.string.app_restart),
            Toast.LENGTH_LONG
        ).show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri: Uri? = data?.data
        if (requestCode == EXPORT_SETTINGS && resultCode == Activity.RESULT_OK) {
            if (uri != null) {
                exportSettings(uri)
            }
        } else if (requestCode == IMPORT_SETTINGS && resultCode == Activity.RESULT_OK) {
            if (uri != null) {
                importSettings(uri)
            }
        }
    }

    companion object {
        const val EXPORT_SETTINGS = 2
        const val IMPORT_SETTINGS = 3

        const val SCW_PREFERENCES = "scw_preferences"
    }
}
