package com.eggbert.worldwideegg

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.io.File
import java.util.WeakHashMap

/**
 * Firefox add-ons you pick yourself (on top of the built-in uBlock Origin, Dark Reader and Consent-O-Matic).
 *
 *  - Install from addons.mozilla.org (tapping "Add to Firefox" works), a pasted .xpi link, or an .xpi file.
 *  - Each add-on's toolbar button shows in the ⋯ menu, with its badge; tapping it opens its popup in a sheet.
 *  - Manage them in Settings › Extensions: turn on/off, allow in private tabs, open their settings, remove.
 */
object Extensions {

    /** What the add-ons need from the screen. MainActivity fills this in. */
    interface Host {
        val privateBrowsing: Boolean
        /** Asks before adding an add-on. Call [answer] with true to add it. */
        fun confirmInstall(name: String, perms: List<String>, answer: (Boolean) -> Unit)
        /** An add-on wants a tab (for example its welcome or settings page). Returns the session to load it in. */
        fun openTab(url: String, focus: Boolean, open: Boolean = true): GeckoSession?
        /** An add-on's popup should show (its button was tapped). */
        fun showPopup(ext: WebExtension, session: GeckoSession, opener: GeckoSession?)
        /** The list of add-ons changed (added, removed, turned on or off). */
        fun changed()
        fun toast(s: String)
    }

    const val AMO = "https://addons.mozilla.org/android/"

    /** Add-ons Connectable installs and removes on its own from settings. */
    val MANAGED = setOf("uBlock0@raymondhill.net", "addon@darkreader.org", "gdpr@cavi.au.dk", "filler@connectable.egg")

    var host: Host? = null
    private val main = Handler(Looper.getMainLooper())
    private var rt: GeckoRuntime? = null

    /** Every installed add-on, newest list from the engine. */
    var all: List<WebExtension> = emptyList(); private set
    /** The add-ons you added yourself. */
    val mine get() = all.filter { !isManaged(it) }

    /** Each add-on's default toolbar button. */
    private val defaults = HashMap<String, WebExtension.Action>()
    /** Per-tab changes to buttons (badges like "12 blocked"). */
    private val perTab = WeakHashMap<GeckoSession, HashMap<String, WebExtension.Action>>()
    private val sessions = java.util.Collections.newSetFromMap(WeakHashMap<GeckoSession, Boolean>())
    /** Adds the next prompt without asking (built-ins, or the update of one you already have). */
    private val quiet = HashSet<String>()
    /** Set just before the app installs Consent-O-Matic itself (its ID on addons.mozilla.org can differ). */
    @Volatile var expectingConsent = false

    fun isManaged(e: WebExtension) = e.id in MANAGED || e.isBuiltIn ||
        e.metaData.name?.contains("Consent-O-Matic", true) == true

    fun init(r: GeckoRuntime) {
        rt = r
        try {
            r.webExtensionController.setAddonManagerDelegate(object : WebExtensionController.AddonManagerDelegate {
                override fun onInstalled(extension: WebExtension) { main.post { hook(extension); refresh() } }
                override fun onUninstalled(extension: WebExtension) { main.post { defaults.remove(extension.id); refresh() } }
                override fun onEnabled(extension: WebExtension) { main.post { hook(extension); refresh() } }
                override fun onDisabled(extension: WebExtension) { main.post { refresh() } }
            })
        } catch (e: Throwable) { Log.w("Connectable", "addon delegate", e) }
        refresh(hookAll = true)
    }

    /** Re-reads the installed list. */
    fun refresh(hookAll: Boolean = false, done: (() -> Unit)? = null) {
        val r = rt ?: return
        r.webExtensionController.list().accept({ list ->
            main.post {
                all = (list ?: emptyList()).sortedBy { (it.metaData.name ?: it.id).lowercase() }
                if (hookAll) all.forEach { hook(it) }
                host?.changed()
                done?.invoke()
            }
        }, { })
    }

    // ------------------------------------------------------------------ installing

