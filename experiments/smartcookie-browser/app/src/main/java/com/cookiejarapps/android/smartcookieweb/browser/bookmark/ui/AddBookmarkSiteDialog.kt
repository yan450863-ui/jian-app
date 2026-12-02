package com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui

import android.content.Context
import android.view.View
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager
import com.cookiejarapps.android.smartcookieweb.utils.BookmarkUtils

class AddBookmarkSiteDialog : AddBookmarkDialog<BookmarkSiteItem, String> {
    constructor(context: Context, manager: BookmarkManager, item: BookmarkSiteItem) : super(context, manager, item, item.title, item.url)

    constructor(context: Context, title: String, url: String) : super(context, null, null, title, url)

    constructor(context: Context, manager: BookmarkManager, folder: BookmarkFolderItem, title: String, url: String) :
        super(context, manager, null, title, url, folder)

    override fun initView(view: View, title: String?, url: String) {
        super.initView(view, title, url)
        titleEditText.setText(title ?: url)
        urlEditText.setText(url)
    }

    override fun saveItem(title: String, url: String): Boolean {
        val item = mItem ?: return mManager.insertAndSave(
            mParent, BookmarkSiteItem(title, url, BookmarkUtils.getNewId()), addToTopCheckBox.isChecked,
        )
        return mManager.editSiteAndSave(item, title, url)
    }
}
