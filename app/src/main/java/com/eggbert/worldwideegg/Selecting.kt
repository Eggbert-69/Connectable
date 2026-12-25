package com.eggbert.worldwideegg

import android.app.Activity
import android.view.MenuItem
import org.mozilla.geckoview.BasicSelectionActionDelegate

/** The little menu over highlighted text: Copy and friends as usual, plus Search and Translate. */
class Selecting(a: Activity, private val onSearch: (String) -> Unit, private val onTranslate: (String) -> Unit) : BasicSelectionActionDelegate(a, true) {
    private val words get() = mSelection?.text?.trim().orEmpty()

    override fun getAllActions(): Array<String> {
        val base = super.getAllActions().toMutableList()
        // right after Copy, so they show without opening the overflow
        val at = base.indexOf("org.mozilla.geckoview.COPY").let { if (it < 0) minOf(2, base.size) else it + 1 }
        base.add(at, SEARCH); base.add(at + 1, TRANSLATE)
        return base.toTypedArray()
    }

    override fun isActionAvailable(id: String): Boolean = if (id == SEARCH || id == TRANSLATE) words.isNotEmpty() else super.isActionAvailable(id)

    override fun prepareAction(id: String, item: MenuItem) = when (id) {
        SEARCH -> { item.title = "Search"; Unit }
        TRANSLATE -> { item.title = "Translate"; Unit }
        else -> super.prepareAction(id, item)
    }

    override fun performAction(id: String, item: MenuItem): Boolean {
        if (id != SEARCH && id != TRANSLATE) return super.performAction(id, item)
        val w = words
        clearSelection()
        if (w.isNotEmpty()) if (id == SEARCH) onSearch(w) else onTranslate(w)
        return true
    }

    private companion object { const val SEARCH = "connectable.SEARCH"; const val TRANSLATE = "connectable.TRANSLATE" }
}