    /** The prompt the engine shows before adding an add-on: ours, in Connectable's style. */
    val promptDelegate = object : WebExtensionController.PromptDelegate {
        override fun onInstallPromptRequest(
            extension: WebExtension, permissions: Array<out String>, origins: Array<out String>, dataCollection: Array<out String>,
        ): GeckoResult<WebExtension.PermissionPromptResponse> {
            // Skip the prompt only for the built-in set, or for Consent-O-Matic while the app itself is installing it.
            // (Matching by name alone would let any add-on called "Consent-O-Matic…" install with no question asked.)
            val silent = extension.id in MANAGED || quiet.remove(extension.id) ||
                (expectingConsent && extension.metaData.name?.contains("Consent-O-Matic", true) == true).also { if (it) expectingConsent = false }
            if (silent) return GeckoResult.fromValue(WebExtension.PermissionPromptResponse(true, true, false))
            // no screen to ask on: say no rather than installing unseen
            val h = host ?: return GeckoResult.fromValue(WebExtension.PermissionPromptResponse(false, false, false))
            val out = GeckoResult<WebExtension.PermissionPromptResponse>()
            val perms = describe(permissions.toList(), origins.toList())
            main.post {
                h.confirmInstall(extension.metaData.name ?: "This add-on", perms) { ok ->
                    out.complete(WebExtension.PermissionPromptResponse(ok, false, false))
                }
            }
            return out
        }

        override fun onUpdatePrompt(
            extension: WebExtension, permissions: Array<out String>, origins: Array<out String>, dataCollection: Array<out String>,
        ): GeckoResult<AllowOrDeny> {
            // updates that ask for more access need your OK (the built-in set is trusted)
            if (extension.id in MANAGED || (permissions.isEmpty() && origins.isEmpty())) return GeckoResult.allow()
            val h = host ?: return GeckoResult.deny()
            val out = GeckoResult<AllowOrDeny>()
            main.post {
                h.confirmInstall("the update to ${extension.metaData.name ?: "this add-on"}", describe(permissions.toList(), origins.toList())) { ok ->
                    out.complete(if (ok) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
                }
            }
            return out
        }
    }

    /** Is this link an add-on file? */
    fun isXpi(url: String, type: String? = null): Boolean {
        if (type != null && type.startsWith("application/x-xpinstall", true)) return true
        val path = try { Uri.parse(url).path ?: "" } catch (_: Exception) { "" }
        return path.endsWith(".xpi", true)
    }

    /** Installs from an .xpi link or an addons.mozilla.org page. */
    fun installUrl(url: String) {
        val r = rt ?: return
        val src = amoToXpi(url.trim()) ?: url.trim()
        host?.toast("Getting add-on…")
        r.webExtensionController.install(src).accept({ e ->
            main.post { if (e != null) { hook(e); host?.toast("Added ${e.metaData.name ?: "add-on"}") }; refresh() }
        }, { err ->
            Log.w("Connectable", "install $src", err)
            main.post { if (!isCancel(err)) host?.toast("Couldn't add that one. Is it made for Firefox for Android?") }
        })
    }

    /** Installs an .xpi file you picked. */
    fun installFile(c: Context, uri: Uri) {
        try {
            val dir = File(c.cacheDir, "xpi").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            val f = File(dir, "addon-${System.currentTimeMillis()}.xpi")
            c.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } } ?: throw Exception("can't read")
            installUrl(Uri.fromFile(f).toString())
        } catch (e: Exception) { host?.toast("Couldn't open that file") }
    }

    /** addons.mozilla.org/…/addon/<slug>/ → its latest download. */
    private fun amoToXpi(url: String): String? {
        val m = Regex("""addons\.mozilla\.org/(?:[\w-]+/)*addon/([^/?#]+)""").find(url) ?: return null
        return "https://addons.mozilla.org/firefox/downloads/latest/${m.groupValues[1]}/latest.xpi"
    }

    private fun isCancel(t: Throwable?): Boolean =
        (t as? WebExtension.InstallException)?.code == WebExtension.InstallException.ErrorCodes.ERROR_USER_CANCELED

    // ------------------------------------------------------------------ managing

    fun setEnabled(e: WebExtension, on: Boolean) {
        val ctl = rt?.webExtensionController ?: return
        val src = WebExtensionController.EnableSource.USER
        (if (on) ctl.enable(e, src) else ctl.disable(e, src)).accept({ main.post { refresh() } }, { main.post { refresh() } })
    }

    fun setPrivate(e: WebExtension, on: Boolean) {
        rt?.webExtensionController?.setAllowedInPrivateBrowsing(e, on)?.accept({ main.post { refresh() } }, { })
    }

    fun remove(e: WebExtension) {
        rt?.webExtensionController?.uninstall(e)?.accept({ main.post { defaults.remove(e.id); refresh() } }, { })
    }

    fun update(e: WebExtension) {
        quiet += e.id
        rt?.webExtensionController?.update(e)?.accept({ n ->
            main.post { host?.toast(if (n == null) "${e.metaData.name} is up to date" else "Updated ${e.metaData.name}"); refresh() }
        }, { main.post { host?.toast("Couldn't check for an update") } })
    }

    fun optionsUrl(e: WebExtension): String? = e.metaData.optionsPageUrl?.takeIf { it.isNotBlank() }

    // ------------------------------------------------------------------ toolbar buttons and popups

    /** A tappable add-on button for the page you're on. */
    class Button(val ext: WebExtension, val action: WebExtension.Action) {
        val title get() = action.title?.takeIf { it.isNotBlank() } ?: ext.metaData.name ?: "Add-on"
        val badge get() = action.badgeText?.takeIf { it.isNotBlank() }
        fun click() = action.click()
    }

    /** Buttons of your own add-ons, with this tab's badges. */
    fun buttons(s: GeckoSession?): List<Button> = mine.filter { it.metaData.enabled }.mapNotNull { e ->
        val d = defaults[e.id] ?: return@mapNotNull null
        val a = s?.let { perTab[it]?.get(e.id) }?.withDefault(d) ?: d
        if (a.enabled == false) null else Button(e, a)
    }

    /** The default button of any add-on (built-ins too), for opening its popup from Settings. */
    fun defaultButton(e: WebExtension): Button? = defaults[e.id]?.let { Button(e, it) }

    /** Lets add-ons show per-tab badges and popups for this tab. Call once per new session. */
    fun attach(s: GeckoSession) {
        sessions += s
        all.forEach { hookSession(s, it) }
    }

    private fun hook(e: WebExtension) {
        try {
            e.setActionDelegate(actions)
            e.setTabDelegate(tabs)
        } catch (t: Throwable) { Log.w("Connectable", "hook ${e.id}", t) }
        sessions.toList().forEach { hookSession(it, e) }
    }

    private fun hookSession(s: GeckoSession, e: WebExtension) {
        if (e.id == "filler@connectable.egg") return   // autofill talks to its own delegate
        try {
            s.webExtensionController.setActionDelegate(e, object : WebExtension.ActionDelegate {
                override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) { tabAction(s, extension, action) }
                override fun onPageAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) { tabAction(s, extension, action) }
                override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = popup(extension, s)
                override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action) = popup(extension, s)
            })
        } catch (t: Throwable) { Log.w("Connectable", "hook tab ${e.id}", t) }
    }

    private fun tabAction(s: GeckoSession, e: WebExtension, a: WebExtension.Action) {
        main.post { perTab.getOrPut(s) { HashMap() }[e.id] = a }
    }

    private val actions = object : WebExtension.ActionDelegate {
        override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) = store(extension, session, action)
        override fun onPageAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) = store(extension, session, action)
        override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = popup(extension)
        override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action) = popup(extension)

        private fun store(e: WebExtension, s: GeckoSession?, a: WebExtension.Action) {
            main.post {
                val first = s == null && e.id !in defaults
                if (s == null) defaults[e.id] = a else perTab.getOrPut(s) { HashMap() }[e.id] = a
                if (first) host?.changed()
            }
        }
    }

    /** Makes the page the add-on's popup draws into, and shows it. */
    private fun popup(e: WebExtension, opener: GeckoSession? = null): GeckoResult<GeckoSession>? {
        val r = rt ?: return null
        val h = host ?: return null
        if (opener != null && !opener.isOpen) return null
        val private = opener?.settings?.usePrivateMode ?: h.privateBrowsing
        val s = if (private) Gecko.newSession(false, private = true) else GeckoSession()
        s.open(r)
        main.post { h.showPopup(e, s, opener) }
        return GeckoResult.fromValue(s)
    }

    private val tabs = object : WebExtension.TabDelegate {
        override fun onNewTab(source: WebExtension, createDetails: WebExtension.CreateTabDetails): GeckoResult<GeckoSession>? {
            val h = host ?: return null
            if (createDetails.cookieStoreId == "firefox-private" && !h.privateBrowsing) return null
            // the engine opens this session itself and refuses one that's already open
            val session = h.openTab(createDetails.url ?: "", createDetails.active != false, open = false) ?: return null
            return GeckoResult.fromValue(session)
        }

        override fun onOpenOptionsPage(source: WebExtension) {
            val url = optionsUrl(source) ?: return
            main.post { host?.openTab(url, true)?.loadUri(url) }
        }
    }

    // ------------------------------------------------------------------ plain-English permissions

    private fun describe(perms: List<String>, origins: List<String>): List<String> {
        val out = ArrayList<String>()
        val all = origins.any { it == "<all_urls>" || it.startsWith("*://*/") || it.startsWith("http://*/") || it.startsWith("https://*/") } ||
            perms.contains("<all_urls>")
        if (all) out += "Read and change every site you visit"
        else if (origins.isNotEmpty()) out += "Read and change: " + origins.map { it.substringAfter("://").substringBefore('/').removePrefix("*.") }
            .distinct().take(5).joinToString(", ") + if (origins.size > 5) " and more" else ""
        val words = mapOf(
            "tabs" to "See your open tabs", "history" to "See and delete your history", "bookmarks" to "Read and change bookmarks",
            "downloads" to "Download files and see your downloads", "cookies" to "Read and change cookies", "clipboardRead" to "Read your clipboard",
            "clipboardWrite" to "Copy things to your clipboard", "geolocation" to "Know your location", "notifications" to "Show notifications",
            "webRequest" to "Watch and block what pages load", "webRequestBlocking" to "", "privacy" to "Change privacy settings",
            "browsingData" to "Clear browsing data", "proxy" to "Route your traffic through a proxy", "nativeMessaging" to "Talk to other apps",
            "management" to "See your other add-ons", "storage" to "", "unlimitedStorage" to "", "activeTab" to "", "contextMenus" to "",
            "menus" to "", "alarms" to "", "scripting" to "", "declarativeNetRequest" to "Block content on pages",
            "declarativeNetRequestWithHostAccess" to "", "webNavigation" to "See which pages you open", "topSites" to "See your most visited sites",
            "sessions" to "See recently closed tabs", "find" to "Read the text of open tabs", "search" to "Use your search engine", "dns" to "Look up web addresses",
        )
        perms.forEach { p -> val w = words[p] ?: return@forEach; if (w.isNotBlank()) out += w }
        return out.distinct()
    }
}
