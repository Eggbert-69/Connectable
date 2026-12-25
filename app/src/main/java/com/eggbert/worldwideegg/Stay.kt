package com.eggbert.worldwideegg

import android.content.Context
import android.util.Log
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtensionController

/**
 * Keeps you signed in to websites after the phone closes Connectable in the background.
 * The work happens in a tiny built-in extension (assets/keeper); this only turns it on and off.
 */
object Stay {
    const val ID = "keeper@connectable.egg"
    private const val URI = "resource://android/assets/keeper/"

    fun sync(c: Context, rt: GeckoRuntime) {
        val on = Prefs(c).staySignedIn
        val ctl = rt.webExtensionController
        ctl.ensureBuiltIn(URI, ID).accept({ e ->
            if (e == null) return@accept
            val src = WebExtensionController.EnableSource.USER
            if (on != e.metaData.enabled) { if (on) ctl.enable(e, src) else ctl.disable(e, src) }
        }, { err -> Log.w("Connectable", "stay signed in failed to load", err) })
    }
}
