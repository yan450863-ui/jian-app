package com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui

import android.content.Context
import android.content.DialogInterface
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager
import com.cookiejarapps.android.smartcookieweb.utils.BookmarkUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout

class AddBookmarkFolderDialog @JvmOverloads constructor(context: Context, private val mManager: BookmarkManager?, title: String?, private val mParent: BookmarkFolderItem?, private val item: BookmarkFolderItem? = null) {
    private val mDialog: androidx.appcompat.app.AlertDialog
    private val titleEditText: EditText
    private val titleField: TextInputLayout
    private val saveError: TextView
    private val addToTopCheckBox: CheckBox
    private var mOnClickListener: DialogInterface.OnClickListener? = null

    constructor(context: Context, manager: BookmarkManager, item: BookmarkFolderItem) : this(context, manager, item.title, item.parent, item)

    init {
        val view = LayoutInflater.from(context).inflate(R.layout.add_bookmark_folder_dialog, null)
        titleEditText = view.findViewById(R.id.titleEditText)
        titleField = view.findViewById(R.id.bookmark_title_field)
        saveError = view.findViewById(R.id.bookmark_save_error)
        addToTopCheckBox = view.findViewById(R.id.addToTopCheckBox)

        if (item != null) {
            addToTopCheckBox.visibility = View.GONE
        }

        titleEditText.setText(title)

        mDialog = MaterialAlertDialogBuilder(context)
            .setTitle(if (item == null) R.string.add_folder else R.string.edit_folder)
            .setView(view)
            .setPositiveButton(R.string.jian_bookmark_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    fun show() {
        mDialog.show()

        mDialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val title = titleEditText.text.toString()
            saveError.isVisible = false
            titleField.error = mDialog.context.getString(R.string.title_empty_mes).takeIf { title.isBlank() }
            if (titleField.error != null) {
                titleEditText.requestFocus()
                return@setOnClickListener
            }

            val manager = mManager ?: BookmarkManager.getInstance(mDialog.context)
            val parent = mParent ?: manager.root
            val saved = if (item == null) {
                manager.insertAndSave(parent, BookmarkFolderItem(title, parent, BookmarkUtils.getNewId()), addToTopCheckBox.isChecked)
            } else {
                manager.renameFolderAndSave(item, title)
            }

            if (saved) {
                Toast.makeText(mDialog.context, R.string.successful, Toast.LENGTH_SHORT).show()
                mOnClickListener?.onClick(mDialog, DialogInterface.BUTTON_POSITIVE)
                mDialog.dismiss()
            } else {
                saveError.isVisible = true
            }
        }
    }

    fun setOnClickListener(l: DialogInterface.OnClickListener): AddBookmarkFolderDialog {
        mOnClickListener = l
        return this
    }
}
