package com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui

import android.content.Context
import android.content.DialogInterface
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout

abstract class AddBookmarkDialog<S : BookmarkItem, T>(
    protected val context: Context,
    manager: BookmarkManager?,
    protected val mItem: S?,
    title: String?,
    url: T,
    private val initialFolder: BookmarkFolderItem? = null,
) : BookmarkFoldersDialog.OnFolderSelectedListener {
    protected val mDialog: AlertDialog
    protected val titleEditText: EditText
    protected val urlEditText: EditText
    private val folderButton: AppCompatButton
    protected val addToTopCheckBox: CheckBox
    private val titleField: TextInputLayout
    private val urlField: TextInputLayout
    private val saveError: TextView
    protected var mOnClickListener: DialogInterface.OnClickListener? = null
    protected val mManager: BookmarkManager = manager ?: BookmarkManager.getInstance(context)
    protected lateinit var mParent: BookmarkFolderItem

    init {
        val view = inflateView()
        titleEditText = view.findViewById(R.id.titleEditText)
        urlEditText = view.findViewById(R.id.urlEditText)
        titleField = view.findViewById(R.id.bookmark_title_field)
        urlField = view.findViewById(R.id.bookmark_url_field)
        saveError = view.findViewById(R.id.bookmark_save_error)
        folderButton = view.findViewById(R.id.folderButton)
        addToTopCheckBox = view.findViewById(R.id.addToTopCheckBox)

        initView(view, title, url)

        mDialog = MaterialAlertDialogBuilder(context)
            .setTitle(if (mItem == null) R.string.add_bookmark else R.string.edit_bookmark)
            .setView(view)
            .setPositiveButton(R.string.jian_bookmark_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    protected fun inflateView(): View {
        return LayoutInflater.from(context).inflate(R.layout.add_bookmark_dialog, null)
    }

    protected open fun initView(view: View, title: String?, url: T) {
        if (mItem == null) {
            setDestination(initialFolder ?: getRootPosition())
            folderButton.setOnClickListener {
                BookmarkFoldersDialog(context, mManager)
                    .setTitle(R.string.folder)
                    .setCurrentFolder(mParent)
                    .setOnFolderSelectedListener(this@AddBookmarkDialog)
                    .show()
            }
        } else {
            folderButton.visibility = View.GONE
            addToTopCheckBox.visibility = View.GONE
        }
    }

    private fun setDestination(folder: BookmarkFolderItem) {
        mParent = folder
        val name = if (folder.parent == null) context.getString(R.string.action_bookmarks)
            else folder.title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.jian_bookmark_folder_untitled)
        folderButton.text = context.getString(R.string.jian_bookmark_destination, name)
        folderButton.tooltipText = folderButton.text
    }

    private fun getRootPosition(): BookmarkFolderItem {
        if (UserPreferences(context).bookmarkFolder) {
            val id = UserPreferences(context).bookmarkFolderId
            val item = mManager[id]
            if (item is BookmarkFolderItem) {
                return item
            }
        }
        return mManager.root
    }

    fun show() {
        mDialog.show()

        mDialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val title = titleEditText.text.toString()
            val url = urlEditText.text.toString().trim()
            saveError.isVisible = false
            titleField.error = context.getString(R.string.title_empty_mes).takeIf { title.isBlank() }
            urlField.error = context.getString(R.string.url_empty_mes).takeIf { url.isBlank() }
            if (titleField.error != null || urlField.error != null) {
                (if (titleField.error != null) titleEditText else urlEditText).requestFocus()
                return@setOnClickListener
            }

            if (saveItem(title, url)) {
                Toast.makeText(mDialog.context, R.string.successful, Toast.LENGTH_SHORT).show()
                mOnClickListener?.onClick(mDialog, DialogInterface.BUTTON_POSITIVE)
                mDialog.dismiss()
            } else {
                saveError.isVisible = true
            }
        }
    }

    protected abstract fun saveItem(title: String, url: String): Boolean

    fun setOnClickListener(l: DialogInterface.OnClickListener): AddBookmarkDialog<S, T> {
        mOnClickListener = l
        return this
    }

    inline fun setOnClickListener(crossinline listener: (DialogInterface, Int) -> Unit): AddBookmarkDialog<S, T> {
        setOnClickListener(DialogInterface.OnClickListener { dialog, which -> listener(dialog, which) })
        return this
    }

    override fun onFolderSelected(dialog: DialogInterface, folder: BookmarkFolderItem): Boolean {
        setDestination(folder)
        return false
    }
}
