// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.store.BrowserStore

internal class TabOrder(private val initial: List<String>) {
    internal data class Move(val id: String, val target: String, val placeAfter: Boolean)

    private val ids = initial.toMutableList()
    val changed get() = ids != initial

    fun move(from: Int, to: Int): Boolean {
        if (from == to || from !in ids.indices || to !in ids.indices) return false
        ids.add(to, ids.removeAt(from))
        return true
    }

    fun movesFor(current: List<String>): List<Move>? {
        if (current != initial) return null
        if (!changed) return emptyList()
        val working = current.toMutableList()
        return buildList {
            ids.forEachIndexed { index, id ->
                if (working[index] != id) {
                    add(Move(id, working[index], placeAfter = false))
                    working.remove(id)
                    working.add(index, id)
                }
            }
        }
    }

    fun applyTo(store: BrowserStore, privateGroup: Boolean): Boolean = synchronized(store) {
        // AC 161 dispatch is synchronous and locks this same store. Keep validation and moves together.
        val current = store.state.tabs.filter { it.content.private == privateGroup }.map { it.id }
        val commands = movesFor(current) ?: return@synchronized false
        for ((id, target, after) in commands) {
            store.dispatch(TabListAction.MoveTabsAction(listOf(id), target, after))
        }
        true
    }
}
