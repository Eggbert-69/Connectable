package com.eggbert.worldwideegg

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.provider.MediaStore
import android.view.WindowInsetsAnimation
import android.window.OnBackInvokedDispatcher
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebResponse
import java.io.File

class MainActivity : Activity() {

    companion object {
        const val REQ_FILE = 11
        const val REQ_PERM = 12
        const val REQ_IMPORT = 13
        const val REQ_BG = 15
        const val REQ_CAL = 16
        const val REQ_NOTIFY = 17
        const val REQ_XPI = 18
        const val REQ_THEME_PHOTO = 19
        const val REQ_VOICE = 20
        const val REQ_BACKUP = 21
        const val ACTION_DOWNLOADS = "com.eggbert.worldwideegg.DOWNLOADS"
        /** Heights of the bar and its small version, in dp. */
        private const val BAR_H = 54
        private const val MINI_H = 34
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var runtime: GeckoRuntime
    private lateinit var prefs: Prefs
    private lateinit var prompts: Prompts
    private lateinit var bookmarks: PageList
    private lateinit var history: PageList
    private lateinit var parked: PageList

    private val normalTabs = ArrayList<Tab>()
    private val privacyTabs = ArrayList<Tab>()
    /** The set of tabs on screen: normal tabs, or Privacy mode's tabs while it's unlocked. */
    private var tabs = normalTabs
    private var privacyMode = false
    private var normalActive: Tab? = null
    private var privacyActive: Tab? = null
    private var active: Tab? = null
    private val privatePayHints = HashSet<String>()

    // views
    private lateinit var root: FrameLayout
    private lateinit var gecko: GeckoView
    private lateinit var progress: View
    private lateinit var barHolder: BarFrame
    private lateinit var miniHolder: BarFrame
    private lateinit var tabsBtn: FrameLayout
    private lateinit var tabsNum: TextView
    private lateinit var barFull: LinearLayout
    private lateinit var barMini: TextView
    private lateinit var engineChip: TextView
    private lateinit var urlField: EditText
    private lateinit var starBtn: TextView
    private lateinit var shieldBtn: TextView
    private lateinit var menuBtn: TextView
    private lateinit var clearBtn: TextView
    private lateinit var suggestScroll: CappedScroll
    private lateinit var suggestList: LinearLayout
    private var sheet: FrameLayout? = null
    private lateinit var findBar: LinearLayout
    private lateinit var findField: EditText
    private lateinit var findCount: TextView

    private var minimized = false
    private var fullscreen = false
    private var statusInset = 0
    private var bottomInset = 0
    private var navInset = 0
    private lateinit var home: ScrollView
    private lateinit var homeCol: LinearLayout
    private lateinit var homeWrap: FrameLayout
    private lateinit var homeBgA: android.widget.ImageView
    private lateinit var homeBgB: android.widget.ImageView
    private lateinit var homeFx: HeroFx
    private lateinit var homeScrim: View
    private var bgIndex = 0
    private lateinit var homeSwipe: HSwipe
    private val bgTick = Runnable { nextBackground(animate = true) }
    private var updating = false
    private var isResumedNow = false
    private var installOnResume = false
    private var updateReceiver: BroadcastReceiver? = null

    fun currentUrl() = active?.url ?: ""

    // ============================================================ lifecycle

    private var started = false
    private var homeTouch = false

    /** Is this point on the bar, in whichever size it's showing? */
    private fun onBar(x: Float, y: Float): Boolean = over(if (minimized) miniHolder else barHolder, x, y)

    private fun over(v: View, x: Float, y: Float): Boolean {
        if (!v.isShown) return false
        val r = android.graphics.Rect()
        return v.getGlobalVisibleRect(r) && r.contains(x.toInt(), y.toInt())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crash = App.crashFile(this)
        if (crash.exists()) { showCrash(crash.readText()); return }
        try { start() } catch (e: Throwable) { App.record(this, e); showCrash(App.crashFile(this).readText()) }
    }

    /** Plain screen that shows the last crash so it can be sent to Claude. */
    private fun showCrash(text: String) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(56), dp(24), dp(24)) }
        col.addView(Ui.text(this, "Connectable crashed", 22f, bold = true))
        col.addView(Ui.text(this, "Copy this and send it to Claude.", 14f, color = Ui.SOFT).apply { setPadding(0, dp(6), 0, dp(16)) })
        fun btn(label: String, act: () -> Unit) = col.addView(Ui.text(this, label, 15f, bold = true).apply {
            gravity = Gravity.CENTER; background = Ui.glass(this@MainActivity, 22f); setPadding(0, dp(14), 0, dp(14))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) }
            setOnClickListener { act() }
        })
        btn("Copy error") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("crash", text))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        }
        btn("Try again") { App.crashFile(this).delete(); recreate() }
        col.addView(Ui.text(this, text, 11f, color = Ui.SOFT).apply { setTextIsSelectable(true); setPadding(0, dp(12), 0, 0) })
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#141210")); addView(col) })
    }

    private fun start() {
        prefs = Prefs(this)
        bookmarks = PageList(this, "bookmarks", 5000)
        history = PageList(this, "history", 20000) { if (started) refreshHome() }
        parked = PageList(this, "parked", 2000)
        SiteIcons.init(this)
        runtime = Gecko.runtime(this)
        Extensions.host = extensionHost
        prompts = Prompts(this)
        Themes.custom = prefs.customThemes
        Ui.style = prefs.style
        Ui.theme = Themes.byId(prefs.themeId)

        buildUi()
        restoreTabs()
        main.postDelayed({ warmThumbs() }, 1500)
        val appCtx = applicationContext; Io.run { Prompts.clearUploads(appCtx) }   // copies of files sent in an earlier session
        if (!handleIntent(intent)) {
            if (tabs.isEmpty()) newTab("", select = true) else select(active ?: tabs.first())
        }
        main.postDelayed({ Gecko.syncAdBlock(this) }, 1500)
        Downloads.init(this)
        Downloads.onSay = { toast(it) }
        Downloads.onChange = { downloadsMoved(it) }
        Downloads.onEnd = { d ->
            if (!isResumedNow) DownloadService.tell(this, d)
            else if (d.state == Downloads.State.DONE) snack("Saved ${d.name}", "Open" to { openDownload(d) }, 8000)
            else snack("${d.name} didn't finish", if (d.from.startsWith("http")) "Try again" to { Downloads.again(this, d) } else null, 8000)
        }
        watchSignal()
        Autofill.onColor = { s, c -> tabs.firstOrNull { it.session === s }?.let { t -> t.topColor = c; if (t === active) paintTop() } }
        Autofill.onFocus = { s, kind -> if (kind != null) autofillFocus(s) else autofillBlur(s) }

        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        started = true
        val mem = android.app.ActivityManager.MemoryInfo().also { getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }
        maxLive = when { mem.totalMem > 10_500_000_000L -> 16; mem.totalMem > 7_000_000_000L -> 10; else -> 6 }
        if (!spots.hinted) main.postDelayed({
            if (isResumedNow && !spots.hinted && sheet == null && grid == null && snackView == null && !urlField.hasFocus()) { spots.hinted = true; snack("Hold the bar to move it", null, 6000) }
        }, 4000)
    }

    /** How many pages stay loaded in the background. Phones with lots of memory keep more, so going back to a tab doesn't start it over. */
    private var maxLive = 6

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!started) return
        // the phone is short on memory: let go of tab pictures you can't see (they're still on disk)
        if (level >= TRIM_MEMORY_BACKGROUND && grid == null) tabs.forEach { if (it !== active && !it.private) it.thumb = null }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (arcDragging) { arcDrag(ev); return true }
        // sideways swipes on the home screen open the glance page, unless they started on the bar
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN)
            homeTouch = started && homeShown && sheet == null && grid == null && !urlField.hasFocus() && !onBar(ev.rawX, ev.rawY)
        if (homeTouch) homeSwipe.feed(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (started) handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        isResumedNow = true
        // an update that finished downloading while you were away installs now
        // (only once: if you cancel the installer it won't keep popping back up)
        if (started && installOnResume) { installOnResume = false; Updater.ready(this)?.let { main.postDelayed({ if (isResumedNow) installReady(it) }, 600) } }
        checkForUpdateQuietly()
        if (!started) return
        if (!privacyMode) autoPark()
        refreshTabCount()
        if (glanceShown) refreshGlance(fetch = false)
    }

    /** Every time the app opens: look for a new build and, if there is one, show the Update pill by ⋯. */
    private fun checkForUpdateQuietly() {
        Thread {
            // a couple of minutes between checks so flipping in and out of the app doesn't hammer GitHub
            val r = try { Updater.check(this, 2 * 60_000L) } catch (_: Throwable) { null }
            main.post { showUpdatePill(r) }
        }.start()
    }

    private fun showUpdatePill(r: Updater.Release?) {
        if (!::updateBtn.isInitialized) return
        val was = updateBtn.visibility == View.VISIBLE
        updateBtn.tag = r
        if (r != null && !was && !urlField.hasFocus()) {
            TransitionManager.beginDelayedTransition(barFull, ChangeBounds().apply { duration = 260; interpolator = Ui.softBounce })
            updateBtn.visibility = View.VISIBLE
            updateBtn.scaleX = 0.6f; updateBtn.scaleY = 0.6f
            updateBtn.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(Ui.softBounce).start()
        } else if (r == null && was) {
            updateBtn.visibility = View.GONE
        }
        barMiniDot(r != null)
    }

    private fun barMiniDot(on: Boolean) {
        if (!::barMini.isInitialized) return
        barMini.foreground = if (on) android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Ui.ACCENT); setStroke(dp(2), Color.WHITE)
        }.let { dot -> android.graphics.drawable.LayerDrawable(arrayOf(dot)).apply {
            setLayerSize(0, dp(12), dp(12)); setLayerGravity(0, Gravity.TOP or Gravity.END)
        } } else null
    }

    override fun onPause() {
        super.onPause()
        isResumedNow = false
        if (started) {
            saveTabs(); if (privacyMode) savePrivacyTabs()
            if (main.hasCallbacks(historySave)) { main.removeCallbacks(historySave); history.save() }
        }
        SearchWidget.refresh(this)
        ListWidget.refresh(this)
    }

    override fun onStop() {
        super.onStop()
        // leaving the app locks Privacy mode again
        // (not while the file picker is open for a page: the upload would be cancelled under you)
        if (started && privacyMode && !prompts.choosingFile) exitPrivacy(locked = true)
        // you've been somewhere else since, so Back shouldn't throw you out to the app that opened this page any more
        tabs.forEach { it.fromApp = false }
    }

    override fun onDestroy() {
        if (started && privacyMode) privacyTabs.forEach { closeSession(it) }
        updateReceiver?.let { runCatching { unregisterReceiver(it) } }
        Downloads.onSay = null; Downloads.onChange = null; Downloads.onEnd = null; Autofill.onColor = null
        signal?.let { runCatching { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (started) { root.requestApplyInsets(); main.post { relayout() } }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_FILE -> prompts.onFileResult(if (resultCode == RESULT_OK) data else null)
            REQ_IMPORT -> if (resultCode == RESULT_OK) data?.data?.let { runImport(it) }
            REQ_BG -> {
                val studio = photoPickStudio
                photoPickStudio = null
                if (resultCode == RESULT_OK && data != null) savePickedPhotos(data, studio)
            }
            REQ_THEME_PHOTO -> if (resultCode == RESULT_OK) data?.data?.let { readThemePhoto(it) }
            REQ_VOICE -> if (resultCode == RESULT_OK) data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { go(it) }
            REQ_BACKUP -> if (resultCode == RESULT_OK) data?.data?.let { writeBackup(it) }
            REQ_XPI -> if (resultCode == RESULT_OK) data?.data?.let { Extensions.installFile(this, it) }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERM) prompts.onAndroidPermissionResult(grantResults.isNotEmpty() && grantResults.all { it == 0 })
        if (requestCode == REQ_CAL) refreshGlance(fetch = false)
        if (requestCode == REQ_NOTIFY) {
            notifyPromptPending = false
            reminderAfterPrompt?.let { reminderSaved(it) }
            reminderAfterPrompt = null
        }
    }

    private fun handleIntent(i: Intent?): Boolean {
        i ?: return false
        if (i.action == ListWidget.ACTION_OPEN_TAB) {
            val u = i.getStringExtra("url") ?: return false
            closeSheet(animate = false)
            val hit = tabs.firstOrNull { it.url == u && !it.private }
            if (hit != null) select(hit) else newTab(u, select = true)
            return true
        }
        if (i.action == SearchWidget.ACTION_SEARCH) {
            // from the home-screen widget: straight to a fresh search with the keyboard up
            closeSheet(animate = false)
            val cur = active
            if (cur == null || cur.url.isNotBlank()) newTab("", select = true) else select(cur)
            setMinimized(false)
            main.postDelayed({
                urlField.requestFocus(); urlField.selectAll(); showKeyboard()
            }, 350)
            return true
        }
        when (i.action) {
            ACTION_DOWNLOADS -> { if (tabs.isEmpty()) newTab("", select = true) else if (!started) select(active ?: tabs.first()); closeGrid(null, animate = false); showDownloads(); return true }
            "com.eggbert.worldwideegg.SEARCH_NOW" -> return handleIntent(Intent(SearchWidget.ACTION_SEARCH))
            "com.eggbert.worldwideegg.NEW_TAB", "com.eggbert.worldwideegg.SCAN" -> {
                closeSheet(animate = false); closeGrid(null, animate = false)
                val cur = active
                if (cur == null || cur.url.isNotBlank()) newTab("", select = true) else select(cur)
                if (i.action!!.endsWith("SCAN")) main.postDelayed({ scanCode() }, 300)
                return true
            }
            "com.eggbert.worldwideegg.PRIVACY" -> {
                if (tabs.isEmpty()) newTab("", select = true) else select(active ?: tabs.first())
                if (!privacyMode) main.postDelayed({ if (!privacyMode) togglePrivacy() }, 300)
                return true
            }
        }
        val target = when (i.action) {
            // only web links from other apps: an app could otherwise hand us javascript:, file: or about: URLs
            Intent.ACTION_VIEW -> i.dataString?.takeIf { (Uri.parse(it).scheme?.lowercase() ?: "") in setOf("http", "https") }
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { t ->
                Regex("""https?://\S+""").find(t)?.value ?: toUrl(t, prefs)
            }
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra("query")?.let { prefs.searchUrl(it) }
            else -> null
        }
        if (target.isNullOrBlank()) return false
        closeSheet(animate = false); closeGrid(null, animate = false)
        val was = active
        // already open? go to that tab instead of opening it twice
        val open = if (i.action == Intent.ACTION_VIEW) tabs.firstOrNull { sameUrl(it.url, target) } else null
        val t = if (open != null) open.also { select(it) } else newTab(target, select = true)
        // a link from another app: Back takes you straight back there
        if (i.action == Intent.ACTION_VIEW && referrer?.host != packageName) {
            t.fromApp = true; openedOver = if (open == null) was?.id ?: -1 else -1
        }
        return true
    }

    /** The tab you were on before a link from another app opened on top of it. */
    private var openedOver = -1L

    private fun sameUrl(a: String, b: String) = a.isNotBlank() && a.substringBefore('#').removeSuffix("/") == b.substringBefore('#').removeSuffix("/")

    /** Back to the app that opened this page. Its tab goes too, unless it was already open before. */
    private fun backToApp(t: Tab) {
        t.fromApp = false
        moveTaskToBack(true)
        val under = openedOver; openedOver = -1
        if (under < 0) return
        main.postDelayed({
            if (t !in tabs || isResumedNow) return@postDelayed
            tabs.firstOrNull { it.id == under }?.let { if (t === active) select(it) }
            closeTab(t)
        }, 400)
    }

    private var signal: android.net.ConnectivityManager.NetworkCallback? = null

    private fun online() = try {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Exception) { true }

    /** When the signal comes back, pages that couldn't load because of it load by themselves. */
    private fun watchSignal() {
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) { main.postDelayed({ if (!isDestroyed) tabs.filter { it.failedOffline }.forEach { if (it === active || it === splitTab) retry(it) } }, 700) }
        }
        try { getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(cb); signal = cb } catch (_: Exception) { }
    }

    private fun retry(t: Tab) {
        val url = t.failed ?: return
        t.failed = null; t.failedOffline = false; t.url = url
        t.session?.loadUri(url)
    }

    // ============================================================ UI

    private fun dp(v: Int) = Ui.dpi(this, v)

    private fun buildUi() {
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#141210")) }

        gecko = PullGecko(this).apply {
            atTop = { sheet == null && !urlField.hasFocus() && active?.url?.isNotBlank() == true }
            onPull = { p -> showPull(p) }
            onRelease = { go -> endPull(go) }
        }
        root.addView(gecko, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        switchCover = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_START; visibility = View.GONE
            setBackgroundColor(Ui.theme.bg)
        }
        root.addView(switchCover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { topMargin = statusInset })
        pullDot = Ui.text(this, "⟳", 22f, bold = true).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; elevation = dp(8).toFloat()
        }
        root.addView(pullDot, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        // right-hand pane for split view (unfolded only)
        gecko2 = GeckoView(this).apply { visibility = View.GONE }
        root.addView(gecko2, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        splitBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; visibility = View.GONE; elevation = dp(10).toFloat()
            background = Ui.glass(this@MainActivity, 20f, 0xF4); setPadding(dp(4), dp(4), dp(4), dp(4))
            fun b(label: String, desc: String, act: () -> Unit) = addView(Ui.text(this@MainActivity, label, 16f, bold = true).apply {
                gravity = Gravity.CENTER; contentDescription = desc; layoutParams = LinearLayout.LayoutParams(dp(44), dp(36))
                setOnClickListener { act() }; Ui.squish(this)
            })
            b("⇄", "Swap sides") { splitTab?.let { select(it) } }
            b("✕", "End split view") { exitSplit() }
        }
        root.addView(splitBar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        loadBuddy = Mascot(this, "walk").apply { visibility = View.GONE; alpha = 0f; elevation = dp(6).toFloat() }
        root.addView(loadBuddy, FrameLayout.LayoutParams(dp(54), dp(70), Gravity.BOTTOM or Gravity.START))

        // invisible grip in the bottom-right corner: drag it in to pad the page on the unfolded screen
        padHandle = View(this).apply {
            visibility = View.GONE
            var x0 = 0f; var y0 = 0f; var start = 0; var live = 0; var moved = false
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; start = sitePad(); live = start; moved = false }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - x0; val dy = e.rawY - y0
                        if (!moved && (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6))) {
                            moved = true; v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            padLabel.background = Ui.glass(this@MainActivity, 18f, 0xF4)
                            padLabel.animate().cancel(); padLabel.alpha = 1f; padLabel.visibility = View.VISIBLE
                        }
                        if (moved) {
                            val w = root.width.coerceAtLeast(1)
                            // left or down adds padding; right or up takes it away (up has room to get back to full width)
                            val next = (start + (dy - dx) * 100f / w).toInt().coerceIn(0, 25)
                            if (next != live) {
                                live = next; applyPagePad(live)
                                if (live == 0 || live == 25) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            padLabel.text = if (live == 0) "No side padding" else "Side padding · $live%"
                        }
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        if (moved) {
                            // this site keeps it, and it becomes the starting point for sites you haven't set
                            if (!privacyMode) prefs.unfoldedPad = live
                            active?.let { setSite(it, "pad", live) }
                            padLabel.animate().alpha(0f).setStartDelay(500).setDuration(250).withEndAction { padLabel.visibility = View.GONE }.start()
                        }
                    }
                }
                true
            }
            // keep Android's back swipe from grabbing the corner
            addOnLayoutChangeListener { hv, _, _, _, _, _, _, _, _ -> hv.systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, hv.width, hv.height)) }
        }
        root.addView(padHandle, FrameLayout.LayoutParams(dp(40), dp(64), Gravity.BOTTOM or Gravity.END))
        padLabel = Ui.text(this, "", 14f, bold = true).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; elevation = dp(8).toFloat()
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        root.addView(padLabel, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        homeWrap = FrameLayout(this).apply { visibility = View.GONE }
        homeBgA = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }
        homeBgB = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        homeScrim = View(this)
        homeWrap.addView(homeBgA, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        homeWrap.addView(homeBgB, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        homeWrap.addView(homeScrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        homeFx = HeroFx(this)
        homeWrap.addView(homeFx, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        homeCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        home = ScrollView(this).apply {
            addView(homeCol, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            isVerticalScrollBarEnabled = false; isFillViewport = true
        }
        homeWrap.addView(home, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(homeWrap, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        buildGlance()
        homeWrap.isClickable = false
        homeSwipe = HSwipe(this, { cardsRow }) { left -> if (left && !glanceShown) showGlance(true) else if (!left && glanceShown) showGlance(false) }

        progress = View(this).apply {
            setBackgroundColor(Color.parseColor("#F0C890")); pivotX = 0f; scaleX = 0f; alpha = 0f
        }
        root.addView(progress, FrameLayout.LayoutParams(MATCH_PARENT, dp(3), Gravity.TOP))

        // ---- suggestions (above the bar while typing)
        suggestList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        suggestScroll = CappedScroll(this).apply {
            addView(suggestList)
            visibility = View.GONE
            elevation = dp(8).toFloat()
            isVerticalScrollBarEnabled = false
        }
        root.addView(suggestScroll, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))

        // ---- floating bar
        barHolder = BarFrame(this, barHost(mini = false)).apply { clipChildren = false; clipToPadding = false }
        miniHolder = BarFrame(this, barHost(mini = true)).apply { clipChildren = false; clipToPadding = false; visibility = View.INVISIBLE }
        barFull = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
            elevation = dp(10).toFloat()
            isClickable = true   // a tap between two buttons belongs to the bar, not to the page under it
        }
        engineChip = Ui.text(this, "G", 15f, bold = true).apply {
            gravity = Gravity.CENTER; background = Ui.chip(this@MainActivity, radiusDp = 18f)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            setOnClickListener { toggleEngine() }
            Ui.squish(this)
        }
        urlField = EditText(this).apply {
            background = null; typeface = Ui.MONO; textSize = 16f; setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#99F2E8DA")); hint = "Search or type a site"
            isSingleLine = true; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.CENTER_HORIZONTAL
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSelectAllOnFocus(true)
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
            setOnFocusChangeListener { _, has -> onUrlFocus(has) }
            setOnEditorActionListener { _, _, _ -> go(text.toString()); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { if (hasFocus()) showSuggestions(s?.toString() ?: "") }
            })
            // holding picks the bar up (see BarFrame); while typing, a hold selects text as usual
            setOnLongClickListener { !hasFocus() }
        }
        starBtn = Ui.text(this, "☆", 20f).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { toggleBookmark() }
            Ui.squish(this)
        }
        // protection, one tap: pauses it on this site (remembered), tap again to turn it back on
        shieldBtn = Ui.text(this, "⛨", 19f).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(38), dp(40))
            setOnClickListener { active?.takeIf { it.url.isNotBlank() }?.let { setTrusted(it, !paused(it)) } }
            setOnLongClickListener { showSheet("Protection") { it.addView(protectionCard(active)) }; true }
            Ui.squish(this)
        }
        updateBtn = Ui.text(this, "⬆ Update", 13f, bold = true, color = Color.BLACK).apply {
            gravity = Gravity.CENTER; visibility = View.GONE
            background = Ui.chip(this@MainActivity, Ui.ACCENT, 15f)
            setPadding(dp(12), 0, dp(12), 0)
            contentDescription = "Update available. Tap to install."
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, dp(32)).apply { marginEnd = dp(2) }
            setOnClickListener { (tag as? Updater.Release)?.let { installUpdate(it) } ?: checkUpdateNow() }
            Ui.squish(this)
        }
        menuBtn = Ui.text(this, "⋯", 22f, bold = true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { showMenu() }
            setOnLongClickListener { holdArc() }
            Ui.squish(this)
        }
        // your tabs: the number is how many are open
        tabsNum = Ui.text(this, "", 12f, bold = true).apply { gravity = Gravity.CENTER; maxLines = 1; setShadowLayer(0f, 0f, 0f, 0); includeFontPadding = false }
        tabsBtn = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)); isClickable = true
            addView(tabsNum, FrameLayout.LayoutParams(dp(25), dp(25), Gravity.CENTER))
            setOnClickListener { showTabs() }
            Ui.squish(this)
        }
        clearBtn = Ui.text(this, "×", 18f).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; layoutParams = LinearLayout.LayoutParams(dp(44), dp(40)); contentDescription = "Clear"
            setOnClickListener { if (urlField.text.isEmpty()) hideKeyboard() else urlField.setText("") }
            Ui.squish(this)
        }
        barFull.addView(engineChip); barFull.addView(urlField); barFull.addView(clearBtn); barFull.addView(shieldBtn); barFull.addView(starBtn); barFull.addView(updateBtn); barFull.addView(tabsBtn); barFull.addView(menuBtn)
        barHolder.addView(barFull, FrameLayout.LayoutParams(MATCH_PARENT, dp(54)))

        findBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(6), 0); elevation = dp(10).toFloat(); visibility = View.GONE
        }
        findField = EditText(this).apply {
            background = null; textSize = 16f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#99F2E8DA"))
            hint = "Find in page"; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
            setOnEditorActionListener { _, _, _ -> findNext(false); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: Editable?) { findQuery(e?.toString() ?: "") }
            })
        }
        findCount = Ui.text(this, "", 13f, color = Ui.SOFT).apply { setPadding(dp(6), 0, dp(6), 0) }
        findBar.addView(findField); findBar.addView(findCount)
        listOf("▲" to { findNext(true) }, "▼" to { findNext(false) }, "×" to { closeFind() }).forEach { (lbl, act) ->
            findBar.addView(Ui.text(this, lbl, 18f, bold = true).apply {
                gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)); setOnClickListener { act() }
            })
        }
        barHolder.addView(findBar, FrameLayout.LayoutParams(MATCH_PARENT, dp(54)))

        barMini = Ui.text(this, "", 12.5f, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), 0)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(280)
            elevation = dp(8).toFloat()
            setOnClickListener { tucked = false; setMinimized(false) }
        }
        miniHolder.addView(barMini, FrameLayout.LayoutParams(WRAP_CONTENT, dp(MINI_H)))
        // both sit at the screen's corner and are moved into place by translation, so moving them never re-lays out the page
        root.addView(barHolder, FrameLayout.LayoutParams(barWidth(), dp(BAR_H), Gravity.TOP or Gravity.LEFT))
        root.addView(miniHolder, FrameLayout.LayoutParams(WRAP_CONTENT, dp(MINI_H), Gravity.TOP or Gravity.LEFT))
        miniHolder.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ -> if (r - l != or_ - ol) placeBar() }

        root.setOnApplyWindowInsetsListener { _, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars())
            val ime = ins.getInsets(WindowInsets.Type.ime())
            val moved = statusInset != bars.top || navInset != bars.bottom
            statusInset = bars.top
            bottomInset = maxOf(bars.bottom, ime.bottom)
            navInset = bars.bottom
            val was = lastIme
            // autofill strip rides on top of the keyboard, and goes away with it
            if (was > 0 && ime.bottom == 0) hideFillStrip()
            else if (fillStrip != null && ime.bottom != was) main.post { if (fillStrip != null) showFillStrip(animate = false) }
            lastIme = ime.bottom
            if (!imeMoving) imeNow = ime.bottom
            if (moved) {
                (gecko.layoutParams as FrameLayout.LayoutParams).topMargin = if (fullscreen) 0 else statusInset
                (progress.layoutParams as FrameLayout.LayoutParams).topMargin = statusInset
                (switchCover.layoutParams as FrameLayout.LayoutParams).topMargin = statusInset
                root.requestLayout()
            }
            if (was == 0 && ime.bottom > 0) pageKeyboard(true) else if (was > 0 && ime.bottom == 0) pageKeyboard(false)
            sizeBar(); homePads(); fitSheet()
            ins
        }
        // the bar rides up and down with the keyboard, frame by frame, instead of jumping
        root.setWindowInsetsAnimationCallback(object : WindowInsetsAnimation.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            private fun ime(a: WindowInsetsAnimation) = a.typeMask and WindowInsets.Type.ime() != 0
            override fun onPrepare(a: WindowInsetsAnimation) { if (ime(a)) { imeMoving = true; main.removeCallbacks(imeSettle); main.postDelayed(imeSettle, 900) } }
            override fun onProgress(ins: WindowInsets, running: MutableList<WindowInsetsAnimation>): WindowInsets {
                if (imeMoving) { imeNow = ins.getInsets(WindowInsets.Type.ime()).bottom; placeBar() }
                return ins
            }
            override fun onEnd(a: WindowInsetsAnimation) { if (ime(a)) { main.removeCallbacks(imeSettle); imeSettle.run() } }
        })
        skin()
        // fold / unfold: rebuild everything for the new screen size once it's laid out
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            if ((r - l) != (or_ - ol) || (b - t) != (ob - ot)) main.post { relayout() }
        }
        setContentView(root)
        window.insetsController?.setSystemBarsAppearance(0,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    /** Bubble width: full width on the cover screen, a comfy centred bubble when unfolded. */
    private var lastW = 0
    private var lastH = 0

    /** Re-fits the bar, home, glance page, tab grid and any open sheet to the current screen. */
    private fun relayout() {
        if (!started) return
        val w = root.width; val h = root.height
        if (w == 0 || (w == lastW && h == lastH)) return
        lastW = w; lastH = h
        spot = spots.get(w >= dp(560))
        sizeBar(); homePads(force = true)
        if (homeShown) { refreshHome(force = true); applyHomeBackground() }
        if (glanceShown) { glance?.translationX = 0f; home.translationX = -w * 0.25f; refreshGlance(false) }
        if (grid != null) { closeGrid(null, animate = false); openGrid(zoomIn = false) }
        if (sheet != null) closeSheet(animate = false)
        applyPagePad()
        refreshTabCount()
    }

    private fun barWidth(): Int {
        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        return minOf(w - dp(24), dp(620))
    }

    // ---- the bar: hold it to pick it up, put it anywhere. It keeps a spot for folded and one for unfolded.

    private val spots by lazy { BarSpots(this) }
    private var spot = BarSpot()
    /** Swiped away by hand: stays small until you tap it, however you scroll. */
    private var tucked = false
    private var barDragging = false
    private var barSlide: android.animation.ValueAnimator? = null
    private var imeNow = 0
    private var imeMoving = false
    private val imeSettle = Runnable { imeMoving = false; imeNow = lastIme; placeBar() }

    private fun rootW() = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
    private fun rootH() = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
    private fun barRoom(ime: Int) = BarRoom(rootW(), rootH(), statusInset, navInset, ime, dp(12), dp(10))
    private fun miniW() = miniHolder.width.takeIf { it > 0 } ?: dp(120)

    /** Top of the bar as it'll be once the keyboard has settled. */
    private fun barTop(ime: Int = lastIme) = BarMath.top(spot, barRoom(ime), dp(BAR_H))

    /** Moves both sizes of the bar to the spot. No layout, just translation. */
    private fun placeBar(animate: Boolean = false) {
        if (!::miniHolder.isInitialized || barDragging) return
        val r = barRoom(imeNow); val h = dp(BAR_H)
        val fx = BarMath.left(spot, r, barWidth()); val fy = BarMath.top(spot, r, h)
        val mx = BarMath.left(spot, r, miniW()); val my = BarMath.miniTop(spot, r, h, dp(MINI_H))
        barSlide?.cancel(); barSlide = null
        if (!animate) {
            barHolder.translationX = fx; barHolder.translationY = fy
            miniHolder.translationX = mx; miniHolder.translationY = my
            return
        }
        val a = floatArrayOf(barHolder.translationX, barHolder.translationY, miniHolder.translationX, miniHolder.translationY)
        barSlide = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 360; interpolator = Ui.softBounce
            addUpdateListener {
                val t = it.animatedValue as Float
                barHolder.translationX = a[0] + (fx - a[0]) * t; barHolder.translationY = a[1] + (fy - a[1]) * t
                miniHolder.translationX = a[2] + (mx - a[2]) * t; miniHolder.translationY = a[3] + (my - a[3]) * t
            }
            start()
        }
    }

    private fun moveBarTo(s: BarSpot) {
        spot = s
        spots.set(rootW() >= dp(560), s)
        placeBar(animate = true); sizeBar(place = false); homePads()
    }

    private fun barHost(mini: Boolean) = object : BarFrame.Host {
        private var x0 = 0f; private var y0 = 0f; private var centred = false
        private val v: BarFrame get() = if (mini) miniHolder else barHolder
        private fun idle() = !fullscreen && !urlField.hasFocus() && findBar.visibility != View.VISIBLE

        // the shield and the thumb arc have a hold of their own
        override fun canHold(rawX: Float, rawY: Float) = idle() &&
            (mini || !(over(shieldBtn, rawX, rawY) || (liveMenuStyle == "arc" && over(menuBtn, rawX, rawY))))
        override fun canTuck() = !mini && idle() && !homeShown
        override fun canFlip() = idle() && tabs.size > 1 && grid == null && sheet == null
        override fun low() = spot.low

        override fun onTabs() {
            val dir = if (spot.low) -1f else 1f
            barFull.animate().translationY(dir * dp(12)).setDuration(90).withEndAction {
                barFull.animate().translationY(0f).setDuration(260).setInterpolator(Ui.bounce).start()
            }.start()
            showTabs()
        }
        override fun onTuck() { tucked = true; setMinimized(true) }

        override fun onPickUp() {
            barSlide?.cancel(); barDragging = true
            x0 = v.translationX; y0 = v.translationY
            centred = spot.x == 0.5f
            v.pivotX = v.width / 2f; v.pivotY = v.height / 2f
            v.animate().scaleX(1.05f).scaleY(1.05f).setDuration(140).setInterpolator(null).start()
        }

        /** How close to the middle pulls it in. A bar that already fills the screen needs a real shove to count as sideways. */
        private fun snapX() = if (v.width > rootW() * 0.8f) rootW() * 0.2f else dp(28).toFloat()

        override fun onMove(dx: Float, dy: Float) {
            v.translationX = x0 + dx
            v.translationY = (y0 + dy).coerceIn(statusInset.toFloat(), (rootH() - navInset - v.height).toFloat())
            val now = Math.abs(v.translationX + v.width / 2f - rootW() / 2f) < snapX()
            if (now != centred) { centred = now; if (now) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        }

        override fun onDrop() {
            barDragging = false
            v.animate().scaleX(1f).scaleY(1f).setDuration(280).setInterpolator(Ui.bounce).start()
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            spots.hinted = true
            moveBarTo(BarMath.spot(v.translationX + v.width / 2f, v.translationY, v.height, barRoom(0), snapX(), dp(18).toFloat()))
            // once you've put it somewhere over a page, it stays the little bubble until you tap it
            if (!homeShown && idle()) { tucked = true; setMinimized(true) }
        }

        override fun onFlipMove(dx: Float) { v.getChildAt(0).translationX = dx * 0.25f }
        override fun onFlip(dir: Int) {
            v.getChildAt(0).animate().translationX(0f).setDuration(260).setInterpolator(Ui.softBounce).start()
            if (dir != 0) flipTab(dir)
        }
    }

    /** Typing on a page: the bar shrinks out of the way of what you're typing, and comes back with the keyboard's exit. */
    private var shrunkForTyping = false
    private fun pageKeyboard(open: Boolean) {
        if (open) {
            if (minimized || urlField.hasFocus() || findBar.visibility == View.VISIBLE || sheet != null || grid != null || homeShown) return
            shrunkForTyping = true; setMinimized(true)
        } else if (shrunkForTyping) { shrunkForTyping = false; if (!tucked) setMinimized(false) }
    }

    /** Keeps the home screen's clock and shortcuts clear of the bar, wherever it is. */
    private fun homePads(force: Boolean = false) {
        if (!::home.isInitialized) return
        val top = barTop(0).toInt()
        val up = if (spot.low) statusInset + dp(24) else top + dp(BAR_H) + dp(24)
        val down = if (spot.low) rootH() - top + dp(32) else navInset + dp(28)
        if (force || home.paddingTop != up || home.paddingBottom != down) home.setPadding(0, up, 0, down)
    }

    /** Bottom margin that keeps something [h] tall near the bottom of the screen clear of the bar and the keyboard. */
    private fun clearOfBar(h: Int): Int {
        val base = bottomInset + dp(10)
        if (barHolder.visibility != View.VISIBLE && miniHolder.visibility != View.VISIBLE) return base
        val top = if (minimized) BarMath.miniTop(spot, barRoom(lastIme), dp(BAR_H), dp(MINI_H)) else barTop()
        val bottom = top + dp(if (minimized) MINI_H else BAR_H)
        val from = rootH() - base - h
        return if (bottom > from - dp(4) && top < rootH() - base + dp(4)) (rootH() - top).toInt() + dp(8) else base
    }

    /** Fits the bar's width and the suggestions panel to the screen. [place] also puts the bar on its spot. */
    private fun sizeBar(place: Boolean = true) {
        val barW = barWidth()
        val lp = barHolder.layoutParams as FrameLayout.LayoutParams
        if (lp.width != barW) { lp.width = barW; barHolder.requestLayout() }
        // suggestions open on whichever side of the bar has more room, never under the status bar or the keyboard
        val at = barTop()
        val above = at - statusInset - dp(16)
        val below = rootH() - bottomInset - at - dp(BAR_H) - dp(18)
        val up = above >= below
        val want = FrameLayout.LayoutParams(barW, WRAP_CONTENT, (if (up) Gravity.BOTTOM else Gravity.TOP) or Gravity.LEFT).apply {
            leftMargin = BarMath.left(spot, barRoom(lastIme), barW).toInt()
            if (up) bottomMargin = (rootH() - at).toInt() + dp(8) else topMargin = at.toInt() + dp(BAR_H) + dp(8)
        }
        val now = suggestScroll.layoutParams as FrameLayout.LayoutParams
        val cap = minOf(dp(460).toFloat(), if (up) above else below).toInt().coerceAtLeast(dp(120))
        if (now.width != want.width || now.gravity != want.gravity || now.leftMargin != want.leftMargin || now.topMargin != want.topMargin ||
            now.bottomMargin != want.bottomMargin || suggestScroll.maxHeight != cap) {
            suggestScroll.maxHeight = cap; suggestScroll.layoutParams = want
        }
        if (place) placeBar()
    }

    /** Shrinks the bar to its small version or brings it back. Only fades and scales, so scrolling stays smooth. */
    private fun setMinimized(min: Boolean) {
        if (min == minimized || fullscreen || barDragging) return
        if (min && (urlField.hasFocus() || findBar.visibility == View.VISIBLE)) return
        minimized = min
        if (!min) shrunkForTyping = false
        val inn = if (min) miniHolder else barHolder
        val out = if (min) barHolder else miniHolder
        // both grow and shrink around the small bar's place, so one seems to turn into the other
        barHolder.pivotX = miniHolder.translationX + miniW() / 2f - barHolder.translationX
        barHolder.pivotY = miniHolder.translationY + dp(MINI_H) / 2f - barHolder.translationY
        miniHolder.pivotX = miniW() / 2f; miniHolder.pivotY = dp(MINI_H) / 2f
        if (inn.visibility != View.VISIBLE) {
            inn.alpha = 0f; inn.scaleX = if (min) 1.35f else 0.7f; inn.scaleY = if (min) 1.35f else 0.7f
            inn.visibility = View.VISIBLE
        }
        inn.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(if (min) 200 else 260)
            .setInterpolator(if (min) android.view.animation.DecelerateInterpolator() else Ui.softBounce).withLayer().start()
        out.animate().alpha(0f).scaleX(if (min) 0.6f else 1.2f).scaleY(if (min) 0.6f else 1.2f).setStartDelay(0).setDuration(if (min) 170 else 120)
            .setInterpolator(android.view.animation.AccelerateInterpolator()).withLayer()
            .withEndAction { if (minimized == min && !fullscreen) out.visibility = View.INVISIBLE }.start()
    }

    /** Puts the right size of the bar on screen with no animation (after fullscreen, find, and so on). */
    private fun settleBar() {
        listOf(barHolder to !minimized, miniHolder to minimized).forEach { (v, on) ->
            v.animate().cancel(); v.alpha = 1f; v.scaleX = 1f; v.scaleY = 1f
            v.visibility = if (fullscreen) View.GONE else if (on) View.VISIBLE else View.INVISIBLE
        }
        placeBar()
    }

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        settleBar()
        (gecko.layoutParams as FrameLayout.LayoutParams).topMargin = if (on) 0 else statusInset
        gecko.requestLayout()
        applyPagePad()
        // a fullscreen video shrinks into a floating window when you leave the app
        try {
            setPictureInPictureParams(android.app.PictureInPictureParams.Builder()
                .setAutoEnterEnabled(on).setSeamlessResizeEnabled(true)
                .setAspectRatio(android.util.Rational(16, 9)).build())
        } catch (_: Exception) { }
        window.insetsController?.let {
            if (on) {
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsets.Type.systemBars())
            } else it.show(WindowInsets.Type.systemBars())
        }
    }

    private fun refreshBar() {
        val t = active
        if (!urlField.hasFocus()) {
            urlField.setText(if (t == null || t.url.isBlank()) "" else host(t.url))
        }
        Icons.set(barMini, when {
            t == null || t.url.isBlank() -> if (t?.private == true) "Privacy · New tab" else "New tab"
            else -> (if (t.private) "🕶 " else "") + (if (paused(t)) "⛉ " else "") +
                (if (t.url.startsWith("https") && t.secure) "🔒 " else if (t.url.startsWith("http:")) "⚠ " else "") + host(t.url)
        })
        Icons.set(starBtn, if (t != null && bookmarks.contains(t.url)) "★" else "☆")
        val onPage = t != null && t.url.isNotBlank()
        fitBarButtons()
        if (onPage) {
            val off = paused(t)
            // on a checkout page the shield wears the accent colour, so it's easy to find if payment acts up
            shieldBtn.setTextColor(if (off) Color.parseColor("#F5A524") else if (payWords.containsMatchIn(t!!.url)) Ui.ACCENT else Ui.TEXT)
            Icons.set(shieldBtn, if (off) "⛉" else "⛨")
            shieldBtn.contentDescription = if (off) "Protection paused here. Tap to turn it back on." else "Protection on. Tap to pause it on this site."
        }
        engineChip.text = prefs.engineLetter
        refreshProgress()
    }

    /** While you type, the address gets the whole bar. On the home screen there's nothing to bookmark or protect. */
    private fun fitBarButtons() {
        val typing = urlField.hasFocus(); val page = active?.url?.isNotBlank() == true
        fun show(v: View, on: Boolean) { val to = if (on) View.VISIBLE else View.GONE; if (v.visibility != to) v.visibility = to }
        show(clearBtn, typing)
        show(shieldBtn, page && !typing); show(starBtn, page && !typing)
        show(tabsBtn, !typing); show(menuBtn, !typing)
        show(updateBtn, updateBtn.tag != null && !typing)
    }

    /** The loading line. On its own, because pages report progress many times a second. */
    private fun refreshProgress() {
        val p = active?.progress ?: 100
        if (p in 1..99) {
            progress.animate().alpha(1f).scaleX(p / 100f).setDuration(200).start()
        } else {
            progress.animate().scaleX(1f).setDuration(150).withEndAction {
                progress.animate().alpha(0f).setDuration(250).withEndAction { progress.scaleX = 0f }.start()
            }.start()
        }
    }

    /** The number on the tabs button. */
    private fun refreshTabCount() {
        if (!::tabsNum.isInitialized) return
        val n = if (tabs.size > 99) "99+" else tabs.size.toString()
        if (tabsNum.text.toString() == n) return
        val had = tabsNum.text.isNotEmpty()
        tabsNum.text = n
        tabsNum.textSize = if (n.length > 2) 9.5f else 12f
        tabsBtn.contentDescription = "Tabs, ${tabs.size} open"
        if (had) tabsNum.animate().scaleX(1.18f).scaleY(1.18f).setDuration(90).withEndAction {
            tabsNum.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(Ui.bounce).start()
        }.start()
    }

    /** Swiping the bar sideways: the next or previous tab slides in over the page. */
    private fun flipTab(dir: Int) {
        val i = tabs.indexOf(active)
        val t = tabs.getOrNull(i + dir)
        if (t == null || active == null) { root.performHapticFeedback(HapticFeedbackConstants.REJECT); return }
        val pic = t.thumb
        root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        if (pic == null || t.url.isBlank() || homeShown) { select(t); return }
        capture()
        switchCover.animate().cancel()
        switchCover.setImageBitmap(pic); switchCover.alpha = 1f; switchCover.visibility = View.VISIBLE
        switchCover.translationX = dir * rootW().toFloat()
        switchCover.animate().translationX(0f).setStartDelay(0).setDuration(240).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
            .withEndAction { if (t in tabs && sheet == null && grid == null) select(t) else hideCover() }.start()
    }

    private fun toggleEngine() {
        prefs.engine = prefs.nextEngine()
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        engineChip.animate().rotationY(180f).setDuration(220).withEndAction {
            engineChip.rotationY = 0f; refreshBar()
        }.start()
        // on a results page, the same search again with the other one
        val again = if (urlField.hasFocus()) null else active?.url?.let { SearchKeys.queryOf(it) }
        if (again != null) load(prefs.searchUrl(again))
        Toast.makeText(this, if (again != null) "Same search on ${prefs.engineName}" else "Searching with ${prefs.engineName}", Toast.LENGTH_SHORT).show()
        if (urlField.hasFocus()) showSuggestions(urlField.text.toString())
    }

    // ============================================================ address bar

    private fun onUrlFocus(has: Boolean) {
        if (has) {
            tucked = false; setMinimized(false); dropSnack()
            val u = active?.url ?: ""
            fitBarButtons()
            urlField.setText(u)
            urlField.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            urlField.selectAll()
            showSuggestions("")
        } else {
            sugFor++   // anything still being looked up is no longer wanted
            urlField.gravity = Gravity.CENTER_VERTICAL or Gravity.CENTER_HORIZONTAL
            suggestScroll.visibility = View.GONE
            refreshBar()
        }
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(urlField.windowToken, 0)
        urlField.clearFocus()
        gecko.requestFocus()
    }

    private fun go(input: String) {
        val url = SearchKeys.find(input, prefs.allSearchKeys)?.let { (k, words) -> k.link(words) } ?: toUrl(input, prefs)
        hideKeyboard()
        if (url.isBlank()) return
        load(url)
    }

    private fun load(url: String) {
        val t = active ?: newTab("", select = true)
        if (t !in tabs) return
        t.url = url; t.fromApp = false; t.failed = null; t.failedOffline = false
        showHome(false); paintTop()
        hideCover()
        val s = ensureSession(t) ?: return
        t.reviving = false
        s.loadUri(url)
        attachWhenOpen(s, 0)
        refreshBar()
    }

    private var suggestTask = Runnable { }

    /** One line in the list above the bar. [site] shows that site's icon, otherwise [icon] is drawn. */
    private class Sug(val icon: String, val site: String?, val title: String, val sub: String?, val act: () -> Unit)
    private inner class SugRow {
        val icon = Ui.text(this@MainActivity, "", 16f, bold = true).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) } }
        val title = Ui.text(this@MainActivity, "", 16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val sub = Ui.text(this@MainActivity, "", 13f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val view = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(52)
            setPadding(dp(12), dp(7), dp(14), dp(7)); isClickable = true
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.parseColor("#33FFF1DC")), null, Ui.chip(this@MainActivity, Color.WHITE, 16f))
            addView(icon)
            addView(LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(sub) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        private var shown: String? = null
        fun bind(s: Sug) {
            title.text = s.title
            sub.text = s.sub ?: ""; sub.visibility = if (s.sub.isNullOrBlank()) View.GONE else View.VISIBLE
            val key = "${s.site}|${s.icon}"
            if (shown != key) {
                shown = key; icon.background = null; icon.tag = null
                Icons.set(icon, s.icon)
                if (s.site != null) SiteIcons.into(icon, s.site)
            }
            view.setOnClickListener { s.act() }
        }
    }
    private val sugRows = ArrayList<SugRow>()
    private var sugFor = 0

    /** Rows are kept and refilled, never rebuilt, so the list doesn't flicker while you type. */
    private fun showSugs(list: List<Sug>, quick: Boolean = false) {
        quickRow.visibility = if (quick) View.VISIBLE else View.GONE
        while (sugRows.size < list.size) sugRows += SugRow().also { suggestList.addView(it.view) }
        sugRows.forEachIndexed { i, r ->
            val s = list.getOrNull(i)
            r.view.visibility = if (s == null) View.GONE else View.VISIBLE
            if (s != null) r.bind(s)
        }
        suggestScroll.visibility = if ((list.isEmpty() && !quick) || !urlField.hasFocus()) View.GONE else View.VISIBLE
    }

    /** Speak a search or scan a code, at the top of the list before you've typed anything. */
    private val quickRow: LinearLayout by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), dp(4), dp(4), dp(6))
            listOf(Triple("🎤", "Speak") { speakSearch() }, Triple("▣", "Scan a code") { hideKeyboard(); scanCode() }).forEachIndexed { i, (icon, label, act) ->
                addView(Ui.text(this@MainActivity, "$icon  $label", 14.5f, bold = true).apply {
                    gravity = Gravity.CENTER; background = Ui.chip(this@MainActivity, radiusDp = 20f); setPadding(dp(10), 0, dp(10), 0); contentDescription = label
                    setOnClickListener { act() }; Ui.squish(this)
                }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { if (i > 0) marginStart = dp(8) })
            }
            suggestList.addView(this, 0)
        }
    }

    private fun speakSearch() {
        hideKeyboard()
        try {
            startActivityForResult(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say what to search for"), REQ_VOICE)
        } catch (_: Exception) { toast("Your phone has no voice typing app") }
    }

    /** Scans a QR code or barcode. Links open; anything else can be copied or searched. */
    private fun scanCode() {
        try {
            com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(this, com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder().enableAutoZoom().build())
                .startScan().addOnSuccessListener { code -> scanned(code.rawValue.orEmpty()) }
                .addOnFailureListener { toast("The scanner isn't ready yet. Try again in a minute.") }
        } catch (_: Throwable) { toast("Couldn't open the scanner") }
    }

    private fun scanned(text: String) {
        val t = text.trim()
        if (t.isEmpty()) { toast("Nothing in that code"); return }
        val url = toUrl(t, prefs)
        if (Regex("""^https?://""", RegexOption.IGNORE_CASE).containsMatchIn(url) && !url.startsWith(prefs.searchUrl(""))) {
            if (active?.url?.isBlank() != false) load(url) else newTab(url, select = true)
            return
        }
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Scanned").setMessage(t.take(600))
            .setPositiveButton("Search") { _, _ -> newTab(prefs.searchUrl(t), select = true) }
            .setNeutralButton("Copy") { _, _ -> copy(t) }.setNegativeButton("Close", null).create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA)); d.show()
    }

    private fun open(url: String): () -> Unit = { hideKeyboard(); load(url) }

    private fun showSuggestions(q: String) {
        val query = q.trim()
        val turn = ++sugFor
        main.removeCallbacks(suggestTask)
        if (query.isEmpty()) {
            val list = ArrayList<Sug>()
            copiedLink()?.let { list += it }
            bookmarks.items.take(6).forEach { p -> list += Sug("★", p.site, p.label, p.site, open(p.url)) }
            parked.items.take(4).forEach { p -> list += Sug("⏸", p.site, p.label, "Later · " + p.site) { hideKeyboard(); unpark(p) } }
            suggestScroll.scrollTo(0, 0)
            showSugs(list, quick = true)
            return
        }
        // what you typed always works right away; your own pages are looked up in the background and web suggestions join after
        val asUrl = toUrl(query, prefs)
        val first = ArrayList<Sug>()
        if (!asUrl.startsWith(prefs.searchUrl(""))) first += Sug("→", null, host(asUrl), asUrl) { go(query) }
        // "yt cats": straight to YouTube's own search
        SearchKeys.find(q, prefs.allSearchKeys)?.let { (k, words) -> first += Sug("⌕", host(k.url), words, "Search ${k.name}", open(k.link(words))) }
        val search = Sug("⌕", null, query, "Search ${prefs.engineName}", open(prefs.searchUrl(query)))
        val openTabs = tabs.filter { it !== active && it.url.isNotBlank() }.map { Page(it.url, it.title) to it }
        val marks = bookmarks.items.toList(); val later = parked.items.toList(); val past = history.items.toList()
        var mine: List<Sug> = emptyList(); var top: Sug? = null; var web: List<String> = emptyList()
        fun draw() {
            if (turn != sugFor) return
            val list = ArrayList<Sug>()
            if (first.isEmpty()) top?.let { list += it }
            list += first; list += search
            web.forEach { w -> list += Sug("⌕", null, w, null, open(prefs.searchUrl(w))) }
            list += mine
            showSugs(list)
        }
        if (suggestScroll.visibility != View.VISIBLE) draw()
        Find.pool.execute {
            if (turn != sugFor) return@execute
            val seen = HashSet<String>()
            val hitTabs = Find.best(openTabs.map { it.first }, query, 2)
            val hitMarks = Find.best(marks, query, 4); val hitLater = Find.best(later, query, 2); val hitPast = Find.best(past, query, 8)
            // a site whose name starts with what you typed goes to the very top
            val words = Find.words(query)
            val best = (hitMarks + hitPast).filter { words.size == 1 && it.site.startsWith(words[0]) }.minByOrNull { it.url.length }
            main.post {
                if (turn != sugFor) return@post
                val rows = ArrayList<Sug>()
                best?.let { p -> seen += p.url; top = Sug("→", p.site, p.label, p.url.substringAfter("://").removePrefix("www.").removeSuffix("/"), open(p.url)) }
                hitTabs.forEach { p -> if (seen.add(p.url)) openTabs.firstOrNull { it.first === p }?.second?.let { t -> rows += Sug("⧉", p.site, t.label, "Switch to this tab") { hideKeyboard(); select(t) } } }
                hitMarks.forEach { p -> if (seen.add(p.url)) rows += Sug("★", p.site, p.label, p.site, open(p.url)) }
                hitLater.forEach { p -> if (seen.add(p.url)) rows += Sug("⏸", p.site, p.label, "Later · " + p.site) { hideKeyboard(); unpark(p) } }
                hitPast.forEach { p -> if (rows.size < 9 && seen.add(p.url)) rows += Sug("↺", p.site, p.label, p.url.substringAfter("://").removePrefix("www."), open(p.url)) }
                mine = rows; draw()
            }
        }
        // wait for a short pause in typing, so fast typing doesn't fire a web request per letter
        if (query.length >= 2 && prefs.suggestions && active?.private != true && !privacyMode) {
            val engine = prefs.engine
            suggestTask = Runnable { Suggest.pool.execute {
                if (turn != sugFor) return@execute
                val list = Suggest.fetch(engine, query)
                main.post { if (turn == sugFor && list.isNotEmpty()) { web = list; draw() } }
            } }
            main.postDelayed(suggestTask, 120)
        }
    }

    /** A link sitting on the clipboard, ready to open. Only read when you tap it, so Android doesn't announce it each time. */
    private fun copiedLink(): Sug? {
        val cb = getSystemService(ClipboardManager::class.java)
        val d = try { cb.primaryClipDescription } catch (_: Exception) { null } ?: return null
        val sure = try { d.classificationStatus == android.content.ClipDescription.CLASSIFICATION_COMPLETE &&
            d.getConfidenceScore(android.view.textclassifier.TextClassifier.TYPE_URL) > 0.7f } catch (_: Exception) { false }
        if (!sure) return null
        return Sug("⎘", null, "Open the link you copied", null) {
            val text = cb.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            val url = Regex("""https?://\S+""").find(text)?.value ?: text.trim()
            if (url.isBlank()) toast("Nothing copied") else go(url)
        }
    }

    // ============================================================ tabs

    private fun newTab(url: String, select: Boolean, after: Tab? = active): Tab {
        val t = Tab(url)
        t.private = privacyMode
        val idx = after?.let { tabs.indexOf(it) + 1 } ?: tabs.size
        tabs.add(idx.coerceIn(tabs.count { it.pinned }, tabs.size), t)
        if (select) {
            select(t)

        } else {
            t.lastUsed = System.currentTimeMillis() - 1
        }
        refreshTabCount()
        saveTabsSoon()
        return t
    }

    private fun showKeyboard() {
        getSystemService(InputMethodManager::class.java).showSoftInput(urlField, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun select(t: Tab) {
        if (t !in tabs) return
        // picking the tab that's in the right-hand pane swaps the two sides
        if (splitTab === t) {
            gecko2.releaseSession()
            val prev = active
            if (prev != null && prev in tabs && prev !== t && prev.url.isNotBlank()) splitTab = prev else exitSplit()
        }
        if (active !== t && grid == null) capture()
        if (active !== t) { askingOwner = false; hideFillStrip(); dropLoginCard() }
        val prev = active
        active = t
        t.lastUsed = System.currentTimeMillis()
        if (t.url.isBlank() && t.session == null) {
            // blank tab: no page to show yet
            prev?.session?.let { runtime.webExtensionController.setTabActive(it, false) }
            gecko.releaseSession()
        } else {
            val s = ensureSession(t) ?: return
            attachWhenOpen(s, 0)
        }
        tucked = false; barScroll.reset(t.lastScrollY)
        if (minimized) setMinimized(false)
        showHome(t.url.isBlank()); paintTop()
        refreshBar(); refreshTabCount(); trimSessions(); saveTabsSoon()
        applySite()
        splitTab?.let { st -> main.postDelayed({ showSplitPane(st, 0) }, 60) }
        showBuddy(t.url.isNotBlank() && t.progress < 100)
    }

    private fun attachWhenOpen(s: GeckoSession, tries: Int) {
        val t = active ?: return
        if (t !in tabs || t.session !== s) return
        if (!s.isOpen) {
            if (tries < 40) main.postDelayed({ attachWhenOpen(s, tries + 1) }, 50)
            return
        }
        if (gecko.session !== s) {
            // hold a picture of the page we're switching to over the view while it redraws,
            // so there's no solid-colour flash or flicker (popups opening and closing did this twice)
            val pic = t.thumb
            if (pic != null) {
                switchCover.animate().cancel(); switchCover.translationX = 0f
                switchCover.setImageBitmap(pic); switchCover.alpha = 1f; switchCover.visibility = View.VISIBLE
                // goes as soon as the page has really drawn (onFirstComposite), or after a moment if that never comes
                coverFor = s
                main.removeCallbacks(coverTimeout); main.postDelayed(coverTimeout, if (t.reviving) 4000 else 700)
            } else hideCover()
            gecko.session?.let { runtime.webExtensionController.setTabActive(it, false) }
            gecko.releaseSession()
            gecko.coverUntilFirstPaint(Ui.theme.bg)
            gecko.setSession(s)
            runtime.webExtensionController.setTabActive(s, true)
        }
    }

    private var coverFor: GeckoSession? = null
    private val coverTimeout = Runnable { liftCover() }

    /** The page underneath is ready: fade its picture away. */
    private fun liftCover() {
        main.removeCallbacks(coverTimeout); coverFor = null
        if (switchCover.visibility != View.VISIBLE) return
        switchCover.animate().alpha(0f).setStartDelay(40).setDuration(140).withEndAction { hideCover() }.start()
    }

    private fun hideCover() {
        main.removeCallbacks(coverTimeout); coverFor = null
        switchCover.animate().cancel()
        switchCover.visibility = View.GONE; switchCover.setImageDrawable(null); switchCover.translationX = 0f
    }

    private fun ensureSession(t: Tab): GeckoSession? {
        if (t !in tabs) return null
        t.session?.let { return it }
        if (t.parentId < 0) t.unprotected = paused(t)
        if (t.private && t.parentId < 0) t.desktop = privateDesktop(t)
        val s = Gecko.newSession(t.desktop || (!t.private && prefs.desktopSites), t.private, !t.unprotected)
        t.session = s
        attach(t, s)
        s.open(runtime)
        var restored = false
        try {
            (t.state ?: t.stateJson?.let { GeckoSession.SessionState.fromString(it) })?.let { s.restoreState(it); restored = true }
        } catch (_: Throwable) { }
        t.reviving = t.url.isNotBlank()   // it loads from scratch: keep its last picture up until it has drawn something
        if (!restored && t.url.isNotBlank()) s.loadUri(t.url)
        if (t === active) attachWhenOpen(s, 0)
        return s
    }

    private fun trimSessions() {
        val live = tabs.filter { it.session != null && it !== active && it !== splitTab }.sortedByDescending { it.lastUsed }
        live.drop(maxLive - 1).forEach { closeSession(it) }
    }

    private fun closeSession(t: Tab) {
        val s = t.session ?: return
        t.session = null
        if (gecko.session === s) gecko.releaseSession()
        if (gecko2.session === s) gecko2.releaseSession()
        MediaService.close(this, s)
        s.close()
    }

    private fun closeTab(t: Tab, park: Boolean = false) {
        val i = tabs.indexOf(t)
        if (i < 0) return
        if (park && t.url.isNotBlank() && !t.private) parked.addFront(Page(t.url, t.title))
        if (t.url.isNotBlank() && !t.private) {
            closed.add(0, Closed(t.url, t.title, t.state, if (t.state == null) t.stateJson else null, t.group, t.desktop, i, park, t.pinned))
            while (closed.size > 60) closed.removeAt(closed.size - 1)
        }
        tabs.removeAt(i)
        if (t === splitTab) exitSplit()
        closeSession(t)
        if (t === active) {
            active = null
            val next = tabs.firstOrNull { it.id == t.parentId } ?: tabs.getOrNull(i) ?: tabs.getOrNull(i - 1)
            if (next != null) select(next) else newTab("", select = true)
        }
        refreshTabCount(); saveTabsSoon()
    }

    /** Tabs you closed since opening the app, newest first, so any of them can come back with its back button intact. */
    private class Closed(val url: String, val title: String, val state: GeckoSession.SessionState?, val json: String?, val group: String?,
                         val desktop: Boolean, val at: Int, val parked: Boolean, val pinned: Boolean)
    private val closed = ArrayList<Closed>()

    /** Brings back the last [n] tabs you closed, where they were. */
    private fun reopenClosed(n: Int = 1) {
        if (closed.isEmpty()) { toast("No closed tabs to bring back"); return }
        if (privacyMode) return
        var last: Tab? = null
        repeat(minOf(n, closed.size)) {
            val c = closed.removeAt(0)
            if (c.parked) parked.remove(c.url)
            val t = Tab(c.url, c.title)
            if (c.state != null) t.state = c.state else t.stateJson = c.json
            t.group = c.group; t.desktop = c.desktop; t.pinned = c.pinned
            val pins = tabs.count { it.pinned }
            tabs.add(if (c.pinned) c.at.coerceIn(0, pins) else c.at.coerceIn(pins, tabs.size), t)
            last = t
        }
        if (grid != null) { rebuildGrid(); refreshTabCount(); saveTabsSoon() } else last?.let { select(it) }
    }

    /** "Closed" with an Undo. In Privacy mode closed tabs are gone for good, so there's nothing to undo. */
    private fun closedNote(park: Boolean, n: Int = 1) {
        val what = if (n == 1) (if (park) "Moved to Later" else "Tab closed") else if (park) "Moved $n tabs to Later" else "Closed $n tabs"
        if (privacyMode || closed.isEmpty()) { toast(what); return }
        snack(what, "Undo" to { reopenClosed(n) })
    }

    /** Closes several tabs at once, moving to one that stays first, so the pages in between never flash by. Returns how many can be undone. */
    private fun closeMany(list: List<Tab>, park: Boolean): Int {
        val going = list.filter { it in tabs }.toSet()
        val a = active
        if (a != null && a in going) {
            val i = tabs.indexOf(a)
            val stay = tabs.drop(i).firstOrNull { it !in going } ?: tabs.take(i).lastOrNull { it !in going }
            if (stay != null) select(stay) else newTab("", select = true)
        }
        going.forEach { closeTab(it, park = park && !it.private) }
        return going.count { it.url.isNotBlank() }
    }

    /** Puts tabs at the front and keeps them there, or lets them go again. */
    private fun setPinned(list: List<Tab>, on: Boolean) {
        list.filter { it in tabs && it.pinned != on }.forEach { t ->
            tabs.remove(t); t.pinned = false
            tabs.add(tabs.count { it.pinned }, t); t.pinned = on
        }
        saveTabsSoon()
    }

    /** Tabs showing the same page as another one. Keeps the one you're on, then a pinned one, then the one you used last. */
    private fun doubles(): List<Tab> = tabs.filter { it.url.isNotBlank() }.groupBy { it.url.substringBefore('#').removeSuffix("/") }.values
        .filter { it.size > 1 }.flatMap { same -> val keep = same.firstOrNull { it === active } ?: same.firstOrNull { it.pinned } ?: same.maxByOrNull { it.lastUsed }; same.filter { it !== keep && !it.pinned } }

    private var snackView: View? = null
    private fun dropSnack() { snackView?.let { root.removeView(it) }; snackView = null }

    /** A short note that floats just clear of the bar, with one thing you can tap. */
    private fun snack(text: String, action: Pair<String, () -> Unit>? = null, ms: Long = 4500) {
        dropSnack()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true
            background = Ui.glass(this@MainActivity, 23f, 0xFA); elevation = dp(18).toFloat()
            setPadding(dp(18), 0, dp(if (action != null) 6 else 18), 0)
        }
        row.addView(Ui.text(this, text, 14f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; maxWidth = minOf(rootW() - dp(150), dp(420)) })
        fun gone() { if (snackView === row) { snackView = null; row.animate().alpha(0f).translationY(dp(10).toFloat()).setDuration(160).withEndAction { root.removeView(row) }.start() } }
        if (action != null) row.addView(Ui.text(this, action.first, 14f, bold = true, color = Ui.ACCENT).apply {
            gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { gone(); action.second() }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT).apply { marginStart = dp(8) })
        val gap = if (grid != null) navInset + dp(84) else clearOfBar(dp(46))
        root.addView(row, FrameLayout.LayoutParams(WRAP_CONTENT, dp(46), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = gap })
        snackView = row
        row.alpha = 0f; row.translationY = dp(14).toFloat()
        row.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(Ui.softBounce).start()
        main.postDelayed({ gone() }, ms)
    }

    /** Closes the tab you're looking at like an old TV switching off, instead of just cutting to the next page. */
    private fun closeTabOnScreen(t: Tab, after: () -> Unit = {}) {
        if (t !in tabs) return
        if (t !== active || homeShown || grid != null || gecko.width == 0) { closeTab(t); after(); return }
        val s = t.session
        capture {
            if (t !in tabs || t.session !== s) return@capture
            val bmp = t.thumb
            if (bmp == null || t !== active) { closeTab(t); after(); return@capture }
            val at = root.indexOfChild(gecko) + 1
            val lp = { FrameLayout.LayoutParams(gecko.width, gecko.height, Gravity.TOP).apply { topMargin = (gecko.layoutParams as FrameLayout.LayoutParams).topMargin } }
            val tube = View(this).apply { setBackgroundColor(Color.BLACK) }
            val img = android.widget.ImageView(this).apply { setImageBitmap(bmp); scaleType = android.widget.ImageView.ScaleType.FIT_XY }
            root.addView(tube, at, lp()); root.addView(img, at + 1, lp())
            tabTransitions.add(tube); tabTransitions.add(img)
            closeTab(t); after()
            img.post {
                if (img in tabTransitions) CloseFx.run(img) {
                    removeTabTransition(img)
                    tube.animate().alpha(0f).setDuration(220).withEndAction { removeTabTransition(tube) }.start()
                }
            }
        }
    }

    /** DuckDuckGo-style fire button: closes every tab and wipes history, cookies and site data. */
    private fun confirmFire() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Burn everything?")
            .setMessage("Closes all ${tabs.size} tabs and clears history, cookies, site data and cache. You'll be signed out of websites.\n\nPrivacy mode's saved tabs are burned too. Bookmarks, Later tabs, remembered sign-ins, autofill and your settings stay.")
            .setPositiveButton("Burn") { _, _ -> fire() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun fire() {
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        closeSheet(animate = false); closeGrid(null, animate = false)
        exitSplit()
        if (fullscreen) setFullscreen(false)
        gecko.releaseSession()
        val closing = normalTabs + privacyTabs
        normalTabs.clear(); privacyTabs.clear(); privacyFile.delete()
        closing.forEach { t -> closeSession(t); t.thumb = null }
        val appCtx = applicationContext
        Io.run { privacyFile.delete(); thumbDir.listFiles()?.forEach { it.delete() }; Prompts.clearUploads(appCtx) }   // and again after any save still queued
        if (privacyMode) { privacyMode = false; privatePayHints.clear(); clearTabTransitions(); window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
        tabs = normalTabs; active = null; normalActive = null; privacyActive = null
        history.clear(); closed.clear(); SiteIcons.wipe()
        thumbDir.listFiles()?.forEach { it.delete() }
        runtime.storageController.clearData(StorageController.ClearFlags.ALL)
        newTab("", select = true)
        saveTabs()
        toast("All clear")
    }

    private fun unpark(p: Page) {
        parked.remove(p.url)
        newTab(p.url, select = true).title = p.title
    }

    private fun autoPark() {
        val days = prefs.autoParkDays
        if (days <= 0) return
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val old = tabs.filter { it !== active && !it.pinned && it.lastUsed < cutoff }
        if (old.isEmpty()) return
        old.forEach { closeTab(it, park = true) }
        Toast.makeText(this, "Moved ${old.size} old tab${if (old.size == 1) "" else "s"} to Later", Toast.LENGTH_SHORT).show()
    }

    // ---- persistence
    private val tabsFile get() = File(filesDir, "tabs.json")
    private val saveRunnable = Runnable { saveTabs() }
    private var saveDue = 0L
    /** [later]: just a new scroll spot, which can wait. Leaving the app always saves at once. */
    private fun saveTabsSoon(later: Boolean = false) {
        val now = android.os.SystemClock.uptimeMillis()
        val at = now + if (later) 8000 else 1200
        if (saveDue > now && saveDue <= at && later) return   // one is already on its way
        main.removeCallbacks(saveRunnable); saveDue = at; main.postAtTime(saveRunnable, at)
    }

    /** What gets saved per tab, copied on the main thread (cheap) so the JSON can be built off it. */
    private class TabSnap(val u: String, val t: String, val ts: Long, val d: Boolean, val tab: Tab, val a: Boolean, val g: String?, val p: Boolean)

    private fun snap(list: List<Tab>, act: Tab?) = list.map { TabSnap(it.url, it.title, it.lastUsed, it.desktop && !it.private, it, it === act, it.group, it.pinned) }

    private fun tabsJson(list: List<TabSnap>): String {
        val a = JSONArray()
        list.forEach { x -> a.put(JSONObject().put("u", x.u).put("t", x.t).put("ts", x.ts).put("d", x.d).put("s", x.tab.stateJson ?: JSONObject.NULL).put("a", x.a).put("g", x.g ?: JSONObject.NULL).put("p", x.p)) }
        return a.toString()
    }

    // Gecko reports a new session state as you scroll, so this runs often: only the snapshot happens here,
    // the (large) JSON is built and written on the background thread, keeping scrolling smooth.
    private fun saveTabs() {
        val list = snap(normalTabs.filter { !it.private }, if (privacyMode) normalActive else active)
        val f = tabsFile
        Io.run { Io.writeNow(f, tabsJson(list)) }
        if (privacyMode) savePrivacyTabs()
    }

    // ---- Privacy mode: a locked, encrypted set of private tabs
    private val privacyFile get() = File(filesDir, "privacy.bin")

    private fun savePrivacyTabs() {
        val list = snap(privacyTabs.toList(), if (privacyMode) active else privacyActive)
        val f = privacyFile
        Io.run { Vault.write(f, tabsJson(list)) }
    }

    private fun loadPrivacyTabs() {
        privacyTabs.clear(); privacyActive = null
        Io.flush()   // let a save from leaving Privacy mode finish first
        val text = if (privacyFile.exists()) Vault.read(privacyFile) else null
        try {
            val a = JSONArray(text ?: return)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val t = Tab(o.optString("u"), o.optString("t"), o.optLong("ts"))
                t.private = true
                t.desktop = o.optBoolean("d")
                t.stateJson = if (o.isNull("s")) null else o.optString("s")
                t.group = if (o.isNull("g")) null else o.optString("g").ifBlank { null }; t.pinned = o.optBoolean("p")
                privacyTabs += t
                if (o.optBoolean("a")) privacyActive = t
            }
        } catch (_: Exception) { }
    }

    private fun togglePrivacy() { if (privacyMode) exitPrivacy(locked = false) else unlockPrivacy { enterPrivacy() } }

    private fun unlockPrivacy(onOk: () -> Unit) = askOwner("Privacy mode", "Unlock your private tabs", onOk = onOk)

    private fun enterPrivacy() {
        if (privacyMode || isDestroyed || isFinishing) return
        closeSheet(animate = false); closeGrid(null, animate = false)
        capture()
        exitSplit()
        clearTabTransitions()
        if (fullscreen) setFullscreen(false)
        normalActive = active
        gecko.releaseSession()
        loadPrivacyTabs()
        privacyMode = true; tabs = privacyTabs; active = null
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        applyHomeBackground()
        if (tabs.isEmpty()) newTab("", select = true) else select(privacyActive ?: tabs.maxByOrNull { it.lastUsed }!!)
        toast("🕶 Privacy mode · locks when you leave the app")
    }

    private fun exitPrivacy(locked: Boolean) {
        if (!privacyMode) return
        privacyActive = active
        savePrivacyTabs()
        if (sheet != null) closeSheet(animate = false)
        closeGrid(null, animate = false)
        exitSplit()
        clearTabTransitions()
        if (fullscreen) setFullscreen(false)
        gecko.releaseSession()
        // closing every private session also wipes Privacy mode's cookies
        val closing = privacyTabs.toList()
        privacyTabs.clear(); privacyActive = null; active = null
        closing.forEach { t -> closeSession(t); t.thumb = null }
        privatePayHints.clear()
        privacyMode = false; tabs = normalTabs
        Prompts.clearUploads(this)   // don't leave copies of files sent from Privacy mode lying around
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        homeBgA.setImageDrawable(null)
        if (homeShown) nextBackground(false) else applyHomeBackground()
        scheduleBg()
        val back = normalActive?.takeIf { it in tabs } ?: tabs.maxByOrNull { it.lastUsed }
        normalActive = null
        if (back != null) select(back) else newTab("", select = true)
        if (!locked) toast("Privacy mode locked")
    }

    private val tabTransitions = HashSet<View>()
    private var pageDialog: AlertDialog? = null

    private fun clearTabTransitions() {
        hideCover()
        tabTransitions.toList().forEach { removeTabTransition(it) }
        pageDialog?.dismiss(); pageDialog = null
    }

    private fun removeTabTransition(view: View) {
        tabTransitions.remove(view)
        root.removeView(view)
    }

    private fun showPageDialog(dialog: AlertDialog) {
        pageDialog?.dismiss()
        pageDialog = dialog
        dialog.setOnDismissListener { if (pageDialog === dialog) pageDialog = null }
        dialog.show()
    }

    private fun restoreTabs() {
        try {
            val a = JSONArray(tabsFile.readText())
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val t = Tab(o.optString("u"), o.optString("t"), o.optLong("ts"))
                t.desktop = o.optBoolean("d")
                t.stateJson = if (o.isNull("s")) null else o.optString("s")
                t.group = if (o.isNull("g")) null else o.optString("g").ifBlank { null }; t.pinned = o.optBoolean("p")
                tabs += t
                if (o.optBoolean("a")) active = t
            }
        } catch (_: Exception) { }
        // the page you left off on shows straight away, as a picture, while the engine starts
        active?.let { t -> thumbOf(t) }
    }

    // ============================================================ gecko delegates

    private fun attach(t: Tab, s: GeckoSession) {
        fun current() = t.session === s && t in tabs
        s.promptDelegate = prompts
        Autofill.attach(s)
        Extensions.attach(s)
        s.permissionDelegate = prompts
        s.selectionActionDelegate = Selecting(this, onSearch = { w -> newTab(prefs.searchUrl(w), select = true) },
            onTranslate = { w -> newTab("https://translate.google.com/?sl=auto&tl=${java.util.Locale.getDefault().language.ifBlank { "en" }}&op=translate&text=" + Uri.encode(w.take(4000)), select = true) })

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(session: GeckoSession, url: String?, perms: List<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
                if (t.session !== s) return
                if (t.failed != null && url != null && (url.startsWith("data:") || url == t.failed)) { t.url = t.failed!!; if (t === active) refreshBar(); return }
                if (url != null && url != "about:blank") { if (host(url) != host(t.url)) t.topColor = null; t.url = url }
                if (t !in tabs) return
                if (t === active) { refreshBar(); applySite() }
                if (url != null && t === active && payWords.containsMatchIn(url)) {
                    val h = host(url)
                    if (!paused(t) && (if (t.private) h !in privatePayHints else site(t, "payhint", h) != 1)) {
                        if (!t.private) setSite(t, "payhint", 1, h)
                        main.postDelayed({
                            if (t in tabs && t === active && host(t.url) == h && (!t.private || privatePayHints.add(h)))
                                toast("Paying here? If checkout fails, tap ⋯ › Pause here")
                        }, 1200)
                    }
                }
                if (url != null && url.startsWith("http")) {
                    // Pop-ups keep their opener's protection. Other tabs follow each site's settings.
                    val desktop = if (t.private && t.parentId < 0) privateDesktop(t) else t.desktop || site(t, "desk") == 1
                    val unprotected = if (t.parentId < 0) paused(t) else t.unprotected
                    if (desktop != t.desktop || unprotected != t.unprotected) main.post {
                        if (current() && t.url == url) {
                            t.desktop = desktop
                            restartSession(t, inPlace = true)
                        }
                    }
                }
                saveTabsSoon()
            }
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { if (t.session === s) t.canGoBack = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { if (t.session === s) t.canGoForward = canGoForward }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                if (t.session !== s || (t.private && !current())) return GeckoResult.deny()
                val scheme = Uri.parse(request.uri).scheme?.lowercase() ?: return GeckoResult.allow()
                // the buttons on Connectable's own "couldn't load" page; they do nothing anywhere else
                if (scheme == "connectable") {
                    if (t.failed != null) main.post { if (current()) { if (request.uri == ErrorPage.RETRY) retry(t) else { t.failed = null; if (t.canGoBack) s.goBack() else backToHome(t) } } }
                    return GeckoResult.deny()
                }
                // "Add to Firefox" on addons.mozilla.org (or any .xpi link): add it here instead of downloading it
                if ((scheme == "https" || scheme == "http") && Extensions.isXpi(request.uri)) {
                    main.post { if (current()) Extensions.installUrl(request.uri) }
                    return GeckoResult.deny()
                }
                if (scheme in setOf("http", "https", "about", "data", "blob", "file", "moz-extension", "resource", "javascript", "view-source"))
                    return GeckoResult.allow()
                if (!current()) return GeckoResult.deny()
                // a page can't throw you into another app on its own; ask unless you tapped something
                if (request.hasUserGesture) openExternal(request.uri) else main.post { if (current()) confirmExternal(request.uri) { current() } }
                return GeckoResult.deny()
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: org.mozilla.geckoview.WebRequestError): GeckoResult<String>? {
                val url = uri?.takeIf { it.startsWith("http", true) } ?: t.url.takeIf { it.isNotBlank() } ?: return null
                if (t.session !== s) return null
                val up = online()
                if (current()) {
                    t.failed = url; t.url = url; t.title = ""
                    t.failedOffline = !up || error.code == org.mozilla.geckoview.WebRequestError.ERROR_OFFLINE
                    t.reviving = false
                    if (t === active) {
                        refreshBar(); hideCover()
                        // there's a copy on the phone: offer it
                        Reader.saved(this@MainActivity).firstOrNull { sameUrl(it.url, url) }?.let { sv -> snack("You saved this page", "Read it" to { showReader(sv.url, sv.dir) }, 12_000) }
                    }
                }
                return GeckoResult.fromValue(ErrorPage.uri(ErrorPage.html(ErrorPage.words(error.code, error.category, host(url), up), url, Ui.theme)))
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                if (!current()) return null
                val nt = Tab(uri)
                nt.parentId = t.id
                nt.private = t.private
                nt.desktop = t.desktop
                nt.unprotected = t.unprotected   // checkout pop-ups follow the page that opened them
                nt.group = t.group               // and stay in its group
                tabs.add((tabs.indexOf(t) + 1).coerceIn(tabs.count { it.pinned }, tabs.size), nt)
                val ns = Gecko.newSession(t.desktop || (!t.private && prefs.desktopSites), t.private, !t.unprotected)
                nt.session = ns
                attach(nt, ns)
                main.post { if (nt.session === ns) select(nt) }
                return GeckoResult.fromValue(ns)
            }
        }

        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (t.session !== s) return
                t.title = title ?: ""   // the bar shows the site, not the title, so there's nothing to redraw
            }
            override fun onFirstComposite(session: GeckoSession) { if (coverFor === s && !t.reviving) main.postDelayed({ if (coverFor === s) liftCover() }, 60) }
            override fun onFirstContentfulPaint(session: GeckoSession) { t.reviving = false; if (coverFor === s) main.postDelayed({ if (coverFor === s) liftCover() }, 60) }
            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) { if (current() && t === active) setFullscreen(fullScreen) }
            override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: GeckoSession.ContentDelegate.ContextElement) {
                if (current()) showContextMenu(t, element)
            }
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                if (!current()) { runCatching { response.body?.close() }; return }
                val type = response.headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value
                if (Extensions.isXpi(response.uri, type)) { try { response.body?.close() } catch (_: Exception) { }; Extensions.installUrl(response.uri); return }
                Downloads.save(this@MainActivity, response, hidden = t.private)
            }
            override fun onCloseRequest(session: GeckoSession) { if (current()) closeTabOnScreen(t) }
            override fun onCrash(session: GeckoSession) { if (t.session === s) recover(t) }
            override fun onKill(session: GeckoSession) { if (t.session === s) recover(t) }
        }

        try {
            s.translationsSessionDelegate = object : org.mozilla.geckoview.TranslationsController.SessionTranslation.Delegate {
                override fun onTranslationStateChange(session: GeckoSession, state: org.mozilla.geckoview.TranslationsController.SessionTranslation.TranslationState?) {
                    state?.detectedLanguages?.docLangTag?.let { t.pageLang = it }
                }
            }
        } catch (_: Throwable) { }

        s.mediaSessionDelegate = object : org.mozilla.geckoview.MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, ms: org.mozilla.geckoview.MediaSession) { }
            override fun onPlay(session: GeckoSession, ms: org.mozilla.geckoview.MediaSession) {
                if (!current()) return
                askNotifyOnce()
                MediaService.play(this@MainActivity, s, ms, t)
            }
            override fun onPause(session: GeckoSession, ms: org.mozilla.geckoview.MediaSession) {
                MediaService.pause(this@MainActivity, ms)
            }
            override fun onStop(session: GeckoSession, ms: org.mozilla.geckoview.MediaSession) {
                MediaService.stop(this@MainActivity, ms)
            }
            override fun onDeactivated(session: GeckoSession, ms: org.mozilla.geckoview.MediaSession) {
                MediaService.stop(this@MainActivity, ms)
            }
        }

        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (t.session !== s) return
                if (t.failed != null && url.startsWith("http") && url != t.failed) { t.failed = null; t.failedOffline = false }
                if (t === active && !imeMoving) paintTop()
                t.blocked.clear(); t.translated = false; t.pageLang = null
                t.progress = 5; if (t === active) { refreshBar(); barScroll.reset(); if (!tucked) setMinimized(false) }
            }
            override fun onProgressChange(session: GeckoSession, p: Int) {
                if (t.session !== s) return
                t.progress = p; if (t === active) { refreshProgress(); showBuddy(p < 100) }
            }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (t.session !== s) return
                t.progress = 100
                if (t === active) { refreshBar(); main.postDelayed({ if (t === active && grid == null) capture() }, 900) }
                if (success && t.failed == null && t.url.startsWith("http") && !t.private) {
                    history.putFront(Page(t.url, t.title))
                    historySaveSoon()
                }
            }
            override fun onSecurityChange(session: GeckoSession, securityInfo: GeckoSession.ProgressDelegate.SecurityInformation) {
                t.secure = securityInfo.isSecure
                if (t === active) refreshBar()
            }
            override fun onSessionStateChange(session: GeckoSession, sessionState: GeckoSession.SessionState) {
                if (t.session !== s) return
                t.state = sessionState
                saveTabsSoon(later = true)
            }
        }

        s.contentBlockingDelegate = object : ContentBlocking.Delegate {
            override fun onContentBlocked(session: GeckoSession, event: ContentBlocking.BlockEvent) {
                if (event.antiTrackingCategory == 0) return
                t.blocked += host(event.uri)
            }
        }

        s.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                lastScrollAt = android.os.SystemClock.uptimeMillis()
                t.lastScrollY = scrollY
                if (t !== active) return
                val want = barScroll.on(scrollY) ?: return
                if (!tucked && !shrunkForTyping) setMinimized(want)
            }
        }
    }

    private var topNow = 0
    private var topAnim: android.animation.ValueAnimator? = null

    /** The strip behind the clock takes the page's own colour, so the page seems to run right to the top. */
    private fun paintTop() {
        val t = active
        val to = if (t == null || t.url.isBlank() || homeShown) Ui.theme.bg else t.topColor ?: Ui.theme.bg
        if (to == topNow) return
        val from = topNow; topNow = to
        topAnim?.cancel()
        topAnim = android.animation.ValueAnimator.ofArgb(from, to).apply {
            duration = 220; addUpdateListener { root.setBackgroundColor(it.animatedValue as Int) }; start()
        }
        // dark clock and icons over a light page
        val flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
        window.insetsController?.setSystemBarsAppearance(if (android.graphics.Color.luminance(to) > 0.45f) flags else 0, flags)
    }

    private val barScroll by lazy { BarMath.Scroll(hideAfter = dp(28), showAfter = dp(56), topZone = dp(8)) }

    private val historySave = Runnable { history.save() }
    private fun historySaveSoon() { main.removeCallbacks(historySave); main.postDelayed(historySave, 10_000) }

    private fun recover(t: Tab) {
        if (t !in tabs) {
            if (!t.private && t in normalTabs) closeSession(t)
            return
        }
        closeSession(t)
        main.post {
            if (t.session == null) {
                if (t === active) select(t) else if (t === splitTab) showSplitPane(t, 0)
            }
        }
    }

    private fun confirmExternal(uri: String, stillCurrent: () -> Boolean) {
        val what = Uri.parse(uri).scheme?.let { "a \"$it:\" link" } ?: "a link"
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Open in another app?")
            .setMessage("${host(currentUrl()).ifBlank { "This page" }} wants to open $what outside Connectable.")
            .setPositiveButton("Open") { _, _ -> if (stillCurrent()) openExternal(uri) }
            .setNegativeButton("Stay here", null).create()
        showPageDialog(dialog)
    }

    private fun openExternal(uri: String) {
        try {
            val i = if (uri.startsWith("intent:")) Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            i.addCategory(Intent.CATEGORY_BROWSABLE); i.component = null; i.selector = null
            startActivity(i)
        } catch (_: Exception) {
            // intent: links often carry a web fallback
            try {
                val fb = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url")
                if (fb != null && (Uri.parse(fb).scheme?.lowercase() ?: "") in setOf("http", "https")) load(fb)
            } catch (_: Exception) { }
        }
    }

    // ============================================================ back

    private fun handleBack() {
        val t = active
        when {
            fullscreen -> t?.session?.exitFullScreen()
            sheet != null && settingsParent != null -> settingsParent!!.invoke()
            sheet != null -> closeSheet()
            findBar.visibility == View.VISIBLE -> closeFind()
            grid != null && gridPick != null -> endPick()
            grid != null -> closeGrid(active)
            glanceShown -> showGlance(false)
            urlField.hasFocus() -> hideKeyboard()
            t?.canGoBack == true -> t.session?.goBack()
            t?.fromApp == true -> backToApp(t)
            t != null && t.parentId >= 0 && tabs.any { it.id == t.parentId } -> closeTabOnScreen(t)
            // nothing left to go back to on this page: go to the home screen instead of leaving the app
            t != null && t.url.isNotBlank() -> backToHome(t)
            else -> moveTaskToBack(true)
        }
    }

    private fun backToHome(t: Tab) {
        capture()
        closeSession(t)
        t.url = ""; t.title = ""; t.stateJson = null; t.canGoBack = false
        select(t)
    }

    // ============================================================ bookmarks

    private fun toggleBookmark() {
        val t = active ?: return
        if (t.url.isBlank()) return
        if (bookmarks.contains(t.url)) {
            bookmarks.remove(t.url)
            Toast.makeText(this, "Bookmark removed", Toast.LENGTH_SHORT).show()
        } else {
            val p = Page(t.url, t.title); bookmarks.addFront(p)
            snack("Bookmarked", "Folder" to { pickFolder(p) { snack("Moved") } })
            starBtn.animate().scaleX(1.4f).scaleY(1.4f).setDuration(120).withEndAction {
                starBtn.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(Ui.bounce).start()
            }.start()
        }
        refreshBar()
    }

    // ============================================================ sheets

    private fun showSheet(title: String, action: Pair<String, () -> Unit>? = null, animate: Boolean = true,
                          secondary: Pair<String, () -> Unit>? = null, accentAction: Boolean = false, body: View? = null, fill: (LinearLayout) -> Unit) {
        closeSheet(animate = false); dropSnack()
        if (urlField.hasFocus()) hideKeyboard()
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#80000000")); alpha = 0f
            isClickable = true; setOnClickListener { closeSheet() }
        }
        val panel = CappedColumn(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.glass(this@MainActivity, 28f, 0xFA)
            setPadding(dp(10), dp(14), dp(10), dp(10))
            isClickable = true
            elevation = dp(16).toFloat()
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(6), dp(8)) }
        head.addView(Ui.text(this, title, 18f, bold = true).apply { layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) })
        if (secondary != null) {
            head.addView(Ui.text(this, secondary.first, 14f, bold = true).apply {
                background = Ui.chip(this@MainActivity); setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) }
                setOnClickListener { secondary.second() }; Ui.squish(this)
            })
        }
        if (action != null) {
            head.addView(Ui.text(this, action.first, 14f, bold = true, color = if (accentAction) 0xFF2A2016.toInt() else Ui.TEXT).apply {
                if (accentAction) setShadowLayer(0f, 0f, 0f, 0)
                background = if (accentAction) Ui.chip(this@MainActivity, Ui.ACCENT) else Ui.chip(this@MainActivity); setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener { action.second() }; Ui.squish(this)
            })
        }
        panel.addView(head)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fill(list)
        // [body] scrolls by itself (long lists), with whatever [fill] adds fixed above it
        if (body != null) { panel.addView(list); panel.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        else panel.addView(ScrollView(this).apply { addView(list); isVerticalScrollBarEnabled = false; isFillViewport = false },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val w = minOf(rootW() - dp(16), dp(640))
        sheetPanel = panel
        scrim.addView(panel, FrameLayout.LayoutParams(w, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = navInset + dp(10)
        })
        fitSheet()
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        sheet = scrim
        if (animate) {
            scrim.animate().alpha(1f).setDuration(160).start()
            panel.translationY = dp(300).toFloat()
            panel.animate().translationY(0f).setDuration(380).setInterpolator(Ui.softBounce).withLayer().start()
        } else scrim.alpha = 1f
    }

    private var sheetPanel: CappedColumn? = null

    /** Keeps an open sheet above the keyboard, so search results in it aren't hidden. */
    private fun fitSheet() {
        val p = sheetPanel ?: return
        val lp = p.layoutParams as? FrameLayout.LayoutParams ?: return
        val under = maxOf(navInset, lastIme) + dp(10)
        val cap = (rootH() - statusInset - under - dp(30)).coerceAtLeast(dp(200))
        if (lp.bottomMargin == under && p.maxHeight == cap) return
        lp.bottomMargin = under; p.maxHeight = cap; p.requestLayout()
    }

    private var readerVoice: ReadAloud? = null

    private fun closeSheet(animate: Boolean = true) {
        settingsParent = null
        readerVoice?.close(); readerVoice = null
        studioRevert?.let { r -> studioRevert = null; r() }
        popupSession?.let { ps ->
            popupSession = null
            if (!privacyMode) main.postDelayed({ runCatching { ps.close() } }, 200)
            else runCatching { ps.close() }
        }
        val s = sheet ?: return
        sheet = null
        val panel = sheetPanel; sheetPanel = null
        if (lastIme > 0 && currentFocus != null && currentFocus !== urlField) hideKeyboard()
        if (!animate) { root.removeView(s); return }
        tabTransitions.add(s)
        panel?.animate()?.translationY(dp(90).toFloat())?.setDuration(170)?.setInterpolator(android.view.animation.AccelerateInterpolator())?.start()
        s.animate().alpha(0f).setDuration(160).withEndAction { removeTabTransition(s) }.start()
    }

    private fun section(list: LinearLayout, label: String) {
        list.addView(Ui.text(this, label, 12.5f, bold = true, color = Ui.LABEL).apply {
            letterSpacing = 0.25f; setPadding(dp(12), dp(14), dp(12), dp(4))
        })
    }

    private fun pageRow(icon: View?, title: String, sub: String, onClick: () -> Unit, onSwipe: (() -> Unit)?, onX: (() -> Unit)? = null, highlight: Boolean = false): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            val v = if (Ui.style.compact) 4 else 9
            setPadding(dp(10), dp(v), dp(6), dp(v))
            isClickable = true
            background = if (highlight) Ui.chip(this@MainActivity, Color.parseColor("#40F0C890"), 16f)
            else android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Color.parseColor("#33FFF1DC")), null, Ui.chip(this@MainActivity, Color.WHITE, 16f))
            setOnClickListener { onClick() }
        }
        if (icon != null) { r.addView(icon); (icon.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        col.addView(Ui.text(this, title, 16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (sub.isNotBlank()) col.addView(Ui.text(this, sub, 13f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        r.addView(col)
        if (onX != null) r.addView(Ui.text(this, "×", 20f).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { onX() }
        })
        if (onSwipe != null) r.setOnTouchListener(Swipe(r) { onSwipe() })
        return r
    }

    /** A page row whose contents can be swapped, for lists that reuse their rows. */
    private inner class PageCell {
        var page: Page? = null
        var onSwipe: (Page) -> Unit = {}
        val icon = Ui.siteBubble(this@MainActivity, "", 32)
        val title = Ui.text(this@MainActivity, "", 16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val sub = Ui.text(this@MainActivity, "", 13f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val view = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            val v = if (Ui.style.compact) 4 else 9
            setPadding(dp(10), dp(v), dp(10), dp(v))
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Color.parseColor("#33FFF1DC")), null, Ui.chip(this@MainActivity, Color.WHITE, 16f))
            (icon.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12)
            addView(icon)
            addView(LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(sub) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            isClickable = true
            setOnTouchListener(Swipe(this) { page?.let { onSwipe(it) } })
        }
        fun bind(p: Page, under: String) {
            view.animate().cancel(); view.translationX = 0f; view.alpha = 1f
            if (page?.site != p.site) {
                val fresh = Ui.siteBubble(this@MainActivity, p.url, 32)   // letter and colour for this site
                icon.text = fresh.text; icon.background = fresh.background
                SiteIcons.into(icon, p.site)
            }
            page = p; title.text = p.label; sub.text = under
        }
    }

    /**
     * Bookmarks, History and Later. Only the rows you can see exist, so thousands of pages open instantly
     * (they used to be built one by one before the sheet could appear), and there's a search box on top.
     */
    private fun showPages(title: String, list: PageList, empty: String, hint: String, under: (Page) -> String,
                          action: Pair<String, () -> Unit>? = null, onHold: ((Page) -> Unit)? = null, keep: ((Page) -> Boolean)? = null, chips: View? = null,
                          onOpen: (Page) -> Unit, onDelete: (Page) -> Unit) = showPages(title, { list.items }, empty, hint, under, action, onHold, keep, chips, onOpen, onDelete)

    private fun showPages(title: String, items: () -> List<Page>, empty: String, hint: String, under: (Page) -> String, action: Pair<String, () -> Unit>?,
                          onHold: ((Page) -> Unit)?, keep: ((Page) -> Boolean)?, chips: View?, onOpen: (Page) -> Unit, onDelete: (Page) -> Unit) {
        fun now() = items().let { if (keep == null) it.toList() else it.filter(keep) }
        val total = now().size
        var query = ""; var shown: List<Page> = now(); var turn = 0
        val note = Ui.text(this, "", 13f, color = Ui.SOFT).apply { setPadding(dp(12), dp(4), dp(12), dp(8)) }
        val adapter = object : android.widget.BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(i: Int) = shown[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val cell = old?.tag as? PageCell ?: PageCell().also { it.view.tag = it; it.onSwipe = { p -> pageDelete(p) } }
                val p = shown[i]
                cell.bind(p, under(p))
                cell.view.setOnClickListener { onOpen(p) }
                if (onHold != null) cell.view.setOnLongClickListener { onHold(p); true }
                return cell.view
            }
        }
        fun say() { note.text = if (shown.isNotEmpty()) hint else if (query.isNotBlank()) "Nothing matches \u201c${query.trim()}\u201d" else empty }
        fun refill() {
            val q = query; val all = now(); val my = ++turn
            Find.pool.execute { val hit = Find.all(all, q); main.post { if (my == turn) { shown = hit; adapter.notifyDataSetChanged(); say() } } }
        }
        val view = android.widget.ListView(this).apply {
            this.adapter = adapter; divider = null; selector = android.graphics.drawable.ColorDrawable(0); isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER; isFastScrollEnabled = shown.size > 200
        }
        val move = sheetAnimate; sheetAnimate = true
        showSheet(title, action, animate = move, body = view) { top ->
            chips?.let { top.addView(it) }
            if (total > 6) top.addView(EditText(this).apply {
                this.hint = "Search"; isSingleLine = true; textSize = 15f; setTextColor(Ui.TEXT); setHintTextColor(Ui.SOFT); typeface = Ui.typeface(false)
                background = Ui.chip(this@MainActivity, radiusDp = 23f); setPadding(dp(18), dp(12), dp(18), dp(12))
                imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(6), 0, dp(6), dp(6)) }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(e: Editable?) { query = e?.toString() ?: ""; refill() }
                })
            })
            if (total == 0) buddy(top)
            top.addView(note); say()
        }
        pageDelete = { p -> onDelete(p); shown = shown.filter { it !== p }; adapter.notifyDataSetChanged(); say() }
    }
    private var pageDelete: (Page) -> Unit = {}
    /** Off for one opening, when a list is only being redrawn. */
    private var sheetAnimate = true

    private fun showParked() = showPages("Later · ${parked.items.size}", parked,
        "Nothing in Later. Swipe a tab sideways in the tab view to save it here, or let unused tabs move here on their own.",
        "Tap to reopen · swipe to delete", { "${it.site} · ${ago(it.time)}" },
        onOpen = { p -> closeSheet(); closeGrid(null); unpark(p) }, onDelete = { parked.remove(it.url) })

    // ============================================================ tab grid (Safari-style zoom out)

    private var grid: FrameLayout? = null
    private val thumbDir by lazy { File(cacheDir, "thumbs").apply { mkdirs() } }
    private fun thumbFile(t: Tab) = File(thumbDir, "t${(t.url.hashCode().toLong() and 0xffffffffL)}.webp")

    /** Snapshot of the page on screen, used for the tab cards. */
    private var lastScrollAt = 0L

    private fun capture(wait: Long = 450, done: (() -> Unit)? = null) {
        if (done == null && android.os.SystemClock.uptimeMillis() - lastScrollAt < 700) {
            main.postDelayed({ if (grid == null) capture() }, 900); return
        }
        val t = active
        if (t == null || t.url.isBlank() || gecko.session == null || gecko.session !== t.session || homeShown) { done?.invoke(); return }
        var finished = false
        val finish = { if (!finished) { finished = true; done?.invoke() } }
        main.postDelayed({ finish() }, wait)
        try {
            gecko.capturePixels().accept({ bmp ->
                if (bmp != null && (!t.private || t in tabs)) {
                    val w = 420
                    val h = (bmp.height * w.toFloat() / bmp.width).toInt().coerceAtLeast(1)
                    val small = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
                    if (small !== bmp) bmp.recycle()   // full-screen captures are ~20 MB on the Fold
                    t.thumb = small; t.thumbAt = android.os.SystemClock.uptimeMillis()
                    if (!t.private) { val f = thumbFile(t); Io.run { f.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.WEBP_LOSSY, 70, it) } } }
                }
                main.post { finish() }
            }, { main.post { finish() } })
        } catch (_: Throwable) { finish() }
    }

    /** Reads tab thumbnails in the background, so the tab switcher doesn't pause to load them from disk first. */
    private fun warmThumbs() {
        val want = tabs.filter { it.thumb == null && it.url.isNotBlank() && !it.private }
            .sortedByDescending { it.lastUsed }.take(30).map { it to thumbFile(it) }
        if (want.isEmpty()) return
        Io.run {
            for ((t, f) in want) {
                if (!f.exists()) continue
                val b = try { android.graphics.BitmapFactory.decodeFile(f.path)?.also { it.prepareToDraw() } } catch (_: Throwable) { null } ?: continue
                main.post { if (t.thumb == null) t.thumb = b }
            }
        }
    }

    /** Shows a tab's picture on its card, reading it from disk in the background if it isn't in memory. */
    private fun thumbInto(img: android.widget.ImageView, t: Tab, missing: () -> Unit) {
        fun put(b: android.graphics.Bitmap) {
            img.setImageBitmap(b)
            val s = gridCardW.toFloat() / b.width
            img.imageMatrix = android.graphics.Matrix().apply { setScale(s, s) }   // top of the page, like Safari
        }
        t.thumb?.let { put(it); return }
        if (t.url.isBlank() || t.private) { missing(); return }
        val f = thumbFile(t)
        thumbPool.execute {
            val b = try { if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path)?.also { it.prepareToDraw() } else null } catch (_: Throwable) { null }
            main.post {
                if (b == null) { missing(); return@post }
                if (t.thumb == null) t.thumb = b
                put(b); img.alpha = 0f; img.animate().alpha(1f).setDuration(120).start()
            }
        }
    }
    private val thumbPool = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun thumbOf(t: Tab): android.graphics.Bitmap? {
        t.thumb?.let { return it }
        if (t.url.isBlank()) return null
        val f = thumbFile(t)
        if (!f.exists()) return null
        return try { android.graphics.BitmapFactory.decodeFile(f.path)?.also { t.thumb = it } } catch (_: Throwable) { null }
    }

    private fun showTabs() {
        if (grid != null) return
        dropSnack()
        closeSheet(animate = false)
        if (urlField.hasFocus()) hideKeyboard()
        // a picture from just now is good enough; otherwise take one, but don't keep you waiting for it
        val t = active
        if (t?.thumb != null && t.thumbAt > lastScrollAt && android.os.SystemClock.uptimeMillis() - t.thumbAt < 20_000) { openGrid(); capture(); return }
        capture(wait = 160) { openGrid() }
    }

    /** The tab grid's cards and scroller, so a rebuild can slide cards from where they were. */
    private val gridCards = HashMap<Long, View>()
    private var gridScroll: ScrollView? = null

    /** Which tabs the grid shows: null = all, "g:<name>" = one of your groups, "h:<site>" = one website. */
    private var gridFilter: String? = null
    private var gridQuery = ""
    private var gridRows: LinearLayout? = null
    private val gridFrames = HashMap<Long, View>()
    private var gridCardW = 0
    private var gridThumbH = 0
    private var gridCols = 2

    private fun gridShown(): List<Tab> {
        val f = gridFilter
        val q = gridQuery.trim().lowercase()
        return tabs.filter { t ->
            (f == null || (f.startsWith("g:") && t.group == f.substring(2)) || (f.startsWith("h:") && host(t.url) == f.substring(2))) &&
                (q.isEmpty() || t.title.lowercase().contains(q) || t.url.lowercase().contains(q))
        }
    }

    /** Rows waiting to be built, by row number. Only what's near the screen is built; the rest follows as you scroll. */
    private var gridLeft = HashMap<Int, () -> Unit>()
    private val gridRowH get() = gridThumbH + dp(28) + dp(12)

    /** Lays out a row for every few tabs the current chip and search allow. The cards themselves come from [buildRows]. */
    private fun fillGrid() {
        val box = gridRows ?: return
        box.removeAllViews(); gridCards.clear(); gridFrames.clear(); gridBits.clear(); gridLeft.clear()
        val shown = gridShown()
        if (shown.isEmpty()) {
            box.addView(Ui.text(this, if (gridQuery.isNotBlank()) "No tabs match \"${gridQuery.trim()}\"" else "No tabs here", 14f, color = Ui.SOFT).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(48), 0, 0)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            return
        }
        shown.chunked(gridCols).forEachIndexed { n, chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
            box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, gridRowH))
            gridLeft[n] = { chunk.forEachIndexed { i, t -> row.addView(gridCard(t, i)) } }
        }
        val at = shown.indexOf(active)
        if (at >= 0) gridLeft.remove(at / gridCols)?.invoke()   // the page you came from flies into this one
        buildRows()
    }

    /** Builds the rows on screen and just past it. */
    private fun buildRows() {
        if (gridLeft.isEmpty()) return
        val box = gridRows ?: return
        val sy = gridScroll?.scrollY ?: 0
        val h = rootH()
        val from = (sy - box.top - h / 2) / gridRowH; val to = (sy - box.top + h * 3 / 2) / gridRowH
        for (n in maxOf(0, from)..to) gridLeft.remove(n)?.invoke()
    }

    /** Builds what's left a row at a time between frames, so a fast fling doesn't find empty rows. */
    private val gridIdle = object : Runnable {
        override fun run() {
            if (grid == null || gridLeft.isEmpty()) return
            gridLeft.keys.minOrNull()?.let { gridLeft.remove(it)?.invoke() }
            main.postDelayed(this, 24)
        }
    }

    private fun gridCard(t: Tab, i: Int): View {
        val on = t === active
        val edge = dp(if (on) 3 else 1)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            layoutParams = LinearLayout.LayoutParams(gridCardW, WRAP_CONTENT).apply { if (i > 0) marginStart = dp(12) }
        }
        val frame = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(18).toFloat(); setColor(Ui.theme.glassA or (0xFF shl 24))
                setStroke(edge, if (on) Ui.ACCENT else Color.parseColor("#40FFFFFF"))
            }
            clipToOutline = true; setPadding(edge, edge, edge, edge)
        }
        val img = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.MATRIX; clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(16).toFloat()) }
            }
        }
        frame.addView(img, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        thumbInto(img, t) {
            val ph = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            ph.addView(Ui.siteBubble(this, t.url.ifBlank { "new" }, 56, fetch = !t.private))
            ph.addView(Ui.text(this, if (t.url.isBlank()) "Home" else host(t.url), 13f, color = Ui.SOFT).apply { setPadding(0, dp(8), 0, 0) })
            frame.addView(ph, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        // the round × is small, but the area you can tap around it isn't
        val close = FrameLayout(this).apply {
            contentDescription = "Close ${t.label}"; isClickable = true
            addView(Ui.text(this@MainActivity, "×", 18f, bold = true).apply {
                gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.parseColor("#B3000000")) }
            }, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            // switches off like an old TV, then the others slide over to fill the gap
            setOnClickListener { CloseFx.run(card) { closeTab(t); afterGridClose(); closedNote(false) } }
        }
        frame.addView(close, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.TOP or Gravity.END))
        val tick = Ui.text(this, "", 14f, bold = true, color = Ui.theme.bg).apply { gravity = Gravity.CENTER; setShadowLayer(0f, 0f, 0f, 0); visibility = View.GONE; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        frame.addView(tick, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(8), dp(8), 0) })
        card.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, gridThumbH))
        val label = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(6), dp(4), 0) }
        label.addView(Ui.siteBubble(this, t.url.ifBlank { "new" }, 20))
        label.addView(Ui.text(this, (if (t.pinned) "📌 " else "") + t.label, 13f, bold = on).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(7), 0, 0, 0) })
        card.addView(label, LinearLayout.LayoutParams(MATCH_PARENT, dp(28)))
        card.setOnClickListener { if (gridPick != null) togglePick(t) else closeGrid(t) }
        card.setOnLongClickListener { if (gridPick != null) togglePick(t) else startPick(t); true }
        val swipe = Swipe(card) {
            if (t in tabs) {
                val park = !t.private && t.url.isNotBlank()
                closeTab(t, park = park); afterGridClose(); closedNote(park)
            }
        }
        gridFrames[t.id] = frame
        gridCards[t.id] = card
        gridBits[t.id] = CardBits(frame, tick, close, swipe)
        paintCard(t, animate = false)
        return card
    }

    /** One pill in the chip row. */
    private fun gridChip(label: String, key: String?, onLong: (() -> Unit)? = null): View =
        Ui.text(this, label, 13f, bold = gridFilter == key, color = if (gridFilter == key) Ui.theme.bg else Ui.TEXT).apply {
            gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); minHeight = dp(36)
            setShadowLayer(0f, 0f, 0f, 0)
            background = if (gridFilter == key) Ui.chip(this@MainActivity, Ui.ACCENT, 18f) else Ui.chip(this@MainActivity, radiusDp = 18f)
            setOnClickListener { gridFilter = if (gridFilter == key) null else key; refreshGridChips(); fillGrid() }
            if (onLong != null) setOnLongClickListener { onLong(); true }
            Ui.squish(this)
        }

    private var gridChipRow: LinearLayout? = null

    /** Your groups first, then a chip for every website with 2 or more tabs open (busiest first). */
    private fun refreshGridChips() {
        val row = gridChipRow ?: return
        row.removeAllViews()
        fun add(v: View) = row.addView(v, LinearLayout.LayoutParams(WRAP_CONTENT, dp(36)).apply { marginEnd = dp(8) })
        add(gridChip("All ${tabs.size}", null))
        val twice = doubles()
        if (twice.isNotEmpty()) add(Ui.text(this, "⧉ Close ${twice.size} duplicate${if (twice.size == 1) "" else "s"}", 13f, bold = true, color = Ui.ACCENT).apply {
            gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); minHeight = dp(36); background = Ui.chip(this@MainActivity, radiusDp = 18f)
            contentDescription = "Close ${twice.size} tabs that are open twice"
            setOnClickListener { val n = closeMany(doubles(), park = false); afterGridClose(); closedNote(false, n) }; Ui.squish(this)
        })
        tabs.mapNotNull { it.group }.groupingBy { it }.eachCount().toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (g, n) ->
            add(gridChip("$g $n", "g:$g") { groupChipMenu(g) })
        }
        tabs.filter { it.url.isNotBlank() }.groupingBy { host(it.url) }.eachCount().filter { it.value >= 2 }
            .entries.sortedByDescending { it.value }.take(8).forEach { (h, n) -> add(gridChip("$h $n", "h:$h")) }
        // a filter whose tabs are all gone falls back to All
        val f = gridFilter
        if (f != null && tabs.none { (f.startsWith("g:") && it.group == f.substring(2)) || (f.startsWith("h:") && host(it.url) == f.substring(2)) }) {
            gridFilter = null; refreshGridChips()
        }
    }

    /** Puts tabs in one of your groups, or a new one. */
    private fun groupMenu(list: List<Tab>) {
        val groups = tabs.mapNotNull { it.group }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        fun put(name: String?) { list.forEach { it.group = name }; endPick(); groupsChanged() }
        val acts = ArrayList<Pair<String, () -> Unit>>()
        groups.filter { g -> list.any { it.group != g } }.forEach { g -> acts += g to { put(g) } }
        acts += "New group" to { askGroupName(null) { put(it) } }
        if (list.any { it.group != null }) acts += "Take out of ${list.mapNotNull { it.group }.distinct().singleOrNull() ?: "their groups"}" to { put(null) }
        glassMenu(if (list.size == 1) list[0].label else "${list.size} tabs", acts)
    }

    // ---- picking several tabs

    /** The tabs you've picked, or null when you're not picking. */
    private var gridPick: LinkedHashSet<Tab>? = null
    private var gridDock: LinearLayout? = null
    private var pickDock: LinearLayout? = null
    private var pickCount: TextView? = null
    private var pickPin: TextView? = null
    private class CardBits(val frame: FrameLayout, val tick: TextView, val close: View, val swipe: View.OnTouchListener)
    private val gridBits = HashMap<Long, CardBits>()

    private fun startPick(t: Tab) {
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        hideKeyboard()
        gridPick = linkedSetOf(t); paintPick(animate = true)
        swapDock(true)
    }

    private fun togglePick(t: Tab) {
        val p = gridPick ?: return
        if (!p.remove(t)) p.add(t)
        root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (p.isEmpty()) endPick() else paintPick(animate = true)
    }

    private fun endPick() {
        if (gridPick == null) return
        gridPick = null; paintPick(animate = true)
        swapDock(false)
    }

    /** The search bar at the bottom turns into the buttons for what you picked, and back. */
    private fun swapDock(picking: Boolean) {
        val inn = (if (picking) pickDock else gridDock) ?: return
        val out = (if (picking) gridDock else pickDock) ?: return
        inn.animate().cancel(); out.animate().cancel()
        inn.visibility = View.VISIBLE; inn.alpha = 0f; inn.translationY = dp(16).toFloat()
        inn.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(Ui.softBounce).withLayer().start()
        out.animate().alpha(0f).translationY(dp(10).toFloat()).setDuration(140).setInterpolator(android.view.animation.AccelerateInterpolator()).withLayer().withEndAction { out.visibility = View.GONE }.start()
    }

    private fun paintPick(animate: Boolean = false) {
        tabs.forEach { t -> paintCard(t, animate) }
        val p = gridPick ?: return
        pickCount?.text = "${p.size} picked"
        pickPin?.let { it.contentDescription = if (p.all { t -> t.pinned }) "Unpin" else "Pin"; it.alpha = if (p.all { t -> t.pinned }) 0.55f else 1f }
    }

    private fun paintCard(t: Tab, animate: Boolean) {
        val b = gridBits[t.id] ?: return; val card = gridCards[t.id] ?: return
        val picking = gridPick != null; val on = gridPick?.contains(t) == true
        b.close.visibility = if (picking || t.pinned) View.GONE else View.VISIBLE
        b.tick.visibility = if (picking) View.VISIBLE else View.GONE
        Icons.set(b.tick, if (on) "✓" else " ")
        b.tick.background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(if (on) Ui.ACCENT else Color.parseColor("#8C000000")); setStroke(dp(2), Color.WHITE) }
        val line = on || (!picking && t === active)
        (b.frame.background as? android.graphics.drawable.GradientDrawable)?.setStroke(dp(if (line) 3 else 1), if (line) Ui.ACCENT else Color.parseColor("#40FFFFFF"))
        card.setOnTouchListener(if (picking || t.pinned) null else b.swipe)
        val to = if (on) 0.94f else 1f
        if (animate) card.animate().scaleX(to).scaleY(to).setDuration(180).setInterpolator(Ui.softBounce).start() else { card.scaleX = to; card.scaleY = to }
    }

    private fun buildPickDock(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE; isClickable = true
            background = Ui.glass(this@MainActivity, 30f, 0xF8); setPadding(dp(8), 0, dp(8), 0); elevation = dp(11).toFloat()
        }
        fun b(icon: String, desc: String, act: (List<Tab>) -> Unit) = Ui.text(this, icon, 18f, bold = true).apply {
            gravity = Gravity.CENTER; contentDescription = desc; background = Ui.chip(this@MainActivity, radiusDp = 22f)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(6) }
            setOnClickListener { gridPick?.toList()?.filter { it in tabs }?.takeIf { it.isNotEmpty() }?.let(act) }; Ui.squish(this)
        }
        bar.addView(Ui.text(this, "×", 18f).apply { gravity = Gravity.CENTER; contentDescription = "Stop picking"; layoutParams = LinearLayout.LayoutParams(dp(40), dp(44)); setOnClickListener { endPick() }; Ui.squish(this) })
        // tap the count to pick everything showing
        bar.addView(Ui.text(this, "", 14f, bold = true).apply {
            pickCount = this; maxLines = 1; gravity = Gravity.CENTER_VERTICAL; contentDescription = "Pick all"
            setOnClickListener { gridPick?.let { p -> val all = gridShown(); if (p.containsAll(all)) { p.clear(); endPick() } else { p.addAll(all); paintPick(animate = true) } } }
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        bar.addView(b("📁", "Group") { groupMenu(it) })
        bar.addView(b("📌", "Pin") { l -> val on = !l.all { it.pinned }; setPinned(l, on); gridPick = null; swapDock(false); rebuildGrid(); toast(if (on) "Pinned to the front" else "Unpinned") }.also { pickPin = it })
        if (!privacyMode) bar.addView(b("⏸", "Move to Later") { closePicked(it, park = true) })
        bar.addView(b("✕", "Close") { closePicked(it, park = false) }.apply { background = Ui.chip(this@MainActivity, Ui.ACCENT, 22f); setTextColor(Ui.theme.bg); setShadowLayer(0f, 0f, 0f, 0); Icons.set(this, "✕"); contentDescription = "Close" })
        pickDock = bar
        return bar
    }

    private fun closePicked(list: List<Tab>, park: Boolean) {
        gridPick = null; swapDock(false)
        val n = closeMany(list, park); afterGridClose(); if (n > 0) closedNote(park, n)
    }

    /** Long-press a group chip: rename it or take it apart (its tabs stay open). */
    private fun groupChipMenu(g: String) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(g)
            .setItems(arrayOf("Rename", "Ungroup (tabs stay open)", "Close these tabs")) { _, w ->
                if (w == 2) { val n = closeMany(tabs.filter { it.group == g && !it.pinned }, park = false); afterGridClose(); if (n > 0) closedNote(false, n); return@setItems }
                if (w == 0) askGroupName(g) { name ->
                    tabs.forEach { if (it.group == g) it.group = name }
                    if (gridFilter == "g:$g") gridFilter = "g:$name"
                    groupsChanged()
                } else {
                    tabs.forEach { if (it.group == g) it.group = null }
                    if (gridFilter == "g:$g") gridFilter = null
                    groupsChanged()
                }
            }.show()
    }

    private fun askGroupName(current: String?, done: (String) -> Unit) {
        val field = android.widget.EditText(this).apply {
            setText(current ?: ""); hint = "Shopping, Work stuff…"; setSingleLine(); selectAll()
        }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field) }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (current == null) "New group" else "Rename group").setView(box)
            .setPositiveButton("Save") { _, _ -> field.text.toString().trim().take(24).takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton("Cancel", null).show()
        field.requestFocus()
    }

    private fun groupsChanged() { saveTabsSoon(); refreshGridChips(); fillGrid() }

    private var gridTitles: LinearLayout? = null

    /** "12 tabs", and a line about how many are from today and how many are gathering dust. */
    private fun fillGridTitle() {
        val box = gridTitles ?: return
        box.removeAllViews()
        box.addView(Ui.text(this, (if (privacyMode) "🕶 Privacy · " else "") + "${tabs.size} tab${if (tabs.size == 1) "" else "s"}", 26f, bold = true).apply {
            if (privacyMode) { isClickable = true; setOnClickListener { exitPrivacy(locked = false) } }
        })
        val dayStart = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val today = tabs.count { it.lastUsed >= dayStart }
        val stale = tabs.count { it.lastUsed < System.currentTimeMillis() - 7 * 86_400_000L }
        box.addView(Ui.text(this, if (privacyMode) "Tap the title to lock" else
            listOfNotNull("$today opened today", if (stale > 0) "$stale untouched for a week" else null).joinToString(" · "), 13f, color = Ui.SOFT).apply { setPadding(0, dp(3), 0, 0) })
    }

    private fun openGrid(zoomIn: Boolean = true) {
        if (grid != null) return
        gridCards.clear(); gridFrames.clear()
        val rootW = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val rootH = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val cols = when { rootW >= dp(840) -> 4; rootW >= dp(560) -> 3; else -> 2 }
        val gap = dp(12)
        val side = dp(16)
        val cardW = (rootW - side * 2 - gap * (cols - 1)) / cols
        val pageH = (rootH - statusInset).toFloat()
        val ratio = (pageH / rootW).coerceIn(1.0f, 1.25f)
        gridCols = cols; gridCardW = cardW; gridThumbH = (cardW * ratio).toInt()

        val overlay = FrameLayout(this).apply { setBackgroundColor(Ui.theme.bg); alpha = 0f; isClickable = true }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(side, statusInset + dp(14), side, navInset + dp(110)) }

        // header: count + a one-line summary, Done on the right
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        gridTitles = titles
        fillGridTitle()
        head.addView(titles, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(Ui.text(this, "Done", 14f, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0)
            background = Ui.glass(this@MainActivity, 22f, 0xF4)
            setOnClickListener { closeGrid(active) }; Ui.squish(this)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, dp(44)))
        col.addView(head)

        // chips: All, your groups, then busy websites (scrolls sideways)
        val chipScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipScroll.addView(chipRow)
        gridChipRow = chipRow
        col.addView(chipScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14); bottomMargin = dp(16) })
        refreshGridChips()

        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(rows)
        gridRows = rows
        val cardViews = gridFrames

        val scroll = ScrollView(this).apply {
            addView(col); isVerticalScrollBarEnabled = false
            setOnScrollChangeListener { _, _, _, _, _ -> buildRows() }
        }
        overlay.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        gridScroll = scroll
        fillGrid()
        main.removeCallbacks(gridIdle); main.postDelayed(gridIdle, 700)

        // bottom dock at thumb height: search tabs · Later · New
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.glass(this@MainActivity, 30f, 0xF4); setPadding(dp(16), 0, dp(8), 0); elevation = dp(10).toFloat()
        }
        bar.addView(Ui.text(this, "⌕", 17f, color = Ui.SOFT))
        val search = android.widget.EditText(this).apply {
            hint = "Search ${tabs.size} tab${if (tabs.size == 1) "" else "s"}"; setHintTextColor(Ui.SOFT); setTextColor(Ui.TEXT)
            textSize = 15f; background = null; setSingleLine(); setPadding(dp(10), 0, dp(6), 0)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setText(gridQuery); setSelection(gridQuery.length)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { gridQuery = s?.toString() ?: ""; gridScroll?.scrollTo(0, 0); fillGrid() }
            })
        }
        bar.addView(search, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        bar.addView(Ui.text(this, "⏸ ${parked.items.size}", 14f, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0); contentDescription = "Later, ${parked.items.size} tabs"
            background = Ui.chip(this@MainActivity, radiusDp = 22f)
            setOnClickListener { showParked() }; Ui.squish(this)
            gridLater = this
        }, LinearLayout.LayoutParams(WRAP_CONTENT, dp(44)).apply { marginEnd = dp(8) })
        bar.addView(Ui.text(this, "＋", 20f, bold = true, color = Ui.theme.bg).apply {
            gravity = Gravity.CENTER; contentDescription = "New tab"; setShadowLayer(0f, 0f, 0f, 0)
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Ui.ACCENT) }
            setOnClickListener { closeGrid(null); newTab("", select = true) }; Ui.squish(this)
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        gridPick = null; gridDock = bar
        listOf(bar, buildPickDock()).forEach { overlay.addView(it, FrameLayout.LayoutParams(minOf(rootW - dp(32), dp(620)), dp(60), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = navInset + dp(12)
        }) }

        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        grid = overlay
        if (!zoomIn) { overlay.alpha = 1f; return }

        // scroll so the current tab is in view, then zoom out from the page into its card
        overlay.post {
            if (grid !== overlay) return@post
            val target = active?.let { cardViews[it.id] }
            if (target != null) {
                val loc = IntArray(2); target.getLocationInWindow(loc)
                val oloc = IntArray(2); overlay.getLocationInWindow(oloc)
                val y = loc[1] - oloc[1]
                if (y + target.height > rootH - navInset - dp(90)) scroll.scrollTo(0, y - rootH / 3)
            }
            overlay.post { if (grid === overlay) zoom(overlay, target, active?.let { thumbOf(it) }, out = true, end = null) }
        }
    }

    /** Flies a snapshot between full-screen and its card. */
    private fun zoom(overlay: FrameLayout, card: View?, bmp: android.graphics.Bitmap?, out: Boolean, end: (() -> Unit)?) {
        if (card == null || bmp == null || card.width == 0) {
            overlay.animate().alpha(if (out) 1f else 0f).setDuration(200).withEndAction { end?.invoke() }.start()
            return
        }
        val rootW = root.width.toFloat()
        val fullH = (root.height - statusInset).toFloat()
        val loc = IntArray(2); card.getLocationInWindow(loc)
        val rloc = IntArray(2); root.getLocationInWindow(rloc)
        val cx = (loc[0] - rloc[0]).toFloat(); val cy = (loc[1] - rloc[1]).toFloat()
        val sx = card.width / rootW
        // visible height of the flying snapshot; animated with a clip, so no layout pass runs per frame
        var clipH = fullH
        val clip = android.graphics.Rect()
        val fly = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.MATRIX
            setImageBitmap(bmp)
            imageMatrix = android.graphics.Matrix().apply { val s = rootW / bmp.width; setScale(s, s) }
            pivotX = 0f; pivotY = 0f
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, clipH.toInt(), dp(16) / sx) }
            }
            elevation = dp(20).toFloat()
        }
        val cardHInFull = card.height / sx
        root.addView(fly, FrameLayout.LayoutParams(rootW.toInt(), fullH.toInt()))
        tabTransitions.add(fly)
        fun setState(t: Float) { // t = 0 full screen, 1 = card
            val s = 1f + (sx - 1f) * t
            fly.scaleX = s; fly.scaleY = s
            fly.translationX = cx * t
            fly.translationY = statusInset + (cy - statusInset) * t
            clipH = fullH + (cardHInFull - fullH) * t
            clip.set(0, 0, rootW.toInt(), clipH.toInt())
            fly.clipBounds = clip
            fly.invalidateOutline()
        }
        setState(if (out) 0f else 1f)
        card.alpha = 0f
        val anim = android.animation.ValueAnimator.ofFloat(if (out) 0f else 1f, if (out) 1f else 0f).apply {
            duration = if (out) 360 else 320
            interpolator = if (out) android.view.animation.DecelerateInterpolator(1.6f) else android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { setState(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    removeTabTransition(fly); card.alpha = 1f; end?.invoke()
                }
            })
        }
        overlay.animate().alpha(if (out) 1f else 0f).setDuration(if (out) 260 else 300).start()
        anim.start()
    }

    /** Updates the open tab page after a tab closed or came back: same scroll spot, and cards glide to their new places. */
    private fun rebuildGrid() {
        if (grid == null) return
        val before = HashMap<Long, IntArray>()
        gridCards.forEach { (id, v) -> if (v.isAttachedToWindow) before[id] = IntArray(2).also { v.getLocationInWindow(it) } }
        fillGridTitle(); refreshGridChips(); fillGrid()
        gridLater?.let { Icons.set(it, "⏸ ${parked.items.size}") }
        main.removeCallbacks(gridIdle); main.postDelayed(gridIdle, 500)
        val sc = gridScroll ?: return
        sc.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                sc.viewTreeObserver.removeOnPreDrawListener(this)
                gridCards.forEach { (id, v) ->
                    val old = before[id] ?: return@forEach
                    val now = IntArray(2).also { v.getLocationInWindow(it) }
                    val dx = (old[0] - now[0]).toFloat(); val dy = (old[1] - now[1]).toFloat()
                    if (dx != 0f || dy != 0f) {
                        v.translationX = dx; v.translationY = dy
                        v.animate().translationX(0f).translationY(0f).setDuration(340)
                            .setInterpolator(android.view.animation.DecelerateInterpolator(1.8f)).start()
                    }
                }
                return true
            }
        })
    }
    private var gridLater: TextView? = null

    /** After closing a tab in the tab grid: if no pages are left, go straight home instead of showing one empty "New tab" card. */
    private fun afterGridClose() {
        if (tabs.any { it.url.isNotBlank() }) { rebuildGrid(); return }
        closeGrid(null)
        val home = active ?: tabs.firstOrNull()
        if (home != null) select(home) else newTab("", select = true)
    }

    /** Leaves the tab view, zooming into [t] (or just fading when null). */
    private fun closeGrid(t: Tab?, animate: Boolean = true) {
        if (t != null && t !in tabs) return
        val g = grid ?: return
        grid = null
        gridFilter = null; gridQuery = ""; gridRows = null; gridChipRow = null; gridTitles = null; gridLater = null; gridLeft.clear(); gridPick = null; gridDock = null; pickDock = null; pickCount = null; pickPin = null; gridBits.clear()
        main.removeCallbacks(gridIdle)
        if (!animate) { g.animate().cancel(); root.removeView(g); return }
        hideKeyboard()
        tabTransitions.add(g)
        if (t == null) { g.animate().alpha(0f).setDuration(180).withEndAction { removeTabTransition(g) }.start(); return }
        val card: View? = gridFrames[t.id]
        if (t !== active) select(t)
        zoom(g, card, thumbOf(t), out = false) { removeTabTransition(g) }
    }

    /** Which bookmark folder is showing: null = all of them, "" = the ones without a folder. */
    private var bookmarkFolder: String? = null

    private fun bookmarkFolders() = bookmarks.items.mapNotNull { it.folder.ifBlank { null } }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)

    private fun showBookmarks(animate: Boolean = true) {
        val folders = bookmarkFolders()
        if (bookmarkFolder != null && bookmarkFolder != "" && bookmarkFolder !in folders) bookmarkFolder = null
        val f = bookmarkFolder
        val loose = bookmarks.items.count { it.folder.isBlank() }
        val picks = if (folders.isEmpty()) null else chips(
            listOf("all" to "All ${bookmarks.items.size}") + folders.sortedBy { it != f }.map { n -> "f:$n" to "📁 $n ${bookmarks.items.count { it.folder == n }}" } + (if (loose > 0) listOf("none" to "No folder $loose") else emptyList()),
            when (f) { null -> "all"; "" -> "none"; else -> "f:$f" }) { id -> bookmarkFolder = when (id) { "all" -> null; "none" -> ""; else -> id.substring(2) }; showBookmarks(false) }
        sheetAnimate = animate
        showPages(if (f.isNullOrEmpty()) "Bookmarks" else f, bookmarks,
            if (f == null) "Tap the bookmark icon in the bar to save a page." else "Nothing in here.", "Swipe to delete · hold to rename or move", { p -> if (f == null && p.folder.isNotBlank()) "${p.site} · ${p.folder}" else p.site },
            action = if (f.isNullOrEmpty()) null else "✎ Folder" to { folderMenu(f) },
            onHold = { p -> bookmarkMenu(p) }, keep = { p -> f == null || p.folder == f }, chips = picks,
            onOpen = { p -> closeSheet(); load(p.url) }, onDelete = { bookmarks.remove(it.url); refreshBar() })
    }

    private fun bookmarkMenu(p: Page) {
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val acts = listOf<Pair<String, () -> Unit>>(
            "Open in new tab" to { closeSheet(); newTab(p.url, select = true); Unit },
            "Rename" to { askText("Rename bookmark", p.label, "Name", 200) { name -> bookmarks.swap(p, p.copy(title = name)); showBookmarks(false) } },
            (if (p.folder.isBlank()) "Put in a folder" else "Move to another folder") to { pickFolder(p) },
            "Copy link" to { copy(p.url) },
            "Delete" to { bookmarks.remove(p.url); refreshBar(); showBookmarks(false) })
        glassMenu(p.label.take(60), acts)
    }

    private fun pickFolder(p: Page, then: () -> Unit = { showBookmarks(false) }) {
        fun put(name: String) { bookmarks.items.firstOrNull { it.url == p.url }?.let { bookmarks.swap(it, it.copy(folder = name)) }; then() }
        val acts = ArrayList<Pair<String, () -> Unit>>()
        bookmarkFolders().filter { it != p.folder }.forEach { n -> acts += n to { put(n) } }
        acts += "New folder" to { askText("New folder", "", "Recipes, Work", 40) { put(it) } }
        if (p.folder.isNotBlank()) acts += "Take out of ${p.folder}" to { put("") }
        glassMenu("Which folder?", acts)
    }

    private fun folderMenu(f: String) = glassMenu(f, listOf(
        "Rename folder" to { askText("Rename folder", f, "Name", 40) { name -> refolder(f, name); bookmarkFolder = name; showBookmarks(false) } },
        "Remove folder, keep its bookmarks" to { refolder(f, ""); bookmarkFolder = null; showBookmarks(false) }))

    private fun refolder(from: String, to: String) { bookmarks.items.forEachIndexed { i, b -> if (b.folder == from) bookmarks.items[i] = b.copy(folder = to) }; bookmarks.save() }

    /** A short list of choices in Connectable's own glass, for anything you hold. */
    private fun glassMenu(title: String, acts: List<Pair<String, () -> Unit>>) {
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title)
            .setItems(acts.map { it.first }.toTypedArray()) { _, w -> acts[w].second() }.create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA)); d.show()
    }

    private fun askText(title: String, value: String, hint: String, max: Int, message: String? = null, done: (String) -> Unit) {
        val field = EditText(this).apply { setText(value); this.hint = hint; isSingleLine = true; selectAll() }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field) }
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title).setMessage(message).setView(box)
            .setPositiveButton("Save") { _, _ -> field.text.toString().trim().take(max).takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton("Cancel", null).create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA))
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show(); field.requestFocus()
    }

    private fun showHistory() = showPages("History", history, "Nothing yet.", "Swipe to delete", { "${it.site} · ${ago(it.time)}" },
        action = "Clear" to {
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Clear all history?")
                .setPositiveButton("Clear") { _, _ -> history.clear(); SiteIcons.wipe(); closeSheet(); refreshHome() }
                .setNegativeButton("Cancel", null).show()
            Unit
        },
        onOpen = { p -> closeSheet(); load(p.url) }, onDelete = { history.remove(it.url) })

    // ============================================================ side padding when unfolded (like Eggiku's reader padding)

    private lateinit var padHandle: View
    private lateinit var padLabel: TextView

    private var padNow = -1

    /** This site's own padding if it has one, otherwise your usual. */
    private fun sitePad(): Int = active?.let { site(it, "pad") }?.takeIf { it >= 0 } ?: prefs.unfoldedPad

    /** Puts back what this site remembers: side padding, text size, and paused protection. */
    private fun applySite() {
        applyPagePad()
        val t = active
        Gecko.pauseUblock(this, paused(t))
        val want = t?.let { site(it, "text") }?.takeIf { it > 0 } ?: prefs.textSize
        val f = want / 100f
        if (runtime.settings.fontSizeFactor != f) runtime.settings.fontSizeFactor = f
    }

    private fun applyPagePad(pct: Int = sitePad()) {
        if (!::padHandle.isInitialized) return
        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val on = w >= dp(560) && !fullscreen
        if (w < dp(560)) splitTab?.let { st -> main.post { if (splitTab === st) exitSplit() } }
        val split = splitTab != null && on
        val side = if (on && !split) w * pct / 100 else 0
        padNow = pct
        (gecko.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = side; rightMargin = if (split) w / 2 + dp(3) else side }
        if (::gecko2.isInitialized) {
            gecko2.visibility = if (split) View.VISIBLE else View.GONE
            splitBar.visibility = if (split && !(homeShown)) View.VISIBLE else View.GONE
            (splitBar.layoutParams as FrameLayout.LayoutParams).topMargin = statusInset + dp(6)
            (gecko2.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = w / 2 + dp(3); topMargin = statusInset }
            gecko2.requestLayout()
        }
        gecko.requestLayout()
        padHandle.visibility = if (on) View.VISIBLE else View.GONE
        (padHandle.layoutParams as FrameLayout.LayoutParams).bottomMargin = bottomInset
        padHandle.requestLayout()
    }

    // ============================================================ reader mode

    private fun showReader(t: Tab) = showReader(t.url, null)

    private fun showReader(url: String, saved: File?) {
        closeSheet(animate = false)
        val bg = Ui.theme.bg
        val page = FrameLayout(this).apply { setBackgroundColor(bg); isClickable = true; alpha = 0f }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), statusInset + dp(70), dp(22), bottomInset + dp(60))
        }
        val scroll = ScrollView(this).apply { addView(col); isVerticalScrollBarEnabled = false; clipToPadding = false }
        val maxW = dp(680)
        page.addView(scroll, FrameLayout.LayoutParams(if (root.width > maxW + dp(40)) maxW else MATCH_PARENT, MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        val loading = Ui.text(this, "Getting the article…", 15f, color = Ui.SOFT).apply { gravity = Gravity.CENTER }
        col.addView(loading, LinearLayout.LayoutParams(MATCH_PARENT, dp(200)))

        // top controls: close, smaller, bigger
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), statusInset + dp(8), dp(12), dp(8))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(bg, Color.TRANSPARENT))
        }
        fun btn(label: String, desc: String, act: () -> Unit) = Ui.text(this, label, 17f, bold = true).apply {
            gravity = Gravity.CENTER; contentDescription = desc; background = Ui.glass(this@MainActivity, 22f, 0xEC)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) }
            setOnClickListener { act() }; Ui.squish(this)
        }
        val texts = ArrayList<TextView>()
        fun resize(d: Int) {
            prefs.readerSize = (prefs.readerSize + d).coerceIn(14, 30)
            texts.forEach { tv -> tv.textSize = prefs.readerSize * ((tv.tag as? Float) ?: 1f) }
        }
        top.addView(btn("✕", "Close reader") { closeSheet() })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        // reading out loud: play or pause, and how fast
        val spoken = ArrayList<TextView>()
        fun light(i: Int) { spoken.forEachIndexed { k, v -> v.background = if (k == i) Ui.chip(this, (Ui.ACCENT and 0xFFFFFF) or 0x2E000000, 12f) else null } }
        val speed = btn("1×", "Reading speed") { }.apply { visibility = View.GONE }
        val listen = btn("🔊", "Read out loud") { }.apply { visibility = View.GONE }
        fun rateText() = (if (prefs.voiceRate % 1f == 0f) prefs.voiceRate.toInt().toString() else prefs.voiceRate.toString()) + "×"
        speed.setOnClickListener {
            val all = listOf(0.8f, 1f, 1.25f, 1.5f, 2f); prefs.voiceRate = all[(all.indexOf(prefs.voiceRate) + 1) % all.size]
            speed.text = rateText(); readerVoice?.rate = prefs.voiceRate
        }
        listen.setOnClickListener {
            val v = readerVoice
            if (v != null && v.playing) { v.pause(); return@setOnClickListener }
            Icons.set(listen, "‖"); listen.contentDescription = "Pause"; speed.text = rateText(); speed.visibility = View.VISIBLE
            if (v != null) { v.play(); return@setOnClickListener }
            readerVoice = ReadAloud(this, spoken.map { it.text.toString().removePrefix("•  ") }, prefs.voiceRate, onPart = { i ->
                light(i)
                val at = spoken.getOrNull(i) ?: return@ReadAloud
                val y = at.top - scroll.height / 3
                if (at.top < scroll.scrollY + dp(80) || at.bottom > scroll.scrollY + scroll.height - dp(80)) scroll.smoothScrollTo(0, y.coerceAtLeast(0))
            }, onStop = { done -> Icons.set(listen, "🔊"); listen.contentDescription = "Read out loud"; if (done) light(-1) }, onFail = { Icons.set(listen, "🔊"); toast("Your phone's reading voice isn't set up"); readerVoice?.close(); readerVoice = null })
            readerVoice!!.play(0)
        }
        top.addView(speed); top.addView(listen)
        top.addView(btn("A−", "Smaller text") { resize(-1) })
        top.addView(btn("A+", "Bigger text") { resize(1) })
        page.addView(top, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        root.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        sheet = page
        page.animate().alpha(1f).setDuration(180).withLayer().start()

        Thread {
            val art = try { if (saved != null) Reader.readSaved(saved) else Reader.load(url) } catch (_: Throwable) { null }
            main.post {
                if (sheet !== page) return@post
                col.removeView(loading)
                if (art == null) {
                    col.addView(Mascot(this, "wave"), LinearLayout.LayoutParams(dp(96), dp(116)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(12) })
                    col.addView(Ui.text(this, "Reader mode couldn't find an article on this page.\n\nIt works best on news stories, blogs and recipes. Pages behind a sign-in may not open here.", 16f, color = Ui.SOFT).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.25f) })
                    return@post
                }
                val size = prefs.readerSize.toFloat()
                fun add(v: TextView, scale: Float, topGap: Int) {
                    v.tag = scale; v.textSize = size * scale; texts += v; spoken += v
                    v.setTextIsSelectable(true)
                    col.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = topGap })
                }
                col.addView(Ui.text(this, art.site.uppercase() + "  ·  ${art.minutes} MIN READ", 12f, bold = true, color = Ui.LABEL).apply { letterSpacing = 0.18f })
                add(Ui.text(this, art.title, 1f, bold = true).apply { setLineSpacing(0f, 1.12f); setShadowLayer(0f, 0f, 0f, 0) }, 1.55f, dp(10))
                col.addView(View(this).apply { setBackgroundColor(Ui.theme.accent) }, LinearLayout.LayoutParams(dp(48), dp(3)).apply { topMargin = dp(18); bottomMargin = dp(6) })
                art.blocks.forEach { b ->
                    when (b) {
                        is Reader.Block.Heading -> add(Ui.text(this, b.text, 1f, bold = true).apply { setShadowLayer(0f, 0f, 0f, 0) }, 1.2f, dp(24))
                        is Reader.Block.Para -> add(Ui.text(this, b.text, 1f).apply { setLineSpacing(0f, 1.45f); setShadowLayer(0f, 0f, 0f, 0) }, 1f, dp(14))
                        is Reader.Block.Bullet -> add(Ui.text(this, "•  " + b.text, 1f).apply { setLineSpacing(0f, 1.4f); setShadowLayer(0f, 0f, 0f, 0); setPadding(dp(8), 0, 0, 0) }, 1f, dp(8))
                        is Reader.Block.Quote -> add(Ui.text(this, b.text, 1f, color = Ui.SOFT).apply {
                            setLineSpacing(0f, 1.4f); setShadowLayer(0f, 0f, 0f, 0); setTypeface(typeface, android.graphics.Typeface.ITALIC); setPadding(dp(18), dp(4), 0, dp(4))
                        }, 1f, dp(16))
                        is Reader.Block.Image -> {
                            val iv = android.widget.ImageView(this).apply { adjustViewBounds = true; scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; clipToOutline = true
                                outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat()) } } }
                            col.addView(iv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(18) })
                            Thread {
                                val bmp = try {
                                    (if (b.src.startsWith("file:")) File(java.net.URI(b.src)).inputStream() else java.net.URL(b.src).openStream()).use { ins ->
                                        val bytes = ins.readBytes()
                                        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                                        var sample = 1; while (o.outWidth / sample > 1400) sample *= 2
                                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                                    }
                                } catch (_: Throwable) { null }
                                main.post { if (bmp != null) iv.setImageBitmap(bmp) else col.removeView(iv) }
                            }.start()
                        }
                    }
                }
                listen.visibility = View.VISIBLE
                col.addView(Ui.text(this, "Open the full page ›", 14f, bold = true, color = Ui.ACCENT).apply {
                    setPadding(0, dp(30), 0, dp(10))
                    setOnClickListener { closeSheet(); if (saved != null) load(url) }
                })
            }
        }.start()
    }

    // ============================================================ translate

    private fun translatePage(t: Tab) {
        closeSheet()
        val to = java.util.Locale.getDefault().language.ifBlank { "en" }
        val st = try { t.session?.sessionTranslation } catch (_: Throwable) { null }
        if (t.translated) {
            st?.restoreOriginalPage(); t.translated = false; toast("Showing the original"); return
        }
        val from = t.pageLang?.substringBefore('-')
        when {
            from == to -> toast("This page is already in ${java.util.Locale(to).displayLanguage}")
            st != null && from != null -> {
                toast("Translating from ${java.util.Locale(from).displayLanguage}… (the first time downloads that language to your phone)")
                st.translate(from, to, null).accept({ main.post { t.translated = true; toast("Translated · tap Translate again for the original") } },
                    { main.post { googleTranslate(t, to) } })
            }
            else -> googleTranslate(t, to)
        }
    }

    /** Backup when the page language can't be detected: Google's free translate proxy. */
    private fun googleTranslate(t: Tab, to: String) {
        toast("Opening a translated copy")
        load("https://translate.google.com/translate?sl=auto&tl=$to&u=" + Uri.encode(t.url))
    }

    // ============================================================ split view (unfolded)

    private lateinit var gecko2: GeckoView
    private lateinit var splitBar: LinearLayout
    private var splitTab: Tab? = null

    private fun pickSplit() {
        val cur = active ?: return
        val others = tabs.filter { it !== cur && it.url.isNotBlank() && it.private == cur.private }.sortedByDescending { it.lastUsed }
        if (others.isEmpty()) { closeSheet(); toast("Open another tab first, then pick it for the other side"); return }
        showSheet("Put next to this page") { list ->
            others.take(20).forEach { o ->
                list.addView(pageRow(Ui.siteBubble(this, o.url, 32), o.label, host(o.url), onClick = { closeSheet(); enterSplit(o) }, onSwipe = null))
            }
        }
    }

    private fun enterSplit(o: Tab) {
        if (o !in tabs || o === active) return
        splitTab = o
        o.lastUsed = System.currentTimeMillis()
        applyPagePad()
        showSplitPane(o, 0)
    }

    private fun showSplitPane(st: Tab, tries: Int) {
        if (st !== splitTab || st === active) return
        val s = ensureSession(st) ?: return
        if (!s.isOpen || gecko.session === s) { if (tries < 40) main.postDelayed({ showSplitPane(st, tries + 1) }, 50); return }
        if (gecko2.session !== s) {
            gecko2.releaseSession()
            gecko2.coverUntilFirstPaint(Ui.theme.bg)
            gecko2.setSession(s)
        }
        applyPagePad()
    }

    private fun exitSplit() {
        if (!::gecko2.isInitialized) return
        if (splitTab == null && gecko2.session == null) return
        splitTab = null
        gecko2.releaseSession()
        applyPagePad()
        trimSessions()
    }

    // ============================================================ mascot

    private lateinit var loadBuddy: Mascot

    /** The cable buddy walks in at the bottom-left while a page loads. */
    private fun showBuddy(on: Boolean) {
        if (!::loadBuddy.isInitialized) return
        val want = on && !(homeShown) && !fullscreen && sheet == null
        val lp = loadBuddy.layoutParams as FrameLayout.LayoutParams
        lp.bottomMargin = clearOfBar(dp(70)); lp.leftMargin = dp(10)
        if (want && loadBuddy.visibility != View.VISIBLE) {
            loadBuddy.visibility = View.VISIBLE; loadBuddy.translationX = -dp(60).toFloat()
            loadBuddy.animate().alpha(1f).translationX(0f).setStartDelay(0).setDuration(320).setInterpolator(Ui.softBounce).start()
        } else if (!want && loadBuddy.visibility == View.VISIBLE && loadBuddy.alpha > 0.5f) {
            loadBuddy.animate().alpha(0f).translationX(-dp(60).toFloat()).setStartDelay(250).setDuration(260)
                .withEndAction { loadBuddy.visibility = View.GONE }.start()
        }
    }

    private fun buddy(list: LinearLayout, mood: String = "wave") {
        list.addView(Mascot(this, mood), LinearLayout.LayoutParams(dp(84), dp(100)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8) })
    }

    // ============================================================ tab reminders

    private fun showRemind(t: Tab) {
        val url = t.url; val title = t.title.ifBlank { host(url) }
        val now = java.time.ZonedDateTime.now()
        val opts = ArrayList<Pair<String, Long>>()
        opts += "In 1 hour" to now.plusHours(1).toInstant().toEpochMilli()
        opts += "In 3 hours" to now.plusHours(3).toInstant().toEpochMilli()
        if (now.hour < 19) opts += "Tonight · 8 PM" to now.withHour(20).withMinute(0).withSecond(0).toInstant().toEpochMilli()
        opts += "Tomorrow · 9 AM" to now.plusDays(1).withHour(9).withMinute(0).withSecond(0).toInstant().toEpochMilli()
        val sat = now.with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.SATURDAY)).withHour(10).withMinute(0).withSecond(0)
        opts += "This weekend · Sat 10 AM" to sat.toInstant().toEpochMilli()
        showSheet("Remind me about this") { list ->
            list.addView(Ui.text(this, title, 14f, color = Ui.SOFT).apply { setPadding(dp(12), 0, dp(12), dp(8)); maxLines = 2 })
            opts.forEach { (label, at) ->
                list.addView(pageRow(null, "⏰  $label", "", onClick = { setReminder(url, title, at, label) }, onSwipe = null))
            }
            list.addView(pageRow(null, "📅  Pick a day and time…", "", onClick = {
                android.app.DatePickerDialog(this, { _, y, m, d ->
                    android.app.TimePickerDialog(this, { _, hh, mm ->
                        val at = java.time.ZonedDateTime.of(y, m + 1, d, hh, mm, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                        setReminder(url, title, at, java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("EEE MMM d · h:mm a")))
                    }, 9, 0, false).show()
                }, now.year, now.monthValue - 1, now.dayOfMonth).show()
            }, onSwipe = null))
            val upcoming = Reminders.all(this)
            if (upcoming.isNotEmpty()) {
                section(list, "REMINDERS · SWIPE TO CANCEL")
                upcoming.forEach { r ->
                    list.addView(pageRow(Ui.siteBubble(this, r.url, 32), r.title.ifBlank { host(r.url) }, reminderTime(r),
                        onClick = { closeSheet(); load(r.url) }, onSwipe = { Reminders.cancel(this, r.id) }))
                }
            }
        }
    }

    private fun setReminder(url: String, title: String, at: Long, label: String) {
        if (at <= System.currentTimeMillis()) { toast("Pick a time that hasn't passed"); return }
        Reminders.add(this, url, title, at)
        closeSheet()
        reminderAfterPrompt = label
        prefs.askedNotify = false
        if (!askNotifyOnce()) { reminderAfterPrompt = null; reminderSaved(label) }
    }

    private fun reminderTime(r: Reminders.Reminder): String {
        val time = java.time.Instant.ofEpochMilli(r.at).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("EEE MMM d · h:mm a"))
        return if (r.missed) "Missed · $time" else time
    }

    private fun reminderSaved(label: String) {
        toast(if (Reminders.notificationsOn(this)) "⏰ Reminder set · $label" else "Reminder saved · notifications are off")
    }

    // ============================================================ saved for offline

    private fun saveOffline(t: Tab) {
        val url = t.url
        closeSheet()
        toast("Saving for offline…")
        Thread {
            val a = try { Reader.saveOffline(this, url) } catch (_: Throwable) { null }
            main.post { toast(if (a != null) "Saved · read it any time in the menu › Offline" else "Couldn't save this page for offline. It works best on articles.") }
        }.start()
    }

    private fun showOffline() {
        val items = Reader.saved(this)
        showSheet("Offline · ${items.size}") { list ->
            if (items.isEmpty()) buddy(list)
            if (items.isEmpty()) list.addView(Ui.text(this, "Nothing saved yet. On an article, tap ⋯ › Save offline and it'll open here even with no signal.", 13f, color = Ui.SOFT).apply { setPadding(dp(12), dp(8), dp(12), dp(8)) })
            else list.addView(Ui.text(this, "Tap to read · swipe to delete", 12f, color = Ui.SOFT).apply { setPadding(dp(12), 0, 0, dp(6)) })
            items.forEach { sv ->
                list.addView(pageRow(Ui.siteBubble(this, sv.url, 32), sv.title.ifBlank { host(sv.url) }, "${sv.site} · ${sv.minutes} min · saved ${ago(sv.time)}",
                    onClick = { showReader(sv.url, sv.dir) }, onSwipe = { sv.dir.deleteRecursively() }))
            }
        }
    }

    private var notifyPromptPending = false
    private var reminderAfterPrompt: String? = null

    private fun askNotifyOnce(): Boolean {
        if (notifyPromptPending) return true
        if (prefs.askedNotify || android.os.Build.VERSION.SDK_INT < 33) return false
        prefs.askedNotify = true
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return false
        notifyPromptPending = true
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
        return true
    }

    // ============================================================ downloads

    private var downloadList: LinearLayout? = null
    private val downloadBars = HashMap<Long, Pair<View, TextView>>()

    private fun showDownloads(animate: Boolean = true) {
        askNotifyOnce()
        showSheet("Downloads", animate = animate, action = "All files" to {
            try { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { toast("No files app found") }
        }, secondary = if (Downloads.items.any { it.state != Downloads.State.RUNNING }) "Clear list" to { Downloads.forgetAll(); showDownloads(false) } else null) { list ->
            downloadList = list; fillDownloads(list)
        }
    }

    private fun fillDownloads(list: LinearLayout) {
        list.removeAllViews(); downloadBars.clear()
        if (Downloads.items.isEmpty()) {
            buddy(list)
            list.addView(Ui.text(this, "Files you download show up here. They're saved in your phone's Downloads folder.", 13.5f, color = Ui.SOFT).apply { setPadding(dp(12), dp(8), dp(12), dp(12)) })
            return
        }
        list.addView(Ui.text(this, "Swipe to take one off this list. The file stays on your phone. Hold to share.", 12.5f, color = Ui.SOFT).apply { setPadding(dp(12), 0, dp(12), dp(6)) })
        Downloads.items.take(80).forEach { list.addView(downloadRow(it)) }
    }

    private fun downloadRow(d: Downloads.Item): View {
        val on = d.state == Downloads.State.RUNNING
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true; setPadding(dp(12), dp(10), dp(6), dp(10))
            background = Ui.chip(this@MainActivity, radiusDp = 20f)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(6), dp(4), dp(6), dp(4)) }
        }
        r.addView(Ui.text(this, when { d.type.startsWith("image/") -> "🖼"; d.type.endsWith("pdf") -> "⎙"; else -> "📄" }, 18f).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) } })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.text(this, d.name, 15f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE })
        val note = Ui.text(this, downloadNote(d), 12.5f, color = if (d.state == Downloads.State.FAILED) Color.parseColor("#F5A524") else Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0) }
        col.addView(note)
        if (on) {
            val fill = View(this).apply { background = Ui.chip(this@MainActivity, Ui.ACCENT, 3f); pivotX = 0f; scaleX = d.percent.coerceAtLeast(0) / 100f }
            col.addView(FrameLayout(this).apply { background = Ui.chip(this@MainActivity, Color.parseColor("#33FFFFFF"), 3f); addView(fill, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); visibility = if (d.size > 0) View.VISIBLE else View.GONE },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(5)).apply { topMargin = dp(8) })
            downloadBars[d.id] = fill to note
        }
        r.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val again = d.state == Downloads.State.FAILED && d.from.startsWith("http")
        r.addView(Ui.text(this, if (again) "⟳" else if (on) "×" else "›", 18f, bold = true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)); contentDescription = if (again) "Try again" else if (on) "Stop" else "Open"
            setOnClickListener { if (again) Downloads.again(this@MainActivity, d) else if (on) Downloads.stop(d) else openDownload(d) }
        })
        r.setOnClickListener { if (again) Downloads.again(this, d) else if (!on) openDownload(d) }
        r.setOnLongClickListener { if (d.uri != null) shareDownload(d); true }
        r.setOnTouchListener(Swipe(r) { Downloads.forget(d) })
        return r
    }

    private fun downloadNote(d: Downloads.Item) = when (d.state) {
        Downloads.State.RUNNING -> if (d.size > 0) "${Downloads.sizeText(d.got)} of ${Downloads.sizeText(d.size)} · ${d.percent}%" else if (d.got > 0) Downloads.sizeText(d.got) else "Starting"
        Downloads.State.FAILED -> if (d.from.startsWith("http")) "Didn't finish · tap to try again" else "Didn't finish"
        Downloads.State.DONE -> listOf(Downloads.sizeText(d.size), if (d.from.isBlank()) "" else host(d.from), ago(d.time)).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** One file got further along, or (null) the list itself changed. */
    private fun downloadsMoved(d: Downloads.Item?) {
        val list = downloadList?.takeIf { it.isAttachedToWindow } ?: return
        if (d == null) { fillDownloads(list); return }
        val (fill, note) = downloadBars[d.id] ?: return
        note.text = downloadNote(d)
        if (d.size > 0) fill.animate().scaleX(d.percent / 100f).setDuration(240).setInterpolator(android.view.animation.LinearInterpolator()).start()
    }

    private fun openDownload(d: Downloads.Item) {
        val i = Downloads.openIntent(d) ?: return
        val gone = try { contentResolver.openFileDescriptor(Uri.parse(d.uri), "r")?.close(); false } catch (_: Exception) { true }
        if (gone) { toast("That file isn't on your phone any more"); return }
        try { startActivity(i) } catch (_: Exception) { toast("No app on your phone opens this kind of file") }
    }

    private fun shareDownload(d: Downloads.Item) {
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(d.type).putExtra(Intent.EXTRA_STREAM, Uri.parse(d.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)) } catch (_: Exception) { }
    }

    // ============================================================ swipe down to refresh

    private lateinit var pullDot: TextView
    private lateinit var updateBtn: TextView
    private lateinit var switchCover: android.widget.ImageView
    private var pullArmed = false

    private fun showPull(p: Float) {
        if (pullDot.visibility != View.VISIBLE) {
            pullDot.background = Ui.glass(this, 23f, 0xF4)
            pullDot.animate().cancel()
            pullDot.visibility = View.VISIBLE; pullArmed = false
        }
        val start = statusInset - dp(52).toFloat()
        val q = p.coerceAtMost(1f)
        val extra = (p - 1f).coerceIn(0f, 1f) * dp(24)   // a little give past the line
        pullDot.translationY = start + q * dp(72) + extra
        pullDot.alpha = (p * 1.6f).coerceAtMost(1f)
        pullDot.rotation = p * 270f
        val armed = p >= 1f
        if (armed != pullArmed) {
            pullArmed = armed
            if (armed) root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            pullDot.setTextColor(if (armed) Ui.ACCENT else Ui.TEXT)
            pullDot.animate().scaleX(if (armed) 1.15f else 1f).scaleY(if (armed) 1.15f else 1f).setDuration(120).start()
        }
    }

    private fun endPull(go: Boolean) {
        val hide = {
            pullDot.animate().translationY(statusInset - dp(52).toFloat()).alpha(0f).scaleX(1f).scaleY(1f).setDuration(220)
                .withEndAction { pullDot.visibility = View.GONE }.start()
        }
        if (!go) { hide(); return }
        active?.session?.reload()
        pullDot.setTextColor(Ui.ACCENT)
        pullDot.animate().rotationBy(720f).setDuration(750).withEndAction { hide() }.start()
    }

    // ============================================================ menu styles (picked in Theme studio › Style)

    /** What ⋯ opens: the full panel, the thumb arc, or the corner pop-over. */
    private fun showMenu(animate: Boolean = true) {
        when (liveMenuStyle) {
            "arc" -> showArcMenu()
            "pop" -> showPopMenu(animate)
            else -> showFullMenu(animate)
        }
    }

    /** A dimmed, tap-to-close layer that counts as the open sheet (so back closes it). */
    private fun menuLayer(dim: String, animate: Boolean = true): FrameLayout {
        closeSheet(animate = false)
        if (urlField.hasFocus()) hideKeyboard()
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor(dim)); isClickable = true
            setOnClickListener { closeSheet() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        sheet = scrim
        if (animate) { scrim.alpha = 0f; scrim.animate().alpha(1f).setDuration(160).start() }
        return scrim
    }

    private fun arcActions(): List<Triple<String, String, () -> Unit>> {
        val t = active?.takeIf { it.url.isNotBlank() }
        return if (t != null) listOf(
            Triple("←", "Back") { closeSheet(); if (t.canGoBack) t.session?.goBack() else toast("Nothing to go back to"); Unit },
            Triple(if (bookmarks.contains(t.url)) "★" else "☆", "Bookmark") { closeSheet(); toggleBookmark(); Unit },
            Triple(if (paused(t)) "⛉" else "🛡", if (paused(t)) "Resume" else "Pause") { setTrusted(t, !paused(t)); Unit },
            Triple("⇪", "Share") { closeSheet(); share(t.url); Unit },
            Triple("⧉", "Tabs") { showTabs(); Unit },
            Triple("⋯", "More") { showPopMenu(); Unit },
        ) else listOf(
            Triple("＋", "New tab") { closeSheet(); newTab("", select = true); Unit },
            Triple("⧉", "Tabs") { showTabs(); Unit },
            Triple("☆", "Bookmarks") { showBookmarks(); Unit },
            Triple("↺", "History") { showHistory(); Unit },
            Triple("🕶", if (privacyMode) "Lock privacy" else "Privacy") { closeSheet(); togglePrivacy(); Unit },
            Triple("⋯", "More") { showPopMenu(); Unit },
        )
    }

    // hold the ⋯ (or the bubble), slide onto an action, let go
    private val arcOrbs = ArrayList<Pair<View, () -> Unit>>()
    private var arcDragging = false
    private var arcHover: View? = null

    private fun holdArc(): Boolean {
        if (liveMenuStyle != "arc") return false
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        showArcMenu()
        arcDragging = true; arcHover = null
        return true
    }

    private fun arcDrag(ev: android.view.MotionEvent) {
        val r = android.graphics.Rect()
        val hit = arcOrbs.firstOrNull { (v, _) -> v.getGlobalVisibleRect(r) && r.apply { inset(-dp(6), -dp(6)) }.contains(ev.rawX.toInt(), ev.rawY.toInt()) }
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_MOVE -> if (hit?.first !== arcHover) {
                arcHover?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start()
                arcHover = hit?.first
                arcHover?.let { it.animate().scaleX(1.18f).scaleY(1.18f).setDuration(120).start(); it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                arcDragging = false
                arcHover?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start(); arcHover = null
                // let go on an action: do it. Let go anywhere else: the arc stays open for taps.
                if (ev.actionMasked == android.view.MotionEvent.ACTION_UP && hit != null) {
                    hit.first.performHapticFeedback(HapticFeedbackConstants.CONFIRM); hit.second()
                }
            }
        }
    }

    /** B · Thumb arc: round glass buttons fan out around the bar at thumb height. */
    private fun showArcMenu() {
        val scrim = menuLayer("#A6000000")
        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val radius = minOf(dp(150), w / 2 - dp(46)).toFloat()
        // fans out from the bar: upwards when it's low on the screen, downwards when it's high
        val up = if (spot.low) 1f else -1f
        val reach = radius + dp(96)
        val cx = (spot.x * w).coerceIn(minOf(radius + dp(46), w / 2f), maxOf(w - radius - dp(46), w / 2f))
        val cy = (barTop() + dp(BAR_H) / 2f).let { if (spot.low) it.coerceAtLeast(statusInset + reach) else it.coerceAtMost(h - navInset - reach) }
        val orb = dp(60); val cell = dp(86)
        val acts = arcActions()
        arcOrbs.clear()
        acts.forEachIndexed { i, (icon, label, act) ->
            val ang = Math.toRadians(166.0 - i * (152.0 / (acts.size - 1)))
            val x = cx + radius * Math.cos(ang).toFloat()
            val y = cy - up * radius * Math.sin(ang).toFloat() - up * dp(18)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isClickable = true
                setOnClickListener { act() }
            }
            col.addView(Ui.text(this, icon, 22f, bold = true).apply {
                gravity = Gravity.CENTER; background = Ui.glass(this@MainActivity, 30f, 0xF4); elevation = dp(6).toFloat()
                layoutParams = LinearLayout.LayoutParams(orb, orb)
            })
            col.addView(Ui.text(this, label, 12f, bold = true).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(0, dp(5), 0, 0) })
            Ui.squish(col)
            arcOrbs += col to act
            scrim.addView(col, FrameLayout.LayoutParams(cell, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                leftMargin = (x - cell / 2f).toInt(); topMargin = (y - orb / 2f).toInt()
            })
            col.alpha = 0f; col.scaleX = 0.3f; col.scaleY = 0.3f
            col.translationX = cx - x; col.translationY = cy - y
            col.animate().alpha(1f).scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
                .setStartDelay(i * 25L).setDuration(340).setInterpolator(Ui.softBounce).start()
        }
        // search engine, right in the middle of the arc
        scrim.addView(Ui.text(this, prefs.engineName, 14f, bold = true).apply {
            gravity = Gravity.CENTER; background = Ui.selectedChip(this@MainActivity); setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener { toggleEngine(); text = prefs.engineName }
            Ui.squish(this)
            addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ -> v.translationX = cx - (r - l) / 2f }
        }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.LEFT).apply {
            topMargin = (if (spot.low) cy - radius * 0.62f else cy + radius * 0.62f - dp(40)).toInt()
        })
        scrim.addView(Ui.text(this, "Slide to an action and let go · or tap", 12f, color = Ui.SOFT).apply {
                addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ -> v.translationX = (cx - (r - l) / 2f).coerceIn(dp(8).toFloat(), maxOf(dp(8), w - (r - l) - dp(8)).toFloat()) }
            },
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.LEFT).apply { topMargin = (if (spot.low) cy - radius - dp(84) else cy + radius + dp(66)).toInt().coerceIn(statusInset, h - navInset - dp(30)) })
        // the bubble becomes a close button
        val close = Ui.text(this, "✕", 24f, bold = true, color = Color.BLACK).apply {
            gravity = Gravity.CENTER; background = Ui.chip(this@MainActivity, Ui.ACCENT, 36f); elevation = dp(10).toFloat()
            setOnClickListener { closeSheet() }
            Ui.squish(this)
        }
        scrim.addView(close, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.TOP or Gravity.START).apply {
            leftMargin = (cx - dp(36)).toInt(); topMargin = (cy - dp(36)).toInt()
        })
        close.rotation = -90f; close.animate().rotation(0f).setDuration(260).setInterpolator(Ui.softBounce).start()
    }

    /** C · Corner pop-over: the whole menu as one small glass card above the bar's ⋯, on the right. */
    private fun showPopMenu(animate: Boolean = true) {
        val scrim = menuLayer("#4D000000", animate)
        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val panel = CappedColumn(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.glass(this@MainActivity, 26f, 0xFA)
            setPadding(dp(8), dp(8), dp(8), dp(8)); isClickable = true
            elevation = dp(16).toFloat()
            maxHeight = (if (spot.low) barTop() - statusInset - dp(24) else h - navInset - barTop() - dp(BAR_H) - dp(24)).toInt().coerceAtLeast(dp(240))
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fillMenu(list, perRow = 4)
        panel.addView(ScrollView(this).apply { addView(list); isVerticalScrollBarEnabled = false },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val barEnd = BarMath.left(spot, barRoom(lastIme), barWidth()) + barWidth()
        scrim.addView(panel, FrameLayout.LayoutParams(minOf(w - dp(24), dp(340)), WRAP_CONTENT, (if (spot.low) Gravity.BOTTOM else Gravity.TOP) or Gravity.RIGHT).apply {
            if (spot.low) bottomMargin = (h - barTop()).toInt() + dp(8) else topMargin = barTop().toInt() + dp(BAR_H) + dp(8)
            rightMargin = (w - barEnd).toInt() + dp(8)
        })
        if (animate) {
            panel.alpha = 0f; panel.scaleX = 0.85f; panel.scaleY = 0.85f
            panel.post {
                panel.pivotX = panel.width.toFloat(); panel.pivotY = if (spot.low) panel.height.toFloat() else 0f
                panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(Ui.softBounce).withLayer().start()
            }
        }
    }

    // ============================================================ menu (one flat level: no sub-menus)

    private fun showFullMenu(animate: Boolean = true) {
        showSheet("Connectable", animate = animate) { list ->
            val wide = (root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) >= dp(560)
            fillMenu(list, perRow = if (wide) 6 else 4)
        }
    }

    private fun site(t: Tab, kind: String, h: String = host(t.url)): Int =
        (if (t.private) t.privateSiteChoices[kind to h] else null) ?: prefs.site(kind, h)

    private fun setSite(t: Tab, kind: String, value: Int, h: String = host(t.url)) {
        if (t !in tabs || h.isBlank()) return
        if (t.private) t.privateSiteChoices[kind to h] = value else prefs.setSite(kind, h, value)
    }

    private fun paused(t: Tab?) = t != null && site(t, "trust") == 1

    private fun privateDesktop(t: Tab) = site(t, "desk").let { it == 1 || (it < 0 && prefs.desktopSites) }

    /**
     * Everything the menu offers, on one level: nav icons on top, the protection switch,
     * then every action as a tile. No drop-downs, nothing nested; Settings is the only way deeper.
     */
    private fun fillMenu(list: LinearLayout, perRow: Int) {
        val t = active
        val page = t != null && t.url.isNotBlank()
        Updater.available(this)?.let { update ->
            list.addView(pageRow(null, "⬆  Install update", "Build ${update.build} is ready",
                onClick = { installUpdate(update) }, onSwipe = null, highlight = true))
        }

        // 1 · on a page: back, forward, reload, bookmark, share as icons. On the home screen there's
        // nothing page-specific, and New tab / Tabs / Bookmarks / History are already tiles below,
        // so this row is skipped (it used to repeat them).
        val navs = ArrayList<Pair<String, () -> Unit>>()
        if (page) {
            navs += "←" to { closeSheet(); if (t!!.canGoBack) t.session?.goBack() else toast("Nothing to go back to"); Unit }
            navs += "→" to { closeSheet(); if (t!!.canGoForward) t.session?.goForward() else toast("Nothing ahead"); Unit }
            navs += "⟳" to { closeSheet(); t!!.session?.reload(); Unit }
            navs += (if (bookmarks.contains(t!!.url)) "★" else "☆") to { closeSheet(); toggleBookmark(); Unit }
            navs += "⇪" to { closeSheet(); share(t.url); Unit }
        }
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        navs.forEach { (icon, act) ->
            nav.addView(Ui.text(this, icon, 20f, bold = true).apply {
                gravity = Gravity.CENTER; background = Ui.chip(this@MainActivity, radiusDp = 16f)
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                setOnClickListener { act() }; Ui.squish(this)
            })
        }
        if (navs.isNotEmpty()) list.addView(nav)

        // 2 · protection: one tap pauses it on this site (and it stays paused here until you turn it back on)
        if (page) list.addView(protectionSwitch(t!!))

        // 2b · your add-ons' buttons (with this tab's badges); tap one to open its popup
        addonStrip(t)?.let { list.addView(it) }

        // 3 · every action, as tiles
        val acts = ArrayList<Triple<String, String, () -> Unit>>()
        acts += Triple("＋", "New tab") { closeSheet(); newTab("", select = true); Unit }
        acts += Triple("⧉", "Tabs") { showTabs(); Unit }
        if (page) acts += Triple("✕", "Close tab") { closeSheet(animate = false); closeTabOnScreen(t!!) { closedNote(false) }; Unit }
        if (closed.isNotEmpty() && !privacyMode) acts += Triple("↺", "Reopen tab") { closeSheet(); reopenClosed(); Unit }
        if (page) {
            acts += Triple("⌕", "Find") { closeSheet(); startFind(); Unit }
            acts += Triple("▭", if (t!!.desktop) "Mobile" else "Desktop") { closeSheet(); toggleDesktop(t); Unit }
            acts += Triple("📖", "Reader") { showReader(t!!); Unit }
            acts += Triple("🌐", if (t!!.translated) "Original" else "Translate") { translatePage(t!!); Unit }
            acts += Triple("⏰", "Remind me") { showRemind(t!!); Unit }
            acts += Triple("📥", "Offline") { saveOffline(t!!); Unit }
            acts += Triple("⎘", "Copy link") { closeSheet(); copy(t!!.url); Unit }
            acts += Triple("⎙", "PDF") { closeSheet(); savePdf(t); Unit }
            acts += Triple("⌂", "Shortcut") { closeSheet(); addShortcut(t); Unit }
            if (root.width >= dp(560)) acts += Triple("◫", if (splitTab != null) "End split" else "Split") { if (splitTab != null) { closeSheet(); exitSplit() } else pickSplit() }
        }
        acts += Triple("☆", "Bookmarks") { showBookmarks(); Unit }
        acts += Triple("↺", "History") { showHistory(); Unit }
        acts += Triple("⇩", "Downloads") {
            showDownloads()
        }
        acts += Triple("📚", "Saved") { showOffline(); Unit }
        acts += Triple("✨", "Autofill") { showAutofill(); Unit }
        acts += Triple("🕶", if (privacyMode) "Lock" else "Privacy") { closeSheet(); togglePrivacy(); Unit }
        acts += Triple("🔥", "Fire") { closeSheet(); confirmFire(); Unit }
        acts += Triple("⚙", "Settings") { showSettings(); Unit }
        acts.chunked(perRow).forEach { chunk ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { (icon, label, act) ->
                val b = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    background = Ui.chip(this@MainActivity, radiusDp = 18f)
                    setPadding(0, dp(9), 0, dp(8)); isClickable = true
                    contentDescription = label
                    setOnClickListener { act() }
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                }
                b.addView(Ui.text(this, icon, 19f, bold = true).apply { gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
                b.addView(Ui.text(this, label, 11f, color = Ui.SOFT).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(2), dp(3), dp(2), 0) })
                Ui.squish(b)
                r.addView(b)
            }
            repeat(perRow - chunk.size) { r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
            list.addView(r)
        }
    }

    /** A big switch: tap anywhere on it to pause or resume protection on this site. */
    private fun protectionSwitch(t: Tab): View {
        val h = host(t.url)
        val off = paused(t)
        val n = t.blocked.size
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true
            background = if (off) Ui.chip(this@MainActivity, Color.parseColor("#33F5A524"), 18f) else Ui.selectedChip(this@MainActivity, 18f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(3), dp(6), dp(3), dp(6)) }
            contentDescription = if (off) "Protection paused on $h. Tap to turn it back on." else "Protection on. Tap to pause it on $h."
            setOnClickListener { setTrusted(t, !off) }
        }
        row.addView(Ui.text(this, if (off) "⛉" else "🛡", 22f))
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(8), 0); layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        txt.addView(Ui.text(this, if (off) "Paused on $h" else "Protection on", 14.5f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        txt.addView(Ui.text(this, when {
            off -> "Stays off here until you tap again"
            payWords.containsMatchIn(t.url) -> "Checkout acting up? Tap to pause here"
            n > 0 -> "$n tracker${if (n == 1) "" else "s"} blocked · tap to pause here"
            else -> "Tap to pause on this site"
        }, 12f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(1), 0, 0) })
        row.addView(txt)
        // the switch itself
        val track = FrameLayout(this).apply {
            background = Ui.chip(this@MainActivity, if (off) Color.parseColor("#40FFFFFF") else Ui.ACCENT, 14f)
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(28))
        }
        track.addView(View(this).apply { background = Ui.chip(this@MainActivity, Color.WHITE, 11f) },
            FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER_VERTICAL or (if (off) Gravity.START else Gravity.END)).apply { setMargins(dp(3), 0, dp(3), 0) })
        row.addView(track)
        Ui.squish(row)
        return row
    }

    // ============================================================ extensions (Firefox add-ons)

    /** The add-on popup showing in a sheet right now, if any. */
    private var popupSession: GeckoSession? = null
    /** Redraws the extensions page you're on when an add-on is added, removed or changes. */
    private var extRefresh: (() -> Unit)? = null
    private var extSheet: FrameLayout? = null

    private val extensionHost = object : Extensions.Host {
        override val privateBrowsing get() = privacyMode

        override fun confirmInstall(name: String, perms: List<String>, answer: (Boolean) -> Unit) {
            var done = false
            fun reply(ok: Boolean) { if (!done) { done = true; answer(ok) } }
            val msg = if (perms.isEmpty()) "It doesn't ask for any special access."
                else "It will be able to:\n\n" + perms.joinToString("\n") { "•  $it" }
            AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Add $name?")
                .setMessage(msg)
                .setPositiveButton("Add") { _, _ -> reply(true) }
                .setNegativeButton("Cancel") { _, _ -> reply(false) }
                .setOnDismissListener { reply(false) }
                .show()
        }

        override fun openTab(url: String, focus: Boolean, open: Boolean): GeckoSession? =
            if (started && !isDestroyed) extensionTab(url, focus, open) else null

        override fun showPopup(ext: WebExtension, session: GeckoSession, opener: GeckoSession?) {
            if (!started || isDestroyed || session.settings.usePrivateMode != privacyMode || (opener != null && tabs.none { it.session === opener })) {
                session.close(); return
            }
            showAddonPopup(ext, session)
        }

        override fun changed() {
            if (sheet != null && sheet === extSheet) extRefresh?.invoke()
        }

        override fun toast(s: String) = this@MainActivity.toast(s)
    }

    /** A new tab whose page the engine (an add-on) loads itself. */
    private fun extensionTab(url: String, focus: Boolean, open: Boolean = true): GeckoSession {
        val t = Tab(url)
        t.parentId = active?.id ?: -1
        t.private = privacyMode
        t.desktop = t.private && privateDesktop(t)
        tabs.add((active?.let { tabs.indexOf(it) + 1 } ?: tabs.size).coerceIn(0, tabs.size), t)
        val s = Gecko.newSession(t.desktop || (!t.private && prefs.desktopSites), t.private, true)
        t.session = s
        attach(t, s)
        if (open) s.open(runtime)
        if (focus) main.post { if (t in tabs && t.session === s) { closeSheet(); select(t) } }
        else { refreshTabCount(); saveTabsSoon() }
        return s
    }

    private fun addonIcon(e: WebExtension, sizeDp: Int, into: android.widget.ImageView) {
        into.setImageResource(R.drawable.sp_extension)
        try {
            e.metaData.icon?.getBitmap(dp(sizeDp))?.accept({ b -> if (b != null) main.post { into.setImageBitmap(b) } }, { })
        } catch (_: Throwable) { }
    }

    private fun actionIcon(b: Extensions.Button, sizeDp: Int, into: android.widget.ImageView) {
        addonIcon(b.ext, sizeDp, into)
        try {
            b.action.icon?.getBitmap(dp(sizeDp))?.accept({ bmp -> if (bmp != null) main.post { into.setImageBitmap(bmp) } }, { })
        } catch (_: Throwable) { }
    }

    /** One row of add-on buttons for the ⋯ menu. Nothing shows if you have no add-ons with buttons. */
    private fun addonStrip(t: Tab?): View? {
        val buttons = Extensions.buttons(t?.session)
        if (buttons.isEmpty()) return null
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(3), dp(2), dp(3), dp(4)) }
        buttons.forEach { b ->
            val chip = FrameLayout(this).apply {
                background = Ui.chip(this@MainActivity, radiusDp = 16f)
                contentDescription = b.title + (b.badge?.let { ", $it" } ?: "")
                layoutParams = LinearLayout.LayoutParams(dp(56), dp(48)).apply { marginEnd = dp(6) }
                setOnClickListener { closeSheet(); b.click() }
                setOnLongClickListener { toast(b.title); true }
            }
            chip.addView(android.widget.ImageView(this).apply { actionIcon(b, 24, this) },
                FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            b.badge?.let { badge ->
                chip.addView(Ui.text(this, badge.take(4), 9.5f, bold = true, color = b.action.badgeTextColor ?: Color.WHITE).apply {
                    setShadowLayer(0f, 0f, 0f, 0); gravity = Gravity.CENTER
                    setPadding(dp(4), 0, dp(4), 0); minWidth = dp(16)
                    background = Ui.chip(this@MainActivity, b.action.badgeBackgroundColor ?: Ui.ACCENT, 8f)
                }, FrameLayout.LayoutParams(WRAP_CONTENT, dp(16), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(3), dp(3), 0) })
            }
            Ui.squish(chip)
            row.addView(chip)
        }
        row.addView(Ui.text(this, "🧩", 18f, bold = true).apply {
            gravity = Gravity.CENTER; background = Ui.chip(this@MainActivity, radiusDp = 16f)
            contentDescription = "Manage extensions"
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { showExtensions() }; Ui.squish(this)
        })
        return android.widget.HorizontalScrollView(this).apply { addView(row); isHorizontalScrollBarEnabled = false }
    }

    /** An add-on's popup (like the one a toolbar button opens on a computer), in a sheet. */
    private fun showAddonPopup(e: WebExtension, s: GeckoSession) {
        val opts = Extensions.optionsUrl(e)
        val rootH = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val view = GeckoView(this)
        showSheet(e.metaData.name ?: "Add-on", action = opts?.let { "Settings" to { closeSheet(); newTab(it, select = true); Unit } }) { list ->
            list.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, (rootH * 0.6f).toInt().coerceAtMost(dp(560))).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        view.coverUntilFirstPaint(Ui.theme.bg)
        view.setSession(s)
        popupSession = s
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCloseRequest(session: GeckoSession) { if (popupSession === session) closeSheet() }
        }
        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? =
                if (popupSession === session) GeckoResult.fromValue(extensionTab(uri, true, open = false)) else null
        }
    }

    private fun extRow(e: WebExtension, sub: String, onClick: () -> Unit): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true
            background = Ui.chip(this@MainActivity, radiusDp = 20f)
            setPadding(dp(12), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(6), dp(4), dp(6), dp(4)) }
            setOnClickListener { onClick() }
        }
        val iconBox = FrameLayout(this).apply {
            background = Ui.chip(this@MainActivity, Color.parseColor("#26FFFFFF"), 13f)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        }
        iconBox.addView(android.widget.ImageView(this).apply { addonIcon(e, 28, this); alpha = if (e.metaData.enabled) 1f else 0.45f },
            FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        r.addView(iconBox)
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0); layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        txt.addView(Ui.text(this, e.metaData.name ?: e.id, 16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        txt.addView(Ui.text(this, sub, 12.5f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0) })
        r.addView(txt)
        r.addView(Ui.text(this, "›", 20f, color = Ui.SOFT))
        Ui.squish(r)
        return r
    }

    private fun managedNote(e: WebExtension): String = when (e.id) {
        "uBlock0@raymondhill.net" -> "Built in · on/off in Privacy & security"
        "addon@darkreader.org" -> "Built in · on when Dark mode is “Force every site dark”"
        else -> "Built in · on/off in Privacy & security (cookie pop-ups)"
    }

    /** Settings › Extensions: add Firefox add-ons and manage them. */
    private fun showExtensions(animate: Boolean = true) {
        showSheet("Extensions", action = "‹ Settings" to { showSettings(false) }, animate = animate) { list ->
            list.addView(chips(listOf("browse" to "⌕ Browse add-ons", "link" to "⎘ Add from link", "file" to "⇩ Add a file"), "") {
                when (it) {
                    "browse" -> { closeSheet(); newTab(Extensions.AMO, select = true) }
                    "link" -> askAddonLink()
                    else -> {
                        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        try { startActivityForResult(i, REQ_XPI) } catch (_: Exception) { toast("No file picker found") }
                    }
                }
            })
            val mine = Extensions.mine
            section(list, "YOURS")
            if (mine.isEmpty()) list.addView(Ui.text(this, "None yet. Tap Browse add-ons, find one, then tap “Add to Firefox”. It installs here.", 13f, color = Ui.SOFT)
                .apply { setPadding(dp(14), 0, dp(14), dp(8)) })
            mine.forEach { e ->
                val sub = listOfNotNull(if (e.metaData.enabled) "On" else "Off", e.metaData.version?.let { "v$it" },
                    if (e.metaData.allowedInPrivateBrowsing) "private tabs too" else null).joinToString(" · ")
                list.addView(extRow(e, sub) { showExtension(e.id) })
            }
            val built = Extensions.all.filter { Extensions.isManaged(it) && it.id != "filler@connectable.egg" }
            if (built.isNotEmpty()) {
                section(list, "BUILT IN")
                built.forEach { e -> list.addView(extRow(e, managedNote(e)) { showExtension(e.id) }) }
            }
            list.addView(Ui.text(this, "Add-ons made for Firefox for Android work best. Most others work too, but some may not.", 12f, color = Ui.SOFT)
                .apply { setPadding(dp(14), dp(10), dp(14), dp(6)) })
        }
        extSheet = sheet
        extRefresh = { showExtensions(false) }
        settingsParent = { showSettings(false) }
    }

    /** One add-on: on/off, private tabs, its settings, update, remove. */
    private fun showExtension(id: String, animate: Boolean = false) {
        val e = Extensions.all.firstOrNull { it.id == id } ?: run { showExtensions(false); return }
        val managed = Extensions.isManaged(e)
        val again = { showExtension(id) }
        showSheet(e.metaData.name ?: "Add-on", action = "‹ Extensions" to { showExtensions(false) }, animate = animate) { list ->
            val about = listOfNotNull(e.metaData.description?.takeIf { it.isNotBlank() },
                listOfNotNull(e.metaData.version?.let { "Version $it" }, e.metaData.creatorName?.let { "by $it" }).joinToString(" ").takeIf { it.isNotBlank() })
            about.forEach { list.addView(Ui.text(this, it, 13.5f, color = Ui.SOFT).apply { setPadding(dp(14), dp(2), dp(14), dp(6)) }) }
            if (managed) {
                list.addView(Ui.text(this, managedNote(e), 13f, bold = true).apply { setPadding(dp(14), dp(6), dp(14), dp(6)) })
            } else {
                section(list, "THIS ADD-ON")
                list.addView(chips(listOf("on" to "On", "off" to "Off"), if (e.metaData.enabled) "on" else "off") { Extensions.setEnabled(e, it == "on") })
                section(list, "IN PRIVATE TABS")
                list.addView(chips(listOf("yes" to "Allowed", "no" to "Not allowed"), if (e.metaData.allowedInPrivateBrowsing) "yes" else "no") { Extensions.setPrivate(e, it == "yes") })
            }
            section(list, "MORE")
            Extensions.defaultButton(e)?.let { b ->
                if (e.metaData.enabled) list.addView(settingsRow("🧩", Color.parseColor("#5B7FA0"), "Open", "Its pop-up, like tapping its button") { b.click() })
            }
            Extensions.optionsUrl(e)?.let { url ->
                list.addView(settingsRow("⚙", Color.parseColor("#5A6470"), "Its settings", "Opens in a new tab") { closeSheet(); newTab(url, select = true) })
            }
            if (!managed) {
                list.addView(settingsRow("⬆", Color.parseColor("#4F8A7E"), "Check for update", "Add-ons also update on their own") { Extensions.update(e) })
                list.addView(settingsRow("✕", Color.parseColor("#B04A5A"), "Remove", "Takes it and its data off Connectable") {
                    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Remove ${e.metaData.name}?")
                        .setPositiveButton("Remove") { _, _ -> Extensions.remove(e); showExtensions(false) }
                        .setNegativeButton("Cancel", null).show()
                })
            }
        }
        extSheet = sheet
        extRefresh = { again() }
        settingsParent = { showExtensions(false) }
    }

    private fun askAddonLink() {
        val clip = try { getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()?.trim() } catch (_: Exception) { null }
        val field = EditText(this).apply {
            hint = "addons.mozilla.org link or .xpi link"; isSingleLine = true
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            if (clip != null && clip.startsWith("http")) setText(clip)
        }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field) }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Add from link").setView(box)
            .setPositiveButton("Add") { _, _ ->
                val u = field.text.toString().trim()
                if (u.isBlank()) return@setPositiveButton
                Extensions.installUrl(if (u.startsWith("http") || u.startsWith("file:")) u else "https://$u")
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ============================================================ settings (own page, grouped)

    private class Cat(val id: String, val icon: String, val color: Int, val title: String, val keywords: String, val summary: () -> String)

    /** Back from a settings group goes to the settings list, not out of settings. */
    private var settingsParent: (() -> Unit)? = null

    private fun cats(): List<Cat> {
        val t = active
        val siteHost = t?.url?.let { host(it) } ?: ""
        return listOf(
            Cat("search", "⌕", Color.parseColor("#5B6FA8"), "Search", "search engine google bing duckduckgo suggestions shortcuts youtube reddit wikipedia amazon") {
                "${prefs.engineName} · suggestions ${if (prefs.suggestions) "on" else "off"}"
            },
            Cat("pages", "▤", Color.parseColor("#4F8A7E"), "Pages", "dark mode text size reader padding unfolded zoom pinch font") {
                listOf(when (prefs.darkMode) { "force" -> "Force dark"; "dark" -> "Dark sites"; else -> "Dark off" }, "text ${prefs.textSize}%",
                    if (t != null && siteHost.isNotBlank() && site(t, "text") > 0) "$siteHost ${site(t, "text")}%" else "", "side padding ${prefs.unfoldedPad}%")
                    .filter { it.isNotBlank() }.joinToString(" · ")
            },
            Cat("tabs", "⧉", Color.parseColor("#A0703A"), "Bar, tabs & reminders", "tabs later parked reminders remind offline saved auto park bar position move address bar top bottom") {
                val r = Reminders.all(this).size
                "Later after " + (if (prefs.autoParkDays == 0) "never" else "${prefs.autoParkDays} days") + " · $r reminder${if (r == 1) "" else "s"} · ${parked.items.size} in Later"
            },
            Cat("privacy", "🔒", Color.parseColor("#B04A5A"), "Privacy & security", "privacy blocker ublock ads trackers tracking protection strict cookies cookie pop-ups gpc clear data fire history") {
                listOf(if (prefs.adBlock) "uBlock on" else "Blocker off", if (prefs.strictTracking) "Strict" else "Standard", if (prefs.cookieDecline) "cookie pop-ups declined" else "").filter { it.isNotBlank() }.joinToString(" · ")
            },
            Cat("autofill", "🔑", Color.parseColor("#7A5AA0"), "Signing in & autofill", "autofill name email address passwords logins sign in signed bitwarden fingerprint remember") {
                listOf(if (prefs.staySignedIn) "Stays signed in" else "", "${Logins.count} sign-in${if (Logins.count == 1) "" else "s"}", if (Autofill.enabled) "autofill on" else "autofill off").filter { it.isNotBlank() }.joinToString(" · ")
            },
            Cat("look", "🎨", Color.parseColor("#C0606E"), "Look & feel", "theme studio colors menu style arc pop-over home background photos wallpaper glass") {
                listOf("Theme: ${Ui.theme.name}", "menu: " + when (prefs.menuStyle) { "arc" -> "thumb arc"; "pop" -> "corner pop-over"; else -> "full panel" },
                    when (prefs.homeBg) { "photos" -> "photos"; "glow" -> "glow"; else -> "plain" }).joinToString(" · ")
            },
            Cat("extensions", "🧩", Color.parseColor("#5B7FA0"), "Extensions", "extensions add-ons addons firefox xpi plugins ublock dark reader install") {
                val n = Extensions.mine.size
                if (n == 0) "Add Firefox add-ons" else "$n added · ${Extensions.mine.count { it.metaData.enabled }} on"
            },
            Cat("app", "⇩", Color.parseColor("#5A6470"), "Backup, import & updates", "import edge chrome bookmarks default browser downloads updates version build backup back up restore") {
                "Build ${Updater.installedBuild(this)}" + (if (isDefaultBrowser()) " · default browser ✓" else "")
            },
        )
    }

    private fun isDefaultBrowser(): Boolean = try {
        getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)
    } catch (_: Exception) { false }

    private fun settingsRow(icon: String, color: Int, title: String, sub: String, onClick: () -> Unit): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true
            background = Ui.chip(this@MainActivity, radiusDp = 20f)
            setPadding(dp(12), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(6), dp(4), dp(6), dp(4)) }
            setOnClickListener { onClick() }
        }
        r.addView(Ui.text(this, icon, 18f, bold = true, color = Color.WHITE).apply {
            gravity = Gravity.CENTER; setShadowLayer(0f, 0f, 0f, 0)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(13).toFloat(); setColor(color) }
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        })
        val txt = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        txt.addView(Ui.text(this, title, 16f, bold = true))
        if (sub.isNotBlank()) txt.addView(Ui.text(this, sub, 12.5f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0) })
        r.addView(txt)
        r.addView(Ui.text(this, "›", 20f, color = Ui.SOFT))
        Ui.squish(r)
        return r
    }

    private val payWords = Regex("""(checkout|billing|payment|subscribe|upgrade|/cart|/pay\b|/plans?\b|purchase)""", RegexOption.IGNORE_CASE)

    private fun setTrusted(t: Tab, on: Boolean) {
        if (t !in tabs) return
        val h = host(t.url)
        setSite(t, "trust", if (on) 1 else if (t.private) 0 else -1, h)
        t.unprotected = on
        closeSheet()
        toast(if (on) "Protection paused on $h · reloading" else "Protection back on for $h")
        restartSession(t)
        refreshBar()
    }

    private fun protectionCard(t: Tab?): View {
        val page = t != null && t.url.isNotBlank()
        val n = t?.blocked?.size ?: 0
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(20).toFloat(); setColor((Ui.ACCENT and 0x00FFFFFF) or 0x29000000); setStroke(dp(1), (Ui.ACCENT and 0x00FFFFFF) or 0x73000000)
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(6), dp(8), dp(6), dp(4)) }
            if (n > 0) { isClickable = true; setOnClickListener { toast(t!!.blocked.sorted().take(12).joinToString(", ") + if (n > 12) "…" else "") } }
        }
        card.addView(Ui.text(this, if (paused(t)) "⛉" else "🛡", 22f))
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        txt.addView(Ui.text(this, when {
            !page -> "Protected"
            n == 0 -> "Protected · no trackers caught here"
            else -> "Protected · $n tracker${if (n == 1) "" else "s"} blocked here"
        }, 15f, bold = true))
        txt.addView(Ui.text(this, listOf(if (prefs.adBlock) "uBlock Origin on" else "Ad blocker off",
            if (prefs.strictTracking) "Strict tracking protection" else "Standard tracking protection").joinToString(" · "), 12.5f, color = Ui.SOFT).apply { setPadding(0, dp(2), 0, 0) })
        txt.layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        card.addView(txt)
        if (page) {
            val h = host(t!!.url)
            val paused = paused(t)
            card.addView(Ui.text(this, if (paused) "Resume" else "Pause here", 13f, bold = true).apply {
                background = if (paused) Ui.selectedChip(this@MainActivity) else Ui.chip(this@MainActivity)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                contentDescription = if (paused) "Turn protection back on for this site" else "Pause protection on this site"
                setOnClickListener { setTrusted(t, !paused) }; Ui.squish(this)
            })
            if (paused) (txt.getChildAt(0) as TextView).text = "Protection paused on $h"
            else if (payWords.containsMatchIn(t.url)) (txt.getChildAt(1) as TextView).text = "Checkout acting up? Pause protection here, then try again."
        }
        return card
    }

    private fun showSettings(animate: Boolean = true, query: String = "") {
        showSheet("Settings", animate = animate) { list ->
            val box = android.widget.EditText(this).apply {
                hint = "Search settings"; setText(query); isSingleLine = true; textSize = 15f
                setTextColor(Ui.TEXT); setHintTextColor(Ui.SOFT); typeface = Ui.typeface(false)
                background = Ui.chip(this@MainActivity, radiusDp = 23f); setPadding(dp(18), dp(12), dp(18), dp(12))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(6), 0, dp(6), dp(4)) }
            }
            list.addView(box)
            list.addView(protectionCard(active))
            val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            list.addView(holder)
            fun fillCats(q: String) {
                holder.removeAllViews()
                val words = q.lowercase().split(' ').filter { it.isNotBlank() }
                val all = cats()
                val shown = if (words.isEmpty()) all else all.filter { c -> words.all { w -> (c.title + " " + c.keywords).lowercase().contains(w) } }
                if (words.isEmpty()) {
                    val groups = listOf("BROWSING" to listOf("search", "pages", "tabs"), "YOU" to listOf("privacy", "autofill", "look"), "APP" to listOf("extensions", "app"))
                    groups.forEach { (label, ids) ->
                        section(holder, label)
                        all.filter { it.id in ids }.forEach { c -> holder.addView(settingsRow(c.icon, c.color, c.title, c.summary()) { showSettingsCat(c.id) }) }
                    }
                } else if (shown.isEmpty()) {
                    holder.addView(Ui.text(this, "Nothing matches “$q”", 14f, color = Ui.SOFT).apply { setPadding(dp(14), dp(14), dp(14), dp(8)) })
                } else shown.forEach { c -> holder.addView(settingsRow(c.icon, c.color, c.title, c.summary()) { showSettingsCat(c.id) }) }
            }
            fillCats(query)
            box.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) { fillCats(e?.toString() ?: "") }
            })
        }
    }

    private fun showSettingsCat(id: String, animate: Boolean = true) {
        if (id == "extensions") { showExtensions(animate); return }
        // everything about the look lives in one place now: the Look sheet
        if (id == "look") { openLook(animate = animate); return }
        val c = cats().firstOrNull { it.id == id } ?: return
        val t = active
        val again = { showSettingsCat(id, false) }
        showSheet(c.title, action = "‹ Settings" to { showSettings(false) }, animate = animate) { list ->
            when (id) {
                "search" -> {
                    section(list, "SEARCH ENGINE")
                    list.addView(chips(Prefs.engineNames.toList(), prefs.engine) { prefs.engine = it; refreshBar(); refreshHome(); again() })
                    section(list, "SEARCH SUGGESTIONS")
                    list.addView(chips(listOf("on" to "On", "off" to "Off"), if (prefs.suggestions) "on" else "off") { prefs.suggestions = it == "on"; again() })
                    section(list, "SHORTCUTS")
                    list.addView(Ui.text(this, "Type the short word, a space, then what you want. \u201cyt cats\u201d searches YouTube for cats.", 13f, color = Ui.SOFT).apply { setPadding(dp(14), dp(2), dp(14), dp(6)) })
                    list.addView(settingsRow("＋", Color.parseColor("#5B6FA8"), "Add your own", "Any site with a search box") { addSearchKey() })
                    val own = prefs.searchKeys
                    own.forEach { k -> list.addView(pageRow(Ui.siteBubble(this, k.url, 32), "${k.key} · ${k.name}", host(k.url), onClick = { addSearchKey(k) }, onSwipe = { prefs.searchKeys = prefs.searchKeys.filter { it.key != k.key } })) }
                    prefs.allSearchKeys.drop(own.size).forEach { k -> list.addView(pageRow(Ui.siteBubble(this, k.url, 32), "${k.key} · ${k.name}", host(k.url), onClick = { closeSheet(); newTab("", select = true); urlField.requestFocus(); urlField.setText("${k.key} "); urlField.setSelection(urlField.text.length); showKeyboard() }, onSwipe = null)) }
                }
                "pages" -> {
                    section(list, "DARK MODE")
                    list.addView(chips(listOf("dark" to "Dark sites", "force" to "Force every site dark", "off" to "Off"), prefs.darkMode) {
                        prefs.darkMode = it; Gecko.applyDarkMode(this)
                        toast(when (it) { "force" -> "Darkening every site (Dark Reader)"; "dark" -> "Sites with a dark mode will use it"; else -> "Dark mode off" })
                        again()
                    })
                    section(list, "TEXT SIZE · EVERY SITE")
                    list.addView(chips(listOf("85" to "Small", "100" to "Normal", "115" to "Large", "130" to "Larger", "150" to "Huge"), prefs.textSize.toString()) {
                        prefs.textSize = it.toInt(); applySite(); again()
                    })
                    val siteHost = t?.url?.let { host(it) } ?: ""
                    if (t != null && siteHost.isNotBlank()) {
                        section(list, "TEXT SIZE · ${siteHost.uppercase()} ONLY")
                        list.addView(chips(listOf("-1" to "Same as usual", "85" to "Small", "100" to "Normal", "115" to "Large", "130" to "Larger", "150" to "Huge"), site(t, "text", siteHost).toString()) {
                            setSite(t, "text", it.toInt(), siteHost); applySite(); again()
                        })
                    }
                    section(list, "PINCH TO ZOOM ON EVERY SITE")
                    list.addView(chips(listOf("on" to "On", "off" to "Let sites decide"), if (prefs.pinchZoom) "on" else "off") { prefs.pinchZoom = it == "on"; runtime.settings.setForceUserScalableEnabled(prefs.pinchZoom); again() })
                    section(list, "SIDE PADDING WHEN UNFOLDED")
                    list.addView(chips(listOf("0" to "None", "5" to "5%", "10" to "10%", "15" to "15%", "20" to "20%", "25" to "25%"), prefs.unfoldedPad.toString()) {
                        prefs.unfoldedPad = it.toInt(); applyPagePad(); again()
                    })
                    list.addView(Ui.text(this, "Or drag the bottom-right corner of a page while unfolded. Each site remembers its own.", 12f, color = Ui.SOFT).apply { setPadding(dp(14), 0, dp(14), dp(6)) })
                    section(list, "READER MODE TEXT")
                    list.addView(chips(listOf("16" to "Small", "19" to "Normal", "22" to "Large", "26" to "Huge"), prefs.readerSize.toString()) { prefs.readerSize = it.toInt(); again() })
                }
                "tabs" -> {
                    section(list, "WHERE THE BAR SITS")
                    val at = when { spot.x != 0.5f -> ""; spot.y == 1f -> "low"; spot.y == 0f -> "high"; else -> "" }
                    list.addView(chips(listOf("low" to "Bottom", "high" to "Top"), at) { tucked = false; moveBarTo(BarSpot(0.5f, if (it == "high") 0f else 1f)); again() })
                    list.addView(Ui.text(this, "Or hold the bar and drag it anywhere. It remembers one spot for folded and one for unfolded. Swipe it sideways to change tabs.", 12f, color = Ui.SOFT).apply { setPadding(dp(14), 0, dp(14), dp(6)) })
                    section(list, "MOVE UNUSED TABS TO LATER AFTER")
                    list.addView(chips(listOf("3" to "3 days", "7" to "7 days", "14" to "14 days", "30" to "30 days", "0" to "Never"),
                        prefs.autoParkDays.toString()) { prefs.autoParkDays = it.toInt(); again() })
                    list.addView(settingsRow("⏸", Color.parseColor("#A0703A"), "Later", "${parked.items.size} saved tab${if (parked.items.size == 1) "" else "s"}") { showParked() })
                    list.addView(settingsRow("📚", Color.parseColor("#4F8A7E"), "Offline", "${Reader.saved(this).size} saved article${if (Reader.saved(this).size == 1) "" else "s"}") { showOffline() })
                    val ups = Reminders.all(this)
                    section(list, if (ups.isEmpty()) "REMINDERS" else "REMINDERS · SWIPE TO CANCEL")
                    if (ups.isEmpty()) list.addView(Ui.text(this, "None set. On a page, tap ⋯ › ⏰ Remind me.", 13f, color = Ui.SOFT).apply { setPadding(dp(14), 0, dp(14), dp(8)) })
                    ups.forEach { r ->
                        list.addView(pageRow(Ui.siteBubble(this, r.url, 32), r.title.ifBlank { host(r.url) }, reminderTime(r),
                            onClick = { closeSheet(); load(r.url) }, onSwipe = { Reminders.cancel(this, r.id) }))
                    }
                }
                "privacy" -> {
                    section(list, "AD & TRACKER BLOCKER")
                    list.addView(chips(listOf("on" to "On · uBlock Origin", "off" to "Off"), if (prefs.adBlock) "on" else "off") {
                        prefs.adBlock = it == "on"; Gecko.syncAdBlock(this); again()
                    })
                    section(list, "TRACKING PROTECTION")
                    list.addView(chips(listOf("standard" to "Standard", "strict" to "Strict · blocks more"), if (prefs.strictTracking) "strict" else "standard") {
                        prefs.strictTracking = it == "strict"; Gecko.applyPrivacy(this)
                        toast(if (prefs.strictTracking) "Strict on · if a site breaks, switch back to Standard" else "Standard tracking protection"); again()
                    })
                    section(list, "COOKIE POP-UPS")
                    list.addView(chips(listOf("on" to "Decline them for me", "off" to "Leave them"), if (prefs.cookieDecline) "on" else "off") {
                        prefs.cookieDecline = it == "on"; Gecko.syncExtensions(this); again()
                    })
                    section(list, "ASK SITES NOT TO SELL MY DATA")
                    list.addView(chips(listOf("on" to "On", "off" to "Off"), if (prefs.gpc) "on" else "off") { prefs.gpc = it == "on"; Gecko.applyPrivacy(this); again() })
                    section(list, "YOUR DATA")
                    list.addView(settingsRow("↺", Color.parseColor("#5A6470"), "History", "See or clear what you've visited") { showHistory() })
                    list.addView(settingsRow("⌫", Color.parseColor("#B04A5A"), "Clear cookies & site data", "Signs you out of websites") {
                        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Clear cookies and site data?")
                            .setMessage("You'll be signed out of websites. Bookmarks, history and tabs stay.")
                            .setPositiveButton("Clear") { _, _ -> runtime.storageController.clearData(StorageController.ClearFlags.ALL); toast("Cleared") }
                            .setNegativeButton("Cancel", null).show()
                    })
                    list.addView(settingsRow("🔥", Color.parseColor("#C0602E"), "Fire", "Close every tab and wipe everything at once") { closeSheet(); confirmFire() })
                }
                "autofill" -> {
                    section(list, "STAY SIGNED IN")
                    list.addView(chips(listOf("on" to "On", "off" to "Off"), if (prefs.staySignedIn) "on" else "off") { prefs.staySignedIn = it == "on"; Stay.sync(this, runtime); again() })
                    list.addView(Ui.text(this, "Your phone closes apps you're not using. With this on, websites don't forget you when that happens. Signing out of a site still works, and Privacy mode always forgets.", 12.5f, color = Ui.SOFT).apply { setPadding(dp(14), 0, dp(14), dp(6)) })
                    section(list, "REMEMBERED SIGN-INS")
                    list.addView(chips(listOf("on" to "Offer to remember", "off" to "Don't ask"), if (prefs.rememberLogins) "on" else "off") { prefs.rememberLogins = it == "on"; again() })
                    list.addView(settingsRow("🔑", Color.parseColor("#7A5AA0"), "Your sign-ins", if (Logins.count == 0) "None yet" else "${Logins.count} saved, locked on this phone") { showLogins() })
                    list.addView(settingsRow("⇩", Color.parseColor("#5B6FA8"), "Bring them in from Bitwarden or Edge", "From an exported CSV file") { closeSheet(); pickImport() })
                    section(list, "ASK FOR MY FINGERPRINT WHEN FILLING")
                    list.addView(chips(listOf("always" to "Every time", "15" to "Every 15 min", "never" to "Never"), prefs.loginLock) {
                        // turning the lock down needs the lock itself
                        if (it != "always" && prefs.loginLock != it) askOwner("Change the lock", "For your remembered sign-ins") { prefs.loginLock = it; Logins.lock(); again() } else { prefs.loginLock = it; Logins.lock(); again() }
                    })
                    section(list, "PASSWORD APP")
                    val svc = passwordService()
                    list.addView(settingsRow("🔒", Color.parseColor("#3C7A5A"), svc ?: "None picked",
                        if (svc == null) "Tap to pick one in Android's settings" else "Its logins show on your keyboard at a sign-in box") {
                        if (svc == null) pickPasswordService() else try { startActivity(packageManager.getLaunchIntentForPackage(passwordPackage()!!)) } catch (_: Exception) { pickPasswordService() }
                    })
                    if (svc != null) list.addView(settingsRow("⇄", Color.parseColor("#5A6470"), "Use a different password app", "Opens Android's settings") { pickPasswordService() })
                    section(list, "AUTOFILL · NAME, EMAIL, ADDRESS")
                    list.addView(chips(listOf("on" to "On", "off" to "Off"), if (Autofill.enabled) "on" else "off") {
                        Autofill.enabled = it == "on"; if (it == "off") hideFillStrip(); again()
                    })
                    list.addView(settingsRow("✨", Color.parseColor("#7A5AA0"), "My info", "${Autofill.load().size} saved") { showAutofill() })
                }
                "app" -> {
                    list.addView(settingsRow("★", Color.parseColor("#A0703A"), if (isDefaultBrowser()) "Default browser ✓" else "Make default browser", "Links from other apps open here") {
                        try {
                            val rm = getSystemService(android.app.role.RoleManager::class.java)
                            if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)) toast("Connectable is already your default browser")
                            else startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER), 14)
                        } catch (_: Exception) { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
                    })
                    list.addView(settingsRow("💾", Color.parseColor("#7A5AA0"), "Back up", "Bookmarks, tabs, themes and settings in one file") { askBackup() })
                    list.addView(settingsRow("⇩", Color.parseColor("#5B6FA8"), "Restore or import", "A backup, or bookmarks and history from Edge or Chrome") { closeSheet(); pickImport() })
                    list.addView(settingsRow("⬇", Color.parseColor("#4F8A7E"), "Downloads", "Files you've saved") {
                        showDownloads()
                    })
                    list.addView(settingsRow("⬆", Color.parseColor("#5A6470"), "Updates", "You're on build ${Updater.installedBuild(this)} · tap to check") { checkUpdateNow() })
                }
            }
        }
        settingsParent = { showSettings(false) }
    }

    /** A horizontally scrolling row of chips; the selected one is highlighted. */
    private fun chips(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(2), dp(8), dp(6)) }
        options.forEach { (id, label) ->
            row.addView(Ui.text(this, label, 14f, bold = id == selected).apply {
                background = if (id == selected) Ui.selectedChip(this@MainActivity) else Ui.chip(this@MainActivity)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) }
                setOnClickListener { onPick(id) }
                Ui.squish(this)
            })
        }
        return android.widget.HorizontalScrollView(this).apply { addView(row); isHorizontalScrollBarEnabled = false }
    }

    /** Re-applies the current theme to the always-visible pieces. */
    private fun skin() {
        topAnim?.cancel(); topNow = Ui.theme.bg
        root.setBackgroundColor(Ui.theme.bg)
        window.decorView.setBackgroundColor(Ui.theme.bg)
        tabsNum.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = Ui.dp(this@MainActivity, if (Ui.style.corners == "sharp") 3f else 7.5f); setColor(Color.TRANSPARENT); setStroke(dp(2), Ui.TEXT)
        }
        tabsNum.typeface = Ui.typeface(true)
        suggestScroll.background = Ui.glass(this, 24f, 0xF8)
        barFull.background = Ui.glass(this, 27f, 0xF4)
        barMini.background = Ui.glass(this, 17f, 0xF2)
        findBar.background = Ui.glass(this, 27f, 0xF4)
        findField.typeface = Ui.typeface(false)
        progress.setBackgroundColor(Ui.ACCENT)
        engineChip.background = Ui.chip(this, radiusDp = 18f)
        urlField.typeface = Ui.typeface(false)
        engineChip.typeface = Ui.typeface(true)
        barMini.typeface = Ui.typeface(true)
        homeWrap.setBackgroundColor(Ui.theme.bg)
        applyHomeBackground()
    }

    // ============================================================ Look: themes, make your own, shape & motion, share

    private var stTheme: Theme? = null
    private var stStyle: Style? = null
    private var stMenuStyle: String? = null
    private var stHomeBg: String? = null
    private val liveMenuStyle get() = stMenuStyle ?: prefs.menuStyle
    private val liveHomeBg get() = stHomeBg ?: prefs.homeBg
    private var stTab = "themes"
    private var stMood = "all"
    private var stImport = ""
    private var stRailX = -1
    // Make your own
    private var mkHue = 38f
    private var mkSat = 0.82f
    private var mkDepth = "night"
    private var mkPhoto = false
    private var mkFine = false
    private var mkName = ""
    private var mkId = ""
    private val mkOver = arrayOfNulls<Int>(4)
    private var mkPhotoColors: List<Int> = emptyList()
    private var mkPhotoThumb: android.graphics.Bitmap? = null
    /** Set while the Look sheet is open: puts the saved look back if it closes without "Keep it". */
    private var studioRevert: (() -> Unit)? = null

    private fun savedTheme() = Themes.byId(prefs.themeId)

    /** Repaints the always-visible parts (bar, tab pill, home) in the current theme and style. */
    private fun reskin() { skin(); paintTop(); refreshBar(); refreshTabCount(); refreshHome(force = true) }

    private fun openLook(tab: String = "themes", animate: Boolean = true) {
        closeSheet(animate = false)
        stTheme = null; stStyle = null; stTab = tab; stRailX = -1
        showStudio(animate)
    }

    /** The Look sheet. Whatever you pick is worn by the real app behind it straight away; "Keep it" saves it. */
    private fun showStudio(animate: Boolean = true) {
        if (stTheme == null) stTheme = Ui.theme
        if (stStyle == null) stStyle = Ui.style
        val th = stTheme!!
        val st = stStyle!!
        if (Ui.theme != th || Ui.style != st) { Ui.theme = th; Ui.style = st; reskin() }
        val changed = th.id != prefs.themeId || st != prefs.style || (th.custom && Themes.custom.none { it == th }) ||
            liveMenuStyle != prefs.menuStyle || liveHomeBg != prefs.homeBg
        val action: Pair<String, () -> Unit> = when {
            stTab == "make" -> "Save" to { saveMade() }
            changed -> "Keep it" to { keepStaged() }
            else -> "Done" to { closeSheet() }
        }
        val undo: Pair<String, () -> Unit>? = if (changed) "Undo" to {
            revertStudio()
            if (stTab == "make") stTab = "themes"
            showStudio(false)
        } else null
        val revert = studioRevert ?: { revertStudio() }
        studioRevert = null
        showSheet("Look", action, animate, secondary = undo, accentAction = stTab == "make" || changed) { list ->
            list.addView(segmented(listOf("themes" to "Themes", "make" to "Make", "shape" to "Shape", "share" to "Share"), stTab) {
                if (it == "make") enterMake() else { stTab = it; showStudio(false) }
            })
            when (stTab) {
                "make" -> lookMake(list)
                "shape" -> lookShape(list, st)
                "share" -> studioShare(list, th)
                else -> lookThemes(list)
            }
        }
        studioRevert = revert
    }

    private fun revertStudio() {
        val bgChanged = liveHomeBg != prefs.homeBg
        stTheme = null; stStyle = null
        stMenuStyle = null; stHomeBg = null
        val t = savedTheme(); val s = prefs.style
        if (Ui.theme != t || Ui.style != s) { Ui.theme = t; Ui.style = s; reskin() }
        if (bgChanged) refreshHomeBackground()
    }

    private fun keepStaged() {
        val th = stTheme ?: return
        if (th.custom && Themes.custom.none { it == th }) saveCustom(th)
        prefs.themeId = th.id
        stStyle?.let { prefs.style = it }
        stMenuStyle?.let { prefs.menuStyle = it }
        stHomeBg?.let { prefs.homeBg = it }
        stMenuStyle = null; stHomeBg = null
        Ui.theme = Themes.byId(th.id); Ui.style = prefs.style
        stTheme = Ui.theme; stStyle = Ui.style
        reskin()
        showStudio(false)
    }

    private fun saveCustom(t: Theme) {
        val list = Themes.custom.filter { it.id != t.id } + t
        Themes.custom = list; prefs.customThemes = list
    }

    /** Two equal-width-or-more segments, like the tabs at the top of the Look sheet. */
    private fun segmented(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.chip(this@MainActivity, 0x40000000, 16f); setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(8), dp(2), dp(8), dp(8)) }
        }
        options.forEach { (id, label) ->
            val on = id == selected
            row.addView(Ui.text(this, label, 13f, bold = on, color = if (on) Ui.TEXT else Ui.SOFT).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(9), 0, dp(9))
                if (on) background = Ui.chip(this@MainActivity, 0x24FFFFFF, 12f) else alpha = 0.75f
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                contentDescription = label + if (on) ", selected" else ""
                setOnClickListener { if (!on) onPick(id) }
            })
        }
        return row
    }

    /** A picture tile: a small drawing over a label; outlined in the accent when it's the current choice. */
    private fun lookTile(sel: Boolean, heightDp: Int, art: View?, label: String, onClick: () -> Unit): View {
        val acc = Ui.ACCENT
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isClickable = true
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (sel) (0x1F shl 24) or (acc and 0xFFFFFF) else 0x0DFFFFFF)
                setStroke(dp(if (sel) 2 else 1), if (sel) acc else 0x1FFFFFFF)
            }
            if (art != null) addView(art)
            addView(Ui.text(this@MainActivity, label, 12f, bold = true).apply { gravity = Gravity.CENTER; setPadding(dp(2), dp(4), dp(2), 0); maxLines = 1 })
            layoutParams = LinearLayout.LayoutParams(0, dp(heightDp), 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
            contentDescription = label + if (sel) ", selected" else ""
            setOnClickListener { onClick() }
            Ui.squish(this)
        }
    }

    private fun tileRow(list: LinearLayout, tiles: List<View>) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), dp(2), dp(6), dp(6)) }
        tiles.forEach { r.addView(it) }
        list.addView(r)
    }

    private fun sketch(wDp: Int, hDp: Int, vw: Float = 56f, vh: Float = 44f, art: (android.graphics.Canvas, android.graphics.Paint) -> Unit) =
        Sketch(this, vw, vh, art).apply { layoutParams = LinearLayout.LayoutParams(dp(wDp), dp(hDp)) }

    private fun bigButton(label: String, onClick: () -> Unit) = Ui.text(this, label, 14f, bold = true).apply {
        gravity = Gravity.CENTER
        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0x0FFFFFFF); setStroke(dp(1), 0x24FFFFFF) }
        layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
        setOnClickListener { onClick() }
        Ui.squish(this)
    }

    // ---- Themes

    private fun themeTag(th: Theme) = when {
        th.id == prefs.themeId -> "Your current theme"
        th.custom -> "Made by you"
        th.effect.isNotEmpty() -> if ("marvel" in th.moods) "Marvel · moves" else "Hero · moves"
        else -> th.moods.firstOrNull { it in setOf("cozy", "bold", "calm", "eggiku") }?.replaceFirstChar { it.uppercase() } ?: "Theme"
    }

    private fun lookThemes(list: LinearLayout) {
        val moods = listOf("all" to "All", "hero" to "Hero", "marvel" to "Marvel: Doomsday", "new" to "New", "cozy" to "Cozy", "bold" to "Bold", "calm" to "Calm", "eggiku" to "Eggiku") +
            (if (Themes.custom.isNotEmpty()) listOf("mine" to "Mine") else emptyList())
        list.addView(chips(moods, stMood) { stMood = it; stRailX = 0; showStudio(false) })
        val shown = Themes.all.filter { stMood == "all" || it.moods.contains(stMood) }
        val step = dp(140)
        if (stRailX < 0) stRailX = maxOf(0, shown.indexOfFirst { it.id == stTheme?.id } * step - dp(20))
        val clock = java.text.SimpleDateFormat("H:mm", java.util.Locale.getDefault()).format(java.util.Date())
        val rail = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(8), dp(8), dp(4)) }
        shown.forEach { th ->
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(dp(128), WRAP_CONTENT).apply { marginEnd = dp(12) } }
            val card = ThemeCard(this, th, th.id == stTheme?.id, clock)
            card.setOnClickListener { stTheme = th; showStudio(false) }
            if (th.custom) card.setOnLongClickListener {
                AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Delete “${th.name}”?")
                    .setPositiveButton("Delete") { _, _ ->
                        Themes.custom = Themes.custom.filter { it.id != th.id }; prefs.customThemes = Themes.custom
                        if (prefs.themeId == th.id) prefs.themeId = "garden"
                        if (stTheme?.id == th.id) stTheme = savedTheme()
                        showStudio(false)
                    }.setNegativeButton("Cancel", null).show(); true
            }
            Ui.squish(card)
            col.addView(card, LinearLayout.LayoutParams(dp(128), dp(168)))
            col.addView(Ui.text(this, th.name, 13f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(4), dp(8), dp(4), 0) })
            col.addView(Ui.text(this, themeTag(th), 11f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; alpha = 0.8f; setPadding(dp(4), dp(2), dp(4), 0) })
            rail.addView(col)
        }
        val hs = android.widget.HorizontalScrollView(this).apply { addView(rail); isHorizontalScrollBarEnabled = false }
        val x = stRailX
        hs.post { hs.scrollTo(x, 0) }
        hs.setOnScrollChangeListener { _, sx, _, _, _ -> stRailX = sx }
        list.addView(hs)
        if (stMood == "mine" || Themes.custom.isEmpty()) list.addView(Ui.text(this, "Long-press a theme you made to delete it.", 12f, color = Ui.SOFT).apply { setPadding(dp(14), dp(2), dp(14), 0); alpha = 0.8f })
        val acts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), dp(12), dp(6), dp(4)) }
        acts.addView(bigButton("✨ Surprise me") {
            val pool = Themes.all.filter { it.id != stTheme?.id }
            if (pool.isNotEmpty()) {
                val pick = pool.random()
                stMood = "all"; stTheme = pick; stRailX = maxOf(0, Themes.all.indexOfFirst { it.id == pick.id } * step - dp(20))
                showStudio(false)
            }
        })
        acts.addView(bigButton("🎨 Make your own") { enterMake() })
        list.addView(acts)
    }

    // ---- Make your own

    private fun hsl(h: Float, s: Float, l: Float): Int {
        val hh = ((h % 360f) + 360f) % 360f / 60f
        val c = (1f - Math.abs(2f * l - 1f)) * s
        val x = c * (1f - Math.abs(hh % 2f - 1f))
        val (r, g, b) = when (hh.toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
        val m = l - c / 2f
        fun ch(v: Float) = ((v + m) * 255f).toInt().coerceIn(0, 255)
        return Color.rgb(ch(r), ch(g), ch(b))
    }

    /** The theme you're making: one accent hue and a background depth; the rest is worked out (unless fine-tuned). */
    private fun madeTheme(): Theme {
        val l = when (mkDepth) { "ink" -> 0.03f; "dusk" -> 0.12f; else -> 0.07f }
        val roles = intArrayOf(hsl(mkHue, 0.18f, l), hsl(mkHue, 0.34f, l + 0.14f), hsl(mkHue, mkSat, 0.70f), hsl(mkHue + 35f, 0.6f, 0.76f))
        for (i in 0..3) mkOver[i]?.let { roles[i] = it }
        if (mkId.isEmpty()) mkId = "custom_" + System.currentTimeMillis()
        return Theme.fromRoles(mkId, mkName.ifBlank { "My theme" }, roles[0], roles[1], roles[2], roles[3])
    }

    private fun enterMake() {
        stTab = "make"
        if (mkId.isEmpty()) mkId = "custom_" + System.currentTimeMillis()
        stTheme = madeTheme(); showStudio(false)
    }

    private fun saveMade() {
        val t = madeTheme()
        saveCustom(t); stTheme = t
        mkId = ""; mkName = ""; mkOver.fill(null)
        stTab = "themes"; stMood = "mine"; stRailX = -1
        toast("Saved “${t.name}” to Mine")
        keepStaged()
    }

    private fun setHueFrom(c: Int) {
        val hsv = FloatArray(3); Color.colorToHSV(c, hsv)
        mkHue = hsv[0]; mkSat = hsv[1].coerceIn(0.45f, 0.9f); mkOver.fill(null)
        stTheme = madeTheme()
    }

    private fun dot(color: Int, sizeDp: Int, ring: Boolean) = View(this).apply {
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(color)
            if (ring) setStroke(dp(3), Color.WHITE) else setStroke(dp(1), 0x33FFFFFF)
        }
        layoutParams = FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER)
    }

    private fun lookMake(list: LinearLayout) {
        val name = EditText(this).apply {
            setText(mkName); hint = "Name it — My theme"; typeface = Ui.typeface(true); textSize = 15f
            setTextColor(Color.WHITE); setHintTextColor(Ui.SOFT); isSingleLine = true
            background = Ui.chip(this@MainActivity, 0x38000000, 14f); setPadding(dp(14), dp(12), dp(14), dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { mkName = s?.toString()?.trim() ?: "" }
            })
        }
        list.addView(name, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(8), 0, dp(8), dp(8)) })
        list.addView(segmented(listOf("color" to "One color", "photo" to "From a photo"), if (mkPhoto) "photo" else "color") {
            mkPhoto = it == "photo"
            if (mkPhoto && mkPhotoColors.isEmpty()) pickThemePhoto()
            showStudio(false)
        })
        if (!mkPhoto) {
            list.addView(Ui.text(this, "Pick one accent. Everything else is worked out to match.", 13f, color = Ui.SOFT).apply { setPadding(dp(12), 0, dp(12), dp(8)) })
            val hues = listOf(0 to "Red", 18 to "Coral", 38 to "Honey", 52 to "Gold", 90 to "Lime", 140 to "Green", 168 to "Sea", 195 to "Sky", 220 to "Blue", 260 to "Violet", 300 to "Orchid", 335 to "Pink")
            hues.chunked(6).forEach { chunk ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), dp(2), dp(6), dp(6)) }
                chunk.forEach { (h, label) ->
                    r.addView(FrameLayout(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                        addView(dot(hsl(h.toFloat(), 0.82f, 0.70f), 40, Math.abs(mkHue - h) < 0.5f && mkSat == 0.82f))
                        contentDescription = label; isClickable = true
                        setOnClickListener { mkHue = h.toFloat(); mkSat = 0.82f; mkOver.fill(null); stTheme = madeTheme(); showStudio(false) }
                    })
                }
                list.addView(r)
            }
        } else {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(10), dp(6)) }
            val thumb = FrameLayout(this).apply {
                isClickable = true; contentDescription = "Pick a photo"
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setStroke(dp(1), 0x59FFFFFF, dp(5).toFloat(), dp(4).toFloat()) }
                setOnClickListener { pickThemePhoto() }
                clipToOutline = true
            }
            val bmp = mkPhotoThumb
            if (bmp != null) thumb.addView(android.widget.ImageView(this).apply { setImageBitmap(bmp); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP },
                FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            else thumb.addView(Ui.text(this, "Pick a\nphoto", 12f, color = Ui.SOFT).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            thumb.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(18).toFloat()) }
            }
            r.addView(thumb, LinearLayout.LayoutParams(dp(96), dp(96)).apply { marginEnd = dp(12) })
            val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
            right.addView(Ui.text(this, if (mkPhotoColors.isEmpty()) "Pick a photo and its colors show up here." else "Colors pulled from it. Tap one to make it the accent.", 13f, color = Ui.SOFT).apply { setPadding(0, 0, 0, dp(8)) })
            val dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val hsv = FloatArray(3)
            mkPhotoColors.forEach { c ->
                Color.colorToHSV(c, hsv)
                val on = Math.abs(hsv[0] - mkHue) < 0.5f
                dots.addView(FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)); isClickable = true; contentDescription = "Use this color"
                    addView(dot(c, 38, on))
                    setOnClickListener { setHueFrom(c); showStudio(false) }
                })
            }
            right.addView(dots)
            r.addView(right)
            list.addView(r)
        }
        section(list, "BACKGROUND")
        val depths = listOf("ink" to ("Ink" to 0.03f), "night" to ("Night" to 0.07f), "dusk" to ("Dusk" to 0.12f))
        val acc = Ui.ACCENT
        tileRow(list, depths.map { (id, pair) ->
            val sel = id == mkDepth
            Ui.text(this, pair.first, 13f, bold = true).apply {
                gravity = Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat(); setColor(hsl(mkHue, 0.18f, pair.second))
                    setStroke(dp(if (sel) 2 else 1), if (sel) acc else 0x29FFFFFF)
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
                contentDescription = pair.first + " background" + if (sel) ", selected" else ""
                setOnClickListener { mkDepth = id; mkOver[0] = null; mkOver[1] = null; stTheme = madeTheme(); showStudio(false) }
                Ui.squish(this)
            }
        })
        val cur = madeTheme()
        val roles = listOf("Background" to cur.bg, "Glass" to cur.glassA, "Accent" to cur.accent, "Labels" to cur.label)
        val fine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(0x0DFFFFFF); setStroke(dp(1), 0x24FFFFFF) }
            setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(52)).apply { setMargins(dp(8), dp(12), dp(8), dp(4)) }
            setOnClickListener { mkFine = !mkFine; showStudio(false) }
        }
        roles.forEachIndexed { i, (_, c) ->
            fine.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c); setStroke(dp(1), 0x80FFFFFF.toInt()) }
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { if (i > 0) marginStart = -dp(5) }
            })
        }
        fine.addView(Ui.text(this, "Fine-tune each color", 14f, bold = true).apply { setPadding(dp(10), 0, 0, 0); layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) })
        fine.addView(sketch(18, 18, 24f, 24f) { cv, p ->
            Sketch.stroke(p, Color.WHITE, 2f)
            if (mkFine) { cv.drawLine(6f, 15f, 12f, 9f, p); cv.drawLine(12f, 9f, 18f, 15f, p) } else { cv.drawLine(6f, 9f, 12f, 15f, p); cv.drawLine(12f, 15f, 18f, 9f, p) }
        })
        list.addView(fine)
        if (mkFine) roles.chunked(2).forEachIndexed { ri, pair ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), dp(4), dp(4), 0) }
            pair.forEachIndexed { ci, (label, c) ->
                val idx = ri * 2 + ci
                r.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true
                    background = Ui.chip(this@MainActivity, 0x38000000, 14f); setPadding(dp(10), 0, dp(10), 0)
                    layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
                    addView(View(this@MainActivity).apply {
                        background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c); setStroke(dp(1), 0x66FFFFFF) }
                        layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(10) }
                    })
                    addView(Ui.text(this@MainActivity, label, 13f, bold = true))
                    contentDescription = "Change $label color"
                    setOnClickListener { pickColor(c) { picked -> mkOver[idx] = picked; stTheme = madeTheme(); showStudio(false) } }
                })
            }
            list.addView(r)
        }
    }

    private fun pickThemePhoto() {
        try { startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), REQ_THEME_PHOTO) } catch (_: Exception) {
            try { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQ_THEME_PHOTO) } catch (_: Exception) { toast("No photo picker found") }
        }
    }

    /** Reads a photo you picked in Make your own and pulls out its strongest colors. */
    private fun readThemePhoto(uri: Uri) {
        Thread {
            val res = try {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 384) s *= 2
                val b = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = s }) }
                b?.let { it to photoColors(it) }
            } catch (_: Throwable) { null }
            main.post {
                if (res == null) { toast("Couldn't open that photo"); return@post }
                mkPhotoThumb?.takeIf { it !== res.first }?.recycle()
                mkPhotoThumb = res.first; mkPhotoColors = res.second; mkPhoto = true
                if (res.second.isEmpty()) toast("That photo doesn't have strong colors · try another") else setHueFrom(res.second[0])
                if (studioRevert != null && stTab == "make") showStudio(false)
            }
        }.start()
    }

    /** Up to 5 strong colors, by hue, weighted by how vivid and bright they are. */
    private fun photoColors(b: android.graphics.Bitmap): List<Int> {
        val sm = android.graphics.Bitmap.createScaledBitmap(b, 48, 48, true)
        val w = FloatArray(12); val rs = FloatArray(12); val gs = FloatArray(12); val bs = FloatArray(12)
        val hsv = FloatArray(3)
        for (y in 0 until 48) for (x in 0 until 48) {
            val c = sm.getPixel(x, y); Color.colorToHSV(c, hsv)
            if (hsv[1] < 0.22f || hsv[2] < 0.2f) continue
            val k = (hsv[0] / 30f).toInt().coerceIn(0, 11); val wt = hsv[1] * hsv[2]
            w[k] += wt; rs[k] += Color.red(c) * wt; gs[k] += Color.green(c) * wt; bs[k] += Color.blue(c) * wt
        }
        if (sm !== b) sm.recycle()
        return (0 until 12).filter { w[it] > 0.5f }.sortedByDescending { w[it] }.take(5)
            .map { Color.rgb((rs[it] / w[it]).toInt(), (gs[it] / w[it]).toInt(), (bs[it] / w[it]).toInt()) }
    }

    // ---- Shape & motion

    private fun lookShape(list: LinearLayout, st: Style) {
        val acc = Ui.ACCENT; val ink = 0xFFF4F1EC.toInt()
        section(list, "WHAT ⋯ OPENS")
        fun menuTile(id: String, label: String, art: View) = lookTile(liveMenuStyle == id, 96, art, label) { stMenuStyle = id; showStudio(false) }
        tileRow(list, listOf(
            menuTile("arc", "Thumb arc", sketch(56, 44) { cv, p ->
                Sketch.fill(p, acc); cv.drawCircle(28f, 38f, 5f, p)
                Sketch.stroke(p, ink); for ((x, y) in listOf(10f to 30f, 17f to 15f, 28f to 9f, 39f to 15f, 46f to 30f)) cv.drawCircle(x, y, 4.5f, p)
            }),
            menuTile("pop", "Pop-over", sketch(56, 44) { cv, p ->
                Sketch.stroke(p, ink); cv.drawRoundRect(22f, 4f, 52f, 32f, 7f, 7f, p)
                cv.drawLine(28f, 13f, 46f, 13f, p); cv.drawLine(28f, 19f, 46f, 19f, p); cv.drawLine(28f, 25f, 40f, 25f, p)
                Sketch.fill(p, acc); cv.drawCircle(46f, 39f, 4f, p)
            }),
            menuTile("sheet", "Full panel", sketch(56, 44) { cv, p ->
                Sketch.stroke(p, ink); cv.drawRoundRect(6f, 14f, 50f, 42f, 7f, 7f, p)
                cv.drawLine(13f, 27f, 43f, 27f, p); cv.drawLine(13f, 34f, 35f, 34f, p)
                Sketch.stroke(p, acc, 2f); cv.drawLine(24f, 19f, 32f, 19f, p)
            }),
        ))

        section(list, "CORNERS")
        fun cornerTile(id: String, label: String, r: Float) = lookTile(st.corners == id, 64, sketch(34, 20, 34f, 20f) { cv, p ->
            Sketch.stroke(p, ink); cv.drawRoundRect(1f, 1f, 33f, 19f, r, r, p)
        }, label) { stStyle = st.copy(corners = id); showStudio(false) }
        tileRow(list, listOf(cornerTile("sharp", "Sharp", 2.5f), cornerTile("soft", "Soft", 6f), cornerTile("bubbly", "Bubbly", 9f)))

        val glassNow = if (st.glass) st.glassStrength else 0
        section(list, "GLASS · $glassNow%")
        val g = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.chip(this@MainActivity, 0x0DFFFFFF, 16f); setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(56)).apply { setMargins(dp(10), 0, dp(10), dp(4)) }
        }
        g.addView(Ui.text(this, "Solid", 12f, color = Ui.SOFT))
        g.addView(android.widget.SeekBar(this).apply {
            max = 20; progress = glassNow / 5; contentDescription = "Glass strength"
            progressTintList = android.content.res.ColorStateList.valueOf(acc); thumbTintList = android.content.res.ColorStateList.valueOf(acc)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: android.widget.SeekBar?, p: Int, user: Boolean) {}
                override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(s: android.widget.SeekBar?) {
                    val v = (s?.progress ?: 10) * 5
                    stStyle = (stStyle ?: st).copy(glass = v > 0, glassStrength = maxOf(v, 5)); showStudio(false)
                }
            })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        g.addView(Ui.text(this, "Clear", 12f, color = Ui.SOFT))
        list.addView(g)

        section(list, "TEXT")
        fun fontTile(id: String, label: String, fam: String) = lookTile(st.font == id, 64, TextView(this).apply {
            text = "Aa"; textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.create(fam, android.graphics.Typeface.NORMAL), android.graphics.Typeface.BOLD)
        }, label) { stStyle = st.copy(font = id); showStudio(false) }
        tileRow(list, listOf(fontTile("mono", "Mono", "monospace"), fontTile("sans", "Sans", "sans-serif"), fontTile("serif", "Serif", "serif"), fontTile("rounded", "Round", "sans-serif-rounded")))

        section(list, "CLOSING A TAB")
        fun closeTile(id: String, label: String, art: View) = lookTile(st.close == id, 80, art, label) { stStyle = st.copy(close = id); showStudio(false) }
        tileRow(list, listOf(
            closeTile("tv", "Old TV", sketch(44, 30, 44f, 30f) { cv, p ->
                Sketch.stroke(p, ink); cv.drawRoundRect(2f, 2f, 42f, 28f, 6f, 6f, p)
                Sketch.stroke(p, acc, 2.5f); cv.drawLine(8f, 15f, 36f, 15f, p)
            }),
            closeTile("fade", "Soft fade", sketch(44, 30, 44f, 30f) { cv, p ->
                Sketch.stroke(p, ink); p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(3f, 3f), 0f); cv.drawRoundRect(2f, 2f, 42f, 28f, 6f, 6f, p); p.pathEffect = null
                Sketch.fill(p, acc); p.alpha = 115; cv.drawRoundRect(12f, 8f, 32f, 22f, 4f, 4f, p)
            }),
            closeTile("theme", "Theme's own", sketch(44, 30, 44f, 30f) { cv, p ->
                Sketch.stroke(p, acc, 1.6f)
                val b = android.graphics.Path().apply { moveTo(24f, 3f); lineTo(14f, 17f); lineTo(22f, 17f); lineTo(20f, 27f); lineTo(30f, 13f); lineTo(22f, 13f); close() }
                cv.drawPath(b, p)
            }),
        ))
        if (st.close == "theme" && Ui.theme.effect.isEmpty()) list.addView(Ui.text(this, "This theme has no effect of its own, so tabs close like an old TV.", 12f, color = Ui.SOFT).apply { setPadding(dp(14), 0, dp(14), dp(2)); alpha = 0.8f })

        section(list, "HOME BACKGROUND")
        val th = Ui.theme
        fun homeTile(id: String, label: String, art: View) = lookTile(liveHomeBg == id, 72, art, label) {
            if (id == "photos" && bgPhotos().isEmpty()) pickBackgroundPhotos()
            else { stHomeBg = id; refreshHomeBackground(); showStudio(false) }
        }
        tileRow(list, listOf(
            homeTile("glow", "Theme glow", sketch(34, 22, 34f, 22f) { cv, p ->
                p.style = android.graphics.Paint.Style.FILL
                p.shader = android.graphics.RadialGradient(27f, 2f, 30f, intArrayOf(th.glassB or 0xFF000000.toInt(), th.bg or 0xFF000000.toInt()), null, android.graphics.Shader.TileMode.CLAMP)
                cv.drawRoundRect(0f, 0f, 34f, 22f, 6f, 6f, p); p.shader = null
            }),
            homeTile("photos", "My photos", sketch(26, 22, 24f, 24f) { cv, p ->
                Sketch.stroke(p, ink, 1.6f); cv.drawRoundRect(3f, 5f, 21f, 19f, 3f, 3f, p); cv.drawCircle(9f, 10f, 1.8f, p)
                cv.drawLine(21f, 16f, 16f, 11f, p); cv.drawLine(16f, 11f, 8f, 19f, p)
            }),
            homeTile("plain", "Plain", sketch(34, 22, 34f, 22f) { cv, p ->
                Sketch.fill(p, th.bg or 0xFF000000.toInt()); cv.drawRoundRect(0f, 0f, 34f, 22f, 6f, 6f, p)
                Sketch.stroke(p, 0x40FFFFFF, 1f); cv.drawRoundRect(0.5f, 0.5f, 33.5f, 21.5f, 6f, 6f, p)
            }),
        ))
        if (liveHomeBg == "photos") {
            val n = bgPhotos().size
            list.addView(chips(listOf("15" to "Every 15s", "60" to "Every minute", "300" to "Every 5 min", "0" to "Each visit"), prefs.bgInterval.toString()) {
                prefs.bgInterval = it.toInt(); scheduleBg(); showStudio(false)
            })
            list.addView(chips(listOf("manage" to "Adjust photos ($n)", "add" to "Add more", "clear" to "Remove all"), "") {
                when (it) {
                    // opening the photo manager closes this sheet, so keep the background you just picked
                    "manage" -> { stHomeBg?.let { v -> prefs.homeBg = v }; stHomeBg = null; showPhotoManager() }
                    "add" -> pickBackgroundPhotos()
                    else -> { bgPhotos().forEach { f -> f.delete() }; stHomeBg = "glow"; refreshHomeBackground(); showStudio(false) }
                }
            })
        }

        section(list, "LISTS")
        tileRow(list, listOf(
            lookTile(!st.compact, 48, null, "Roomy") { stStyle = st.copy(compact = false); showStudio(false) },
            lookTile(st.compact, 48, null, "Compact") { stStyle = st.copy(compact = true); showStudio(false) },
        ))
    }

    /** Hue / saturation / brightness picker with a hex field and quick swatches. */
    private fun pickColor(start: Int, onPick: (Int) -> Unit) {
        val hsv = FloatArray(3); Color.colorToHSV(start, hsv)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), 0) }
        val preview = View(this)
        val hex = EditText(this).apply { typeface = Ui.typeface(false); setTextColor(Color.WHITE); isSingleLine = true }
        var updating = false
        fun color() = Color.HSVToColor(hsv)
        fun refresh(fromHex: Boolean = false) {
            preview.background = Ui.chip(this, color(), 14f)
            if (!fromHex) { updating = true; hex.setText(String.format("#%06X", color() and 0xFFFFFF)); updating = false }
        }
        box.addView(preview, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)))
        val bars = ArrayList<android.widget.SeekBar>()
        listOf(Triple("Hue", 360, 0), Triple("Color", 100, 1), Triple("Brightness", 100, 2)).forEach { (label, max, idx) ->
            box.addView(Ui.text(this, label, 12f, color = Ui.SOFT).apply { setPadding(0, dp(10), 0, 0) })
            val sb = android.widget.SeekBar(this).apply {
                this.max = max
                progress = if (idx == 0) hsv[0].toInt() else (hsv[idx] * 100).toInt()
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: android.widget.SeekBar?, p: Int, user: Boolean) {
                        if (!user) return
                        hsv[idx] = if (idx == 0) p.toFloat() else p / 100f; refresh()
                    }
                    override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
                })
            }
            bars += sb; box.addView(sb)
        }
        box.addView(hex)
        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (updating) return
                val v = s.toString().trim().removePrefix("#")
                if (v.length == 6) try {
                    Color.colorToHSV(Color.parseColor("#$v"), hsv)
                    bars[0].progress = hsv[0].toInt(); bars[1].progress = (hsv[1] * 100).toInt(); bars[2].progress = (hsv[2] * 100).toInt()
                    refresh(fromHex = true)
                } catch (_: Exception) { }
            }
        })
        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(8)) }
        Themes.builtIn.map { it.accent }.distinct().take(24).forEach { qc ->
            quick.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(qc) }
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(8) }
                setOnClickListener {
                    Color.colorToHSV(qc, hsv)
                    bars[0].progress = hsv[0].toInt(); bars[1].progress = (hsv[1] * 100).toInt(); bars[2].progress = (hsv[2] * 100).toInt(); refresh()
                }
            })
        }
        box.addView(android.widget.HorizontalScrollView(this).apply { addView(quick); isHorizontalScrollBarEnabled = false })
        refresh()
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Pick a color").setView(box)
            .setPositiveButton("Use") { _, _ -> onPick(color()) }.setNegativeButton("Cancel", null).create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA))
        d.show()
    }

    private fun studioShare(list: LinearLayout, th: Theme) {
        val code = ThemeCodec.encode(th)
        section(list, "THIS THEME'S CODE")
        list.addView(Ui.text(this, code, 12f, color = Ui.SOFT).apply {
            setTextIsSelectable(true); background = Ui.chip(this@MainActivity, Color.parseColor("#14FFFFFF")); setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(8), 0, dp(8), dp(6)) }
        })
        list.addView(chips(listOf("copy" to "Copy code", "share" to "Share"), "") {
            if (it == "copy") copy(code) else share("${th.name} — a Connectable/Eggiku theme: $code")
        })
        list.addView(Ui.text(this, "Codes work in both Connectable and Eggiku.", 12f, color = Ui.SOFT).apply { setPadding(dp(14), dp(2), dp(14), 0) })
        section(list, "USE A CODE")
        val field = EditText(this).apply {
            hint = "Paste an EGK1- code"; setText(stImport); typeface = Ui.typeface(false); setTextColor(Color.WHITE); setHintTextColor(Ui.SOFT)
        }
        list.addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(10), 0, dp(10), 0) })
        list.addView(chips(listOf("paste" to "Paste", "preview" to "Preview it"), "") {
            if (it == "paste") {
                val clip = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
                field.setText(clip)
            }
            stImport = field.text.toString()
            val t = ThemeCodec.decode(stImport)
            if (t == null) { if (it == "preview" || stImport.isNotBlank()) toast("That isn't a theme code") }
            else { stTheme = t; stImport = ""; toast("Previewing “${t.name}” · Keep it to use it"); showStudio(false) }
        })
    }

    // ============================================================ home screen

    /** Jump back in starts folded each time you come back to the home screen; tap its title to open it. */
    private var jumpOpen = false

    private fun showHome(on: Boolean) {
        val was = homeShown
        homeShown = on
        if (on && !was) jumpOpen = false
        gecko.visibility = if (on) View.INVISIBLE else View.VISIBLE
        main.removeCallbacks(bgTick)
        if (on) {
            refreshHome()
            if (!was) {
                if (homeWrap.visibility != View.VISIBLE) { homeWrap.visibility = View.VISIBLE; homeWrap.alpha = 0f }
                homeWrap.animate().alpha(1f).setDuration(200).withLayer().start()
                nextBackground(animate = false)
            } else scheduleBg()
        } else {
            if (was) homeWrap.animate().alpha(0f).setDuration(130).withLayer()
                .withEndAction { if (!homeShown) homeWrap.visibility = View.GONE }.start()
            if (glanceShown) { glanceShown = false; glance?.visibility = View.GONE; home.translationX = 0f; home.alpha = 1f }
        }
    }

    /** The home screen is what you're looking at (it may still be fading out when this turns false). */
    private var homeShown = false

    // ---- home background: your photos (rotating), a theme glow, or plain
    private val bgDir get() = File(filesDir, "home_bg").apply { mkdirs() }
    private fun bgPhotos() = (bgDir.listFiles()?.filter { it.name.endsWith(".jpg") } ?: emptyList()).sortedBy { it.name }

    private fun refreshHomeBackground() {
        if (homeShown) nextBackground(false) else applyHomeBackground()
        scheduleBg()
    }

    private fun applyHomeBackground() {
        if (!::homeWrap.isInitialized) return
        val th = Ui.theme
        if (privacyMode) {
            // private mode: black, with the shushing face, so it's obvious at a glance
            main.removeCallbacks(bgTick)
            homeBgA.animate().cancel(); homeBgB.animate().cancel()
            homeBgB.setImageDrawable(null); homeBgB.alpha = 0f
            homeBgA.alpha = 1f; homeBgA.scaleX = 1f; homeBgA.scaleY = 1f
            homeBgA.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            homeBgA.setPadding(dp(56), 0, dp(56), 0)
            homeBgA.setImageResource(R.drawable.private_shush)
            homeBgA.imageAlpha = 150
            homeBgA.background = android.graphics.drawable.ColorDrawable(Color.BLACK)
            homeScrim.background = null
            if (::homeFx.isInitialized) homeFx.kind = ""
            return
        }
        homeBgA.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        homeBgA.setPadding(0, 0, 0, 0); homeBgA.imageAlpha = 255
        val photos = liveHomeBg == "photos" && bgPhotos().isNotEmpty()
        if (!photos) {
            homeBgA.animate().cancel(); homeBgB.animate().cancel()
            homeBgA.setImageDrawable(null); homeBgB.setImageDrawable(null); homeBgB.alpha = 0f
            homeBgA.alpha = 1f; homeBgA.scaleX = 1f; homeBgA.scaleY = 1f
            homeBgA.background = if (liveHomeBg == "plain") null else glowDrawable(th)
        } else homeBgA.background = null
        // hero themes move behind the home screen (not over your own photos)
        if (::homeFx.isInitialized) homeFx.kind = if (photos) "" else th.effect
        // darken the top and bottom so text stays readable over photos
        homeScrim.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            if (photos) intArrayOf(0xB3000000.toInt(), 0x33000000, 0x40000000, 0xCC000000.toInt()) else intArrayOf(0, 0))
    }

    /** Soft blobs of the theme's colours, so the empty space isn't flat. */
    private fun glowDrawable(th: Theme): android.graphics.drawable.Drawable {
        fun blob(color: Int, cx: Float, cy: Float, r: Float) = android.graphics.drawable.GradientDrawable().apply {
            gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf((0x66 shl 24) or (color and 0xFFFFFF), (0x00 shl 24) or (color and 0xFFFFFF))
            setGradientCenter(cx, cy); gradientRadius = r * resources.displayMetrics.widthPixels
        }
        val base = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(th.bg, Theme.blend(th.bg, th.glassB, 0.5f), th.bg))
        return android.graphics.drawable.LayerDrawable(arrayOf(base,
            blob(th.accent, 0.15f, 0.12f, 0.9f), blob(th.glassB, 0.9f, 0.45f, 0.8f), blob(th.label, 0.3f, 0.95f, 0.85f)))
    }

    private fun scheduleBg() {
        main.removeCallbacks(bgTick)
        val secs = prefs.bgInterval
        if (secs > 0 && !privacyMode && liveHomeBg == "photos" && bgPhotos().size > 1 && homeShown)
            main.postDelayed(bgTick, secs * 1000L)
    }

    /** Cross-fades to the next photo with a slow drift, like a photo frame. */
    private fun nextBackground(animate: Boolean) {
        applyHomeBackground()
        val photos = bgPhotos()
        if (privacyMode || liveHomeBg != "photos" || photos.isEmpty()) return
        bgIndex = (bgIndex + 1) % photos.size
        val file = photos[bgIndex]
        Thread {
            val bmp = try {
                val o = android.graphics.BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 }
                android.graphics.BitmapFactory.decodeFile(file.path, o)?.also { it.prepareToDraw() }
            } catch (_: Throwable) { null }
            main.post {
                if (bmp == null || privacyMode || liveHomeBg != "photos" || !file.exists()) return@post
                val (front, back) = if (homeBgB.alpha > 0.5f) homeBgB to homeBgA else homeBgA to homeBgB
                back.setImageBitmap(bmp)
                fitPhoto(back, bmp, photoFocus(file.name))
                back.scaleX = 1f; back.scaleY = 1f
                val drift = (prefs.bgInterval.takeIf { it > 0 } ?: 20) * 1000L
                back.animate().scaleX(1.08f).scaleY(1.08f).setDuration(drift + 1500).setInterpolator(android.view.animation.LinearInterpolator()).start()
                if (animate) {
                    back.alpha = 0f
                    back.animate().alpha(1f).setDuration(1200).start()
                    front.animate().alpha(0f).setDuration(1200).start()
                } else { back.alpha = 1f; front.alpha = 0f }
                scheduleBg()
            }
        }.start()
    }

    private fun rotated(b: android.graphics.Bitmap, deg: Int): android.graphics.Bitmap =
        android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(deg.toFloat()) }, true)

    private val focusPrefs get() = getSharedPreferences("photo_focus", MODE_PRIVATE)
    /** 0 = keep the top in frame, 0.5 = middle, 1 = bottom */
    private fun photoFocus(name: String) = focusPrefs.getFloat(name, 0.5f)

    /** Fills the view like centre-crop, but keeps the chosen part of the photo in frame. */
    private fun fitPhoto(v: android.widget.ImageView, bmp: android.graphics.Bitmap, focus: Float) {
        v.scaleType = android.widget.ImageView.ScaleType.MATRIX
        fun apply() {
            val vw = v.width.toFloat().takeIf { it > 0 } ?: root.width.toFloat()
            val vh = v.height.toFloat().takeIf { it > 0 } ?: root.height.toFloat()
            if (vw <= 0 || vh <= 0) return
            val s = maxOf(vw / bmp.width, vh / bmp.height)
            val dx = (vw - bmp.width * s) / 2f
            val dy = (vh - bmp.height * s) * focus
            v.imageMatrix = android.graphics.Matrix().apply { setScale(s, s); postTranslate(dx, dy) }
            v.pivotX = vw / 2f; v.pivotY = vh * focus
        }
        apply(); v.post { apply() }
    }

    /** Rotate, re-frame or remove each home-screen photo. */
    private fun showPhotoManager() {
        showSheet("Home photos · ${bgPhotos().size}", "＋ Add" to { closeSheet(); pickBackgroundPhotos() }) { list ->
            list.addView(Ui.text(this, "↻ turns a photo · Top / Middle / Bottom picks what stays in frame", 12f, color = Ui.SOFT).apply { setPadding(dp(12), 0, dp(12), dp(8)) })
            val wide = (root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) >= dp(560)
            val per = if (wide) 3 else 2
            val w = (minOf(root.width - dp(16), dp(640)) - dp(40)) / per
            bgPhotos().chunked(per).forEach { chunk ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), dp(4), dp(6), dp(4)) }
                chunk.forEach { f ->
                    val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(w, WRAP_CONTENT).apply { marginEnd = dp(8) } }
                    val thumb = android.widget.ImageView(this).apply {
                        clipToOutline = true
                        outlineProvider = object : android.view.ViewOutlineProvider() {
                            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat()) }
                        }
                    }
                    val small = try {
                        android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 })
                    } catch (_: Throwable) { null }
                    if (small != null) { thumb.setImageBitmap(small); thumb.post { fitPhoto(thumb, small, photoFocus(f.name)) } }
                    cell.addView(thumb, LinearLayout.LayoutParams(MATCH_PARENT, (w * 1.15f).toInt()))
                    val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
                    fun tool(label: String, sel: Boolean = false, act: () -> Unit) = tools.addView(Ui.text(this, label, 13f, bold = true).apply {
                        gravity = Gravity.CENTER; background = if (sel) Ui.selectedChip(this@MainActivity, 12f) else Ui.chip(this@MainActivity, radiusDp = 12f)
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(4) }
                        setOnClickListener { act() }
                    })
                    tool("↻") {
                        Thread {
                            try {
                                val full = android.graphics.BitmapFactory.decodeFile(f.path)
                                val r = rotated(full, 90)
                                f.outputStream().use { r.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                            } catch (_: Throwable) { }
                            main.post { showPhotoManager(); if (homeShown) { bgIndex = (bgIndex - 1 + bgPhotos().size) % maxOf(1, bgPhotos().size); nextBackground(false) } }
                        }.start()
                    }
                    val fo = photoFocus(f.name)
                    tool("Top", fo == 0f) { focusPrefs.edit().putFloat(f.name, 0f).apply(); showPhotoManager() }
                    tool("Mid", fo == 0.5f) { focusPrefs.edit().putFloat(f.name, 0.5f).apply(); showPhotoManager() }
                    tool("Bot", fo == 1f) { focusPrefs.edit().putFloat(f.name, 1f).apply(); showPhotoManager() }
                    tool("×") { f.delete(); focusPrefs.edit().remove(f.name).apply(); if (bgPhotos().isEmpty()) { prefs.homeBg = "glow"; applyHomeBackground() }; showPhotoManager() }
                    cell.addView(tools)
                    row.addView(cell)
                }
                list.addView(row)
            }
        }
    }

    private var photoPickStudio: (() -> Unit)? = null

    private fun pickBackgroundPhotos() {
        photoPickStudio = studioRevert
        val max = try { minOf(40, MediaStore.getPickImagesMaxLimit()) } catch (_: Throwable) { 40 }
        val i = Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*").putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, max)
        try { startActivityForResult(i, REQ_BG) } catch (_: Exception) {
            try { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), REQ_BG) }
            catch (_: Exception) { photoPickStudio = null; toast("No photo picker found") }
        }
    }

    private fun savePickedPhotos(data: Intent, studio: (() -> Unit)?) {
        val uris = ArrayList<Uri>()
        data.clipData?.let { cd -> for (k in 0 until cd.itemCount) uris += cd.getItemAt(k).uri }
        data.data?.let { if (uris.isEmpty()) uris += it }
        if (uris.isEmpty()) return
        toast("Adding ${uris.size} photo${if (uris.size == 1) "" else "s"}…")
        Thread {
            var n = 0
            val longSide = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels).coerceAtMost(2200)
            uris.forEachIndexed { i, u ->
                try {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(u)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= longSide) sample *= 2
                    var bmp = contentResolver.openInputStream(u)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                    } ?: return@forEachIndexed
                    // phones store "which way is up" separately; apply it so nothing lands sideways
                    val deg = try {
                        contentResolver.openInputStream(u)?.use { s ->
                            when (android.media.ExifInterface(s).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                                android.media.ExifInterface.ORIENTATION_ROTATE_90, android.media.ExifInterface.ORIENTATION_TRANSPOSE -> 90
                                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                                android.media.ExifInterface.ORIENTATION_ROTATE_270, android.media.ExifInterface.ORIENTATION_TRANSVERSE -> 270
                                else -> 0
                            }
                        } ?: 0
                    } catch (_: Exception) { 0 }
                    if (deg != 0) bmp = rotated(bmp, deg)
                    File(bgDir, "p_${System.currentTimeMillis()}_$i.jpg").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, it) }
                    n++
                } catch (_: Exception) { }
            }
            main.post {
                if (n == 0) { toast("Couldn't add photos"); return@post }
                toast("Added $n photo${if (n == 1) "" else "s"}")
                if (studio == null) {
                    prefs.homeBg = "photos"; refreshHomeBackground()
                } else if (studioRevert === studio) {
                    stHomeBg = "photos"; refreshHomeBackground(); showStudio(false)
                }
            }
        }.start()
    }

    /** The home screen's sites and recent pages. Working these out means going through your whole history, so it happens off the main thread. */
    private class HomeData(val at: Int, val recent: List<Page>, val sites: List<Page>)
    private var homeData = HomeData(-1, emptyList(), emptyList())
    private var homeKey = ""
    private var homeBusy = -1

    private fun loadHomeData() {
        val at = history.version * 31 + bookmarks.version
        if (homeData.at == at || homeBusy == at) return
        homeBusy = at
        val past = history.items.take(3000); val marks = bookmarks.items.take(60)
        Find.pool.execute {
            val recent = past.asSequence().filter { !it.url.contains("/search?") }.distinctBy { it.site }.take(8).toList()
            val marked = marks.mapTo(HashSet()) { it.site }
            val most = past.groupBy { it.site }.filterKeys { it !in marked && it.isNotBlank() }.entries.sortedByDescending { it.value.size }.take(8)
                .map { (h, pages) -> Page("https://${plainHost(pages.first().url) ?: h}/", h) }
            val sites = (marks + most).distinctBy { it.site }.take(8)
            main.post { if (homeBusy == at) homeBusy = -1; homeData = HomeData(at, recent, sites); if (homeShown) refreshHome() }
        }
    }

    private fun refreshHome(force: Boolean = false) {
        if (!::homeCol.isInitialized) return
        loadHomeData()
        val w = rootW()
        val recent = homeData.recent; val allSites = homeData.sites
        // nothing on it would look different: leave it as it is, so a new tab is instant
        val key = listOf(w, Ui.theme, Ui.style, privacyMode, jumpOpen, java.time.LocalDate.now(), parked.items.size, allSites.map { it.url },
            recent.map { it.url }, if (jumpOpen) System.currentTimeMillis() / 60_000 else 0).hashCode().toString()
        if (!force && key == homeKey && homeCol.childCount > 0) return
        homeKey = key
        homeCol.removeAllViews()
        val colW = minOf(w - dp(32), dp(720))
        fun add(v: View, top: Int = 0) = homeCol.addView(v, LinearLayout.LayoutParams(colW, WRAP_CONTENT).apply { topMargin = top; gravity = Gravity.CENTER_HORIZONTAL })

        // ---- top: clock + date on the left, glance shortcut (the photo gets the upper half)
        val top = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        top.addView(android.widget.TextClock(this).apply {
            format12Hour = "h:mm"; format24Hour = "H:mm"; textSize = 60f; typeface = Ui.typeface(true); setTextColor(Color.WHITE)
            setShadowLayer(14f, 0f, 2f, Color.parseColor("#99000000")); includeFontPadding = false
        })
        top.addView(Ui.text(this, java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d")), 16f, bold = true).apply { setPadding(dp(2), dp(8), 0, 0) })
        top.addView(Ui.text(this, "At a glance  ›", 14f, bold = true).apply {
            background = Ui.glass(this@MainActivity, 18f, 0xE8); setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(14) }
            setOnClickListener { showGlance(true) }; Ui.squish(this)
        })
        add(top)

        // pushes everything below into the thumb zone
        homeCol.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f).apply { topMargin = dp(24) })

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // ---- jump back in: page cards
        if (recent.isNotEmpty()) {
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(2), dp(10)) }
            val jumpLabel = Ui.text(this, (if (jumpOpen) "▾  " else "▸  ") + "JUMP BACK IN · ${recent.size}", 12.5f, bold = true, color = Ui.LABEL).apply {
                letterSpacing = 0.25f; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                setPadding(0, dp(8), 0, dp(8)); isClickable = true
            }
            head.addView(jumpLabel)
            if (parked.items.isNotEmpty()) head.addView(Ui.text(this, "⏸ Later · ${parked.items.size}", 13f, bold = true).apply {
                background = Ui.chip(this@MainActivity); setPadding(dp(12), dp(7), dp(12), dp(7))
                setOnClickListener { showParked() }
            })
            bottom.addView(head)
            val wide = colW >= dp(520)
            val cardW = if (wide) (colW - dp(24)) / 3 else ((colW - dp(12)) / 2.25f).toInt()
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun cards() { if (row.childCount == 0) recent.forEachIndexed { i, p ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; isClickable = true
                    background = Ui.glass(this@MainActivity, 22f, 0xF0); clipToOutline = true
                    layoutParams = LinearLayout.LayoutParams(cardW, WRAP_CONTENT).apply { if (i > 0) marginStart = dp(12) }
                    setOnClickListener { load(p.url) }
                }
                val thumbH = dp(104)
                val pic = FrameLayout(this).apply { setBackgroundColor(Theme.blend(Ui.theme.glassA, Ui.theme.accent, 0.18f)) }
                card.addView(pic, LinearLayout.LayoutParams(MATCH_PARENT, thumbH))
                val f = File(thumbDir, "t${(p.url.hashCode().toLong() and 0xffffffffL)}.webp")
                thumbPool.execute {
                    val bmp = try { if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path) else null } catch (_: Throwable) { null }
                    main.post {
                        if (bmp == null) pic.addView(Ui.siteBubble(this, p.url, 48, fetch = true), FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
                        else pic.addView(android.widget.ImageView(this).apply {
                            scaleType = android.widget.ImageView.ScaleType.MATRIX; setImageBitmap(bmp)
                            val s = cardW.toFloat() / bmp.width
                            imageMatrix = android.graphics.Matrix().apply { setScale(s, s) }
                            alpha = 0f; animate().alpha(1f).setDuration(140).start()
                        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    }
                }
                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(9), dp(12), dp(11)) }
                info.addView(Ui.text(this, p.label, 14.5f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                info.addView(Ui.text(this, "${host(p.url)} · ${ago(p.time)}", 12f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                card.addView(info)
                Ui.squish(card)
                row.addView(card)
            } }
            if (jumpOpen) cards()
            val hs = android.widget.HorizontalScrollView(this).apply { addView(row); isHorizontalScrollBarEnabled = false; clipToPadding = false }
            cardsRow = hs
            hs.visibility = if (jumpOpen) View.VISIBLE else View.GONE
            jumpLabel.setOnClickListener {
                jumpOpen = !jumpOpen
                if (jumpOpen) cards()
                jumpLabel.text = (if (jumpOpen) "▾  " else "▸  ") + "JUMP BACK IN · ${recent.size}"
                TransitionManager.beginDelayedTransition(homeWrap, ChangeBounds().apply { duration = 260; interpolator = Ui.softBounce })
                hs.visibility = if (jumpOpen) View.VISIBLE else View.GONE
            }
            bottom.addView(hs)
        } else cardsRow = null

        // ---- shortcuts: one row of circles
        val perRow = if (colW >= dp(520)) 6 else 5
        val sites = allSites.take(perRow - 1)
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = Ui.glass(this@MainActivity, 26f, 0xEC)
            setPadding(dp(6), dp(14), dp(6), dp(12))
        }
        sites.forEach { p ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isClickable = true
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                setOnClickListener { load(p.url) }
            }
            cell.addView(Ui.siteBubble(this, p.url, 50, fetch = true))
            cell.addView(Ui.text(this, host(p.url).substringBefore('.').take(12), 12f, color = Ui.SOFT).apply {
                gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(2), dp(6), dp(2), 0)
            })
            Ui.squish(cell); strip.addView(cell)
        }
        val addCell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isClickable = true
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            setOnClickListener { showBookmarks() }
        }
        addCell.addView(Ui.text(this, "★", 20f, bold = true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(50), dp(50))
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setStroke(dp(1), Color.parseColor("#99FFF1DC")) }
        })
        addCell.addView(Ui.text(this, "Bookmarks", 12f, color = Ui.SOFT).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
        Ui.squish(addCell); strip.addView(addCell)
        repeat(maxOf(0, perRow - 1 - sites.size)) { strip.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
        bottom.addView(strip, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14) })

        if (recent.isEmpty() && bookmarks.items.isEmpty()) {
            bottom.addView(Ui.text(this, "Tip: ⋯ › Import brings in your Edge or Chrome bookmarks. Swipe up on the bar for your tabs, or left for your glance page.", 13f, color = Ui.SOFT)
                .apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(14), dp(12), 0) })
        }
        add(bottom)
    }

    // ============================================================ at a glance (swipe left from home)

    private var cardsRow: View? = null
    private var glance: FrameLayout? = null
    private var glanceShown = false

    private fun showGlance(on: Boolean) {
        val g = glance ?: return
        if (on == glanceShown) return
        glanceShown = on
        val w = homeWrap.width.toFloat().takeIf { it > 0 } ?: resources.displayMetrics.widthPixels.toFloat()
        if (on) {
            refreshGlance(fetch = true)
            g.visibility = View.VISIBLE; g.translationX = w
            g.animate().translationX(0f).setDuration(320).setInterpolator(Ui.softBounce).withLayer().start()
            home.animate().translationX(-w * 0.25f).alpha(0f).setDuration(260).withLayer().start()
        } else {
            g.animate().translationX(w).setDuration(240).withLayer().withEndAction { g.visibility = View.GONE }.start()
            home.animate().translationX(0f).alpha(1f).setDuration(280).withLayer().start()
        }
    }

    private fun buildGlance() {
        val g = FrameLayout(this).apply { visibility = View.GONE }
        homeWrap.addView(g, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        glance = g
        // swipe left on home → glance, swipe right on glance → home
        homeWrap.setOnTouchListener(null)
    }

    private fun glanceCard(title: String, action: Pair<String, () -> Unit>? = null): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Ui.glass(this@MainActivity, 24f, 0xF0)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(this, title, 12.5f, bold = true, color = Ui.LABEL).apply { letterSpacing = 0.25f; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) })
        if (action != null) head.addView(Ui.text(this, action.first, 13f, bold = true).apply {
            background = Ui.chip(this@MainActivity); setPadding(dp(12), dp(7), dp(12), dp(7)); setOnClickListener { action.second() }
        })
        card.addView(head)
        return card
    }

    private fun glanceLine(card: LinearLayout, title: String, sub: String = "", onClick: (() -> Unit)? = null) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0)
            if (onClick != null) { isClickable = true; setOnClickListener { onClick() } }
        }
        r.addView(Ui.text(this, title, 15.5f, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        if (sub.isNotBlank()) r.addView(Ui.text(this, sub, 13f, color = Ui.SOFT).apply { maxLines = 4; ellipsize = TextUtils.TruncateAt.END })
        card.addView(r)
    }

    private fun glanceButton(card: LinearLayout, label: String, act: () -> Unit) {
        card.addView(Ui.text(this, label, 14f, bold = true).apply {
            background = Ui.selectedChip(this@MainActivity); setPadding(dp(16), dp(11), dp(16), dp(11)); gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(12) }
            setOnClickListener { act() }; Ui.squish(this)
        })
    }

    private var glanceWeather: GlanceWeather.W? = null

    private fun shortTime(ms: Long): String {
        val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
        val h = if (t.hour % 12 == 0) 12 else t.hour % 12
        val ap = if (t.hour < 12) "a" else "p"
        return if (t.minute == 0) "$h$ap" else "$h:${"%02d".format(t.minute)}$ap"
    }

    private fun dayName(ms: Long): String {
        val d = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val today = java.time.LocalDate.now()
        return when (d) {
            today -> "Today"; today.plusDays(1) -> "Tomorrow"
            else -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEE MMM d"))
        }
    }

    private fun workEntries(): List<GEntry> = try {
        val a = org.json.JSONArray(prefs.workCache)
        List(a.length()) { a.getJSONObject(it).let { o -> GEntry(o.optString("t"), o.optLong("s"), o.optLong("e"), o.optBoolean("a"), o.optString("p")) } }
            .filter { it.end > System.currentTimeMillis() }
    } catch (_: Exception) { emptyList() }

    private fun refreshGlance(fetch: Boolean) {
        val g = glance ?: return
        g.removeAllViews()
        g.setBackgroundColor((0xCC shl 24) or (Ui.theme.bg and 0xFFFFFF))
        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val colW = minOf(w - dp(32), dp(900))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, statusInset + dp(56), 0, navInset + dp(100)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        titles.addView(Ui.text(this, "At a glance", 28f, bold = true))
        titles.addView(Ui.text(this, java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d")), 14f, color = Ui.SOFT))
        head.addView(titles)
        head.addView(Ui.text(this, "‹ Home", 14f, bold = true).apply {
            background = Ui.glass(this@MainActivity, 18f, 0xE8); setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener { showGlance(false) }; Ui.squish(this)
        })
        col.addView(head, LinearLayout.LayoutParams(colW, WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(16) })

        val cards = ArrayList<View>()

        // Duet
        run {
            val c = glanceCard("CLAUDE DUET", if (DuetListener.items(this).isNotEmpty()) "Clear" to { DuetListener.clear(this); refreshGlance(false) } else null)
            if (!DuetListener.enabled(this)) {
                glanceLine(c, "See Duet's briefs and alerts here", "Turn on notification access for Connectable. It only keeps notifications from Claude Duet.")
                glanceButton(c, "Turn on") {
                    try { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Exception) { toast("Open Settings › Notifications › Device & app notifications") }
                }
            } else {
                val items = DuetListener.items(this)
                if (items.isEmpty()) glanceLine(c, "Nothing from Duet yet", "Its next brief or alert will show up here.")
                items.take(3).forEach { glanceLine(c, it.title.ifBlank { "Duet" }, (it.text + "\n" + ago(it.time)).trim()) }
            }
            glanceButton(c, "Open Duet") {
                val pkg = DuetListener.findApp(this)
                val i = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
                if (i != null) startActivity(i) else { showGlance(false); newTab("https://claude.ai", select = true) }
            }
            cards += c
        }

        // News for you
        run {
            val c = glanceCard("FOR YOU", "Topics" to { editNewsTopics() })
            val items = News.cached(this)
            if (items.isEmpty()) glanceLine(c, "Gathering headlines…", News.topics(this).joinToString(" · "))
            // a mix: newest first, at most 2 per topic in the short list
            val perTopic = HashMap<String, Int>()
            items.filter { (perTopic.merge(it.topic, 1, Int::plus) ?: 0) <= 2 }.take(6).forEach { n ->
                glanceLine(c, n.title, listOf(n.source, ago(n.time), n.topic).filter { it.isNotBlank() }.joinToString(" · ")) {
                    showGlance(false); newTab(n.url, select = true)
                }
            }
            cards += c
        }

        // Work
        run {
            val c = glanceCard("WORK", "Link" to { askIcsLink() })
            if (prefs.icsUrl.isBlank()) {
                glanceLine(c, "Add your work calendar", "Paste the same iCloud link Eggclock uses (Calendar › ⓘ › Public Calendar › Share Link).")
                glanceButton(c, "Add link") { askIcsLink() }
            } else {
                val shifts = workEntries()
                if (shifts.isEmpty()) glanceLine(c, "No upcoming shifts", "")
                shifts.take(3).forEach { e ->
                    val now = System.currentTimeMillis()
                    glanceLine(c, if (e.start <= now) "Now · until ${shortTime(e.end)}" else dayName(e.start),
                        if (e.allDay) "All day" else "${shortTime(e.start)}–${shortTime(e.end)}" + (if (e.title.isNotBlank() && !e.title.equals("work", true)) " · ${e.title}" else ""))
                }
            }
            cards += c
        }

        // Movies
        run {
            val c = glanceCard("MOVIES")
            if (!Movies.hasPermission(this)) {
                glanceLine(c, "Your AMC reservations", "Allow calendar access to show the tickets the AMC app adds.")
                glanceButton(c, "Allow calendar") { requestPermissions(arrayOf(android.Manifest.permission.READ_CALENDAR), REQ_CAL) }
            } else {
                val m = Movies.load(this)
                if (m.isEmpty()) glanceLine(c, "No reservations yet", "")
                m.take(3).forEach { e ->
                    glanceLine(c, e.title, listOf("${dayName(e.start)} ${shortTime(e.start)}", e.place, if (e.seats.isNotBlank()) "Seats ${e.seats}" else "")
                        .filter { it.isNotBlank() }.joinToString(" · ")) {
                        try { startActivity(Movies.openIntent(e.eventId, e.start, e.end)) } catch (_: Exception) { }
                    }
                }
            }
            cards += c
        }

        // Weather
        run {
            val c = glanceCard("WEATHER")
            val wx = glanceWeather
            if (wx == null) glanceLine(c, "Checking…", "")
            else { glanceLine(c, wx.now, "Today · ${wx.today}"); glanceLine(c, "Tomorrow", wx.tomorrow) }
            cards += c
        }

        // Parked + downloads
        run {
            val c = glanceCard("PARKED & DOWNLOADS", "Downloads" to {
                showDownloads()
            })
            if (parked.items.isEmpty()) glanceLine(c, "Nothing in Later", "Swipe a tab sideways in the tab view to save it for later.")
            parked.items.take(3).forEach { p -> glanceLine(c, p.label, "${host(p.url)} · saved ${ago(p.time)}") { showGlance(false); parked.remove(p.url); active?.title = p.title; load(p.url) } }
            cards += c
        }

        // two columns when unfolded
        val twoCol = colW >= dp(600)
        if (twoCol) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cards.forEachIndexed { i, v -> (if (i % 2 == 0) left else right).addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(14) }) }
            row.addView(left, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(7) })
            row.addView(right, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(7) })
            col.addView(row, LinearLayout.LayoutParams(colW, WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL })
        } else cards.forEach { v -> col.addView(v, LinearLayout.LayoutParams(colW, WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) }) }

        g.addView(ScrollView(this).apply { addView(col); isVerticalScrollBarEnabled = false }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        if (fetch) Thread {
            val wx = GlanceWeather.fetch(this)
            try { News.refresh(this) } catch (_: Exception) { }
            val url = prefs.icsUrl
            if (url.isNotBlank()) try {
                val list = Ics.parse(Ics.fetch(url))
                val a = org.json.JSONArray()
                list.forEach { e -> a.put(org.json.JSONObject().put("t", e.title).put("s", e.start).put("e", e.end).put("a", e.allDay).put("p", e.place)) }
                prefs.workCache = a.toString()
            } catch (_: Exception) { }
            main.post { if (wx != null) glanceWeather = wx; if (glanceShown) refreshGlance(false) }
        }.start()
    }

    private fun editNewsTopics() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(6), dp(20), 0) }
        val topics = News.topics(this).toMutableList()
        val listView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun redraw() {
            listView.removeAllViews()
            topics.forEach { t ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
                r.addView(Ui.text(this, t, 15f).apply { layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) })
                r.addView(Ui.text(this, "×", 20f, bold = true).apply {
                    gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                    setOnClickListener { topics.remove(t); redraw() }
                })
                listView.addView(r)
            }
        }
        redraw()
        box.addView(listView)
        val field = EditText(this).apply { hint = "Add a topic (e.g. Nintendo, NC State)"; isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_DONE }
        field.setOnEditorActionListener { _, _, _ -> val t = field.text.toString().trim(); if (t.isNotBlank()) { topics += t; field.setText(""); redraw() }; true }
        box.addView(field)
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("News topics").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                val extra = field.text.toString().trim(); if (extra.isNotBlank()) topics += extra
                News.setTopics(this, topics.distinct()); toast("Updating headlines…")
                Thread { News.refresh(this, force = true); main.post { if (glanceShown) refreshGlance(false) } }.start()
            }
            .setNeutralButton("Reset") { _, _ -> News.setTopics(this, News.defaultTopics); Thread { News.refresh(this, force = true); main.post { if (glanceShown) refreshGlance(false) } }.start() }
            .setNegativeButton("Cancel", null).create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA))
        d.show()
    }

    // ============================================================ passwords (Android autofill)

    /** Which app fills passwords on this phone (Android's autofill service), by name; null if none. */
    private fun passwordPackage(): String? = try { getSystemService(android.view.autofill.AutofillManager::class.java)?.autofillServiceComponentName?.packageName } catch (_: Exception) { null }

    private fun passwordService(): String? = passwordPackage()?.let { p ->
        if (p == "com.google.android.gms") "Google Password Manager"
        else try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() } catch (_: Exception) { "Your password app" }
    }

    /** Android's own page for picking a password app. */
    private fun pickPasswordService() {
        val tries = buildList {
            if (android.os.Build.VERSION.SDK_INT >= 34) add(Intent(android.provider.Settings.ACTION_CREDENTIAL_PROVIDER))
            add(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:$packageName")))
            add(Intent(android.provider.Settings.ACTION_SETTINGS))
        }
        for (i in tries) { try { startActivity(i); return } catch (_: Exception) { } }
    }

    // ============================================================ autofill (My info)

    private var fillStrip: View? = null
    private var fillSession: GeckoSession? = null
    private var geckoFill: Triple<GeckoSession, GeckoSession.PromptDelegate.AutocompleteRequest<org.mozilla.geckoview.Autocomplete.AddressSelectOption>,
        GeckoResult<GeckoSession.PromptDelegate.PromptResponse>>? = null
    private var fillMutedFor: String? = null
    private var lastIme = 0
    private val hideFillLater = Runnable { fillSession = null; if (geckoFill == null && loginFill == null) hideFillStrip() }

    /** The page has a sign-in box in focus, and these are the sign-ins that fit it. */
    private class LoginFill(val s: GeckoSession, val req: GeckoSession.PromptDelegate.AutocompleteRequest<org.mozilla.geckoview.Autocomplete.LoginSelectOption>,
                            val r: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>, val list: List<Logins.Login>)
    private var loginFill: LoginFill? = null
    /** Your fingerprint is being asked for, which hides the keyboard for a moment: keep the strip and the request alive. */
    private var askingOwner = false
    /** Picked and unlocked, but the page let go of its box meanwhile: goes in when it asks again. */
    private var loginNext: Pair<String, Long>? = null

    fun loginGecko(s: GeckoSession, req: GeckoSession.PromptDelegate.AutocompleteRequest<org.mozilla.geckoview.Autocomplete.LoginSelectOption>, r: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>) {
        dropLogin()
        val list = req.options.mapNotNull { Logins.byId(it.value.guid) }.distinctBy { it.id }.sortedByDescending { it.used }
        if (list.isEmpty() || s !== active?.session || (fillMutedFor != null && fillMutedFor == host(currentUrl()))) { r.complete(req.dismiss()); return }
        loginFill = LoginFill(s, req, r, list)
        main.removeCallbacks(hideFillLater)
        val next = loginNext; loginNext = null
        list.firstOrNull { it.id == next?.first && android.os.SystemClock.elapsedRealtime() - next!!.second < 20_000 }?.let { finishLogin(it); return }
        showFillStrip()
    }

    fun loginGeckoGone(req: GeckoSession.PromptDelegate.AutocompleteRequest<*>) {
        if (loginFill?.req !== req) return
        loginFill = null
        if (fillSession == null && geckoFill == null && !askingOwner) hideFillStrip()
    }

    private fun dropLogin() { val l = loginFill ?: return; loginFill = null; try { l.r.complete(l.req.dismiss()) } catch (_: Exception) { } }

    private fun doLogin(l: Logins.Login) {
        if (!Logins.locked(prefs.loginLock)) { finishLogin(l); return }
        askingOwner = true
        askOwner("Sign in to ${l.site}", l.user.ifBlank { "Fill your password" }, onNo = { askingOwner = false }) { askingOwner = false; Logins.unlocked(); finishLogin(l) }
    }

    /** The only place a real password goes to a page: you tapped this sign-in, on this page. */
    private fun finishLogin(l: Logins.Login) {
        val f = loginFill
        if (f == null) { loginNext = l.id to android.os.SystemClock.elapsedRealtime(); hideFillStrip(); toast("Tap the box again to fill it"); return }
        loginFill = null
        try { f.r.complete(f.req.confirm(org.mozilla.geckoview.Autocomplete.LoginSelectOption(Autofill.entry(l, l.pass)))) } catch (_: Exception) { }
        Logins.markUsed(l.id)
        hideFillStrip()
    }

    private var loginCard: View? = null
    private fun dropLoginCard() { loginCard?.let { v -> loginCard = null; v.animate().alpha(0f).translationY(dp(12).toFloat()).setDuration(160).withEndAction { root.removeView(v) }.start() } }

    /** After you sign in somewhere: a small card asks whether to remember it. It never gets in the way of the page. */
    fun offerLogin(s: GeckoSession, origin: String, user: String, pass: String) {
        val t = tabs.firstOrNull { it.session === s } ?: return
        if (t.private || !prefs.rememberLogins || pass.isBlank() || pass == Logins.HIDDEN || Logins.isNever(origin)) return
        if (Logins.knows(origin, user, pass)) return
        val update = Logins.forDomain(host(origin)).any { it.user == user }
        loginCard?.let { root.removeView(it) }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true; background = Ui.glass(this@MainActivity, 26f, 0xFA); elevation = dp(18).toFloat(); setPadding(dp(18), dp(16), dp(12), dp(12))
        }
        card.addView(Ui.text(this, "🔑  " + if (update) "Update this password?" else "Remember this sign-in?", 16f, bold = true))
        card.addView(Ui.text(this, listOf(user, host(origin)).filter { it.isNotBlank() }.joinToString(" · "), 13.5f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; setPadding(0, dp(4), dp(6), dp(12)) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        fun b(label: String, strong: Boolean, act: () -> Unit) = row.addView(Ui.text(this, label, 14f, bold = true, color = if (strong) Ui.theme.bg else Ui.TEXT).apply {
            gravity = Gravity.CENTER; background = Ui.chip(this@MainActivity, if (strong) Ui.ACCENT else Color.parseColor("#2EFFF1DC"), 20f); setPadding(dp(16), 0, dp(16), 0)
            if (strong) setShadowLayer(0f, 0f, 0f, 0)
            setOnClickListener { dropLoginCard(); act() }; Ui.squish(this)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, dp(42)).apply { marginStart = dp(8) })
        if (!update) b("Never here", false) { Logins.setNever(origin); toast("Won't ask on ${host(origin)} again") }
        b("Not now", false) { }
        b(if (update) "Update" else "Remember", true) { toast(if (Logins.save(origin, user, pass)) "Next time it's one tap" else "Couldn't save it") }
        card.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(card, FrameLayout.LayoutParams(minOf(rootW() - dp(20), dp(460)), WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = clearOfBar(dp(150)) })
        loginCard = card
        card.alpha = 0f; card.translationY = dp(18).toFloat()
        card.animate().alpha(1f).translationY(0f).setDuration(280).setInterpolator(Ui.softBounce).start()
        main.postDelayed({ if (loginCard === card) dropLoginCard() }, 20_000)
    }

    /** Your remembered sign-ins. Opening the list always asks for your fingerprint. */
    private fun showLogins(ask: Boolean = true) {
        if (ask) { askOwner("Your sign-ins", "Unlock the list") { showLogins(false) }; return }
        val back = { showSettingsCat("autofill") }
        showPages("Sign-ins", { Logins.all().sortedBy { it.site }.map { Page(it.origin + "#" + it.id, it.user.ifBlank { "No username" }, it.used) } }, "None yet. After you sign in somewhere, Connectable offers to remember it.",
            "Tap for options · swipe to delete", { it.site }, action = "‹ Settings" to back, onHold = null, keep = null, chips = null,
            onOpen = { p -> Logins.byId(p.url.substringAfterLast('#'))?.let { l -> glassMenu("${l.user.ifBlank { "No username" }} · ${l.site}", listOf(
                "Open ${l.site}" to { closeSheet(); newTab(l.origin, select = true); Unit },
                "Copy username" to { copy(l.user) },
                "Copy password" to { copySecret(l.pass) },
                "Delete" to { Logins.delete(l.id); showLogins(false) })) } },
            onDelete = { p -> Logins.delete(p.url.substringAfterLast('#')) })
    }

    /** Copied without showing up in the clipboard preview or its history. */
    private fun copySecret(s: String) {
        val clip = ClipData.newPlainText("password", s).apply { description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) } }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip); toast("Password copied")
    }

    private fun askOwner(title: String, sub: String, onNo: () -> Unit = {}, onOk: () -> Unit) {
        val auth = android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK or android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (getSystemService(android.hardware.biometrics.BiometricManager::class.java).canAuthenticate(auth) != android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) {
            onNo(); toast("Set up a fingerprint, face or screen lock first"); return
        }
        android.hardware.biometrics.BiometricPrompt.Builder(this).setTitle(title).setSubtitle(sub).setAllowedAuthenticators(auth).setConfirmationRequired(false).build()
            .authenticate(android.os.CancellationSignal(), mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) { onOk() }
                override fun onAuthenticationError(code: Int, why: CharSequence?) { onNo() }
            })
    }

    /** A name / email / address box on the page got focus. */
    private fun autofillFocus(s: GeckoSession) {
        if (s !== active?.session || !Autofill.enabled) return
        if (fillMutedFor != null && fillMutedFor == host(currentUrl())) return
        main.removeCallbacks(hideFillLater)
        fillSession = s
        showFillStrip()
    }

    private fun autofillBlur(s: GeckoSession) {
        if (s !== fillSession) return
        main.removeCallbacks(hideFillLater)
        main.postDelayed(hideFillLater, 350)
    }

    /** Gecko's own form detection wants a profile picked. */
    fun autofillGecko(s: GeckoSession,
                      req: GeckoSession.PromptDelegate.AutocompleteRequest<org.mozilla.geckoview.Autocomplete.AddressSelectOption>,
                      r: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>) {
        geckoFill?.let { (_, q, res) -> try { res.complete(q.dismiss()) } catch (_: Exception) { } }
        geckoFill = Triple(s, req, r)
        if (s !== active?.session || (fillMutedFor != null && fillMutedFor == host(currentUrl()))) { dropGeckoFill(); return }
        main.removeCallbacks(hideFillLater)
        showFillStrip()
    }

    fun autofillGeckoGone(req: GeckoSession.PromptDelegate.AutocompleteRequest<*>) {
        if (geckoFill?.second !== req) return
        geckoFill = null
        if (fillSession == null) hideFillStrip()
    }

    private fun dropGeckoFill() {
        val g = geckoFill ?: return
        geckoFill = null
        try { g.third.complete(g.second.dismiss()) } catch (_: Exception) { }
    }

    private fun hideFillStrip() {
        if (askingOwner) return
        main.removeCallbacks(hideFillLater)
        dropGeckoFill(); dropLogin()
        fillSession = null
        val v = fillStrip ?: return
        fillStrip = null
        v.animate().alpha(0f).translationY(dp(12).toFloat()).setDuration(140).withEndAction { root.removeView(v) }.start()
    }

    private fun showFillStrip(animate: Boolean = true) {
        val profiles = Autofill.profiles().filter { !it.isEmpty }
        fillStrip?.let { root.removeView(it) }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(5), dp(6), dp(5))
        }
        fun chip(label: String, strong: Boolean, onTap: () -> Unit) = Ui.text(this, label, 14f, bold = strong).apply {
            background = if (strong) Ui.selectedChip(this@MainActivity) else Ui.chip(this@MainActivity)
            setPadding(dp(14), dp(9), dp(14), dp(9)); maxLines = 1
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) }
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); onTap() }
            Ui.squish(this)
        }
        val signIns = loginFill?.list.orEmpty()
        signIns.take(5).forEachIndexed { i, l -> row.addView(chip("🔑 " + l.user.ifBlank { l.site }, i == 0) { doLogin(l) }) }
        if (signIns.isNotEmpty() && fillSession == null && geckoFill == null) {
            // a sign-in box: your address and phone have no business here
        } else if (profiles.isEmpty()) {
            row.addView(chip("✨ Set up autofill", signIns.isEmpty()) { hideFillStrip(); editProfile(null) })
        } else {
            profiles.take(4).forEachIndexed { i, p ->
                val label = if (profiles.size == 1) "✨ Fill my info" else "✨ ${p.label}"
                row.addView(chip(label, i == 0 && signIns.isEmpty()) { doFill(p) })
            }
            row.addView(chip("✎", false) { hideFillStrip(); showAutofill() })
        }
        row.addView(chip("×", false) { fillMutedFor = host(currentUrl()); hideFillStrip() })
        val strip = android.widget.HorizontalScrollView(this).apply {
            addView(row); isHorizontalScrollBarEnabled = false
            background = Ui.glass(this@MainActivity, 24f, 0xF4)
            elevation = dp(12).toFloat()
            if (animate) { alpha = 0f; translationY = dp(12).toFloat() }
        }
        root.addView(strip, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = clearOfBar(dp(50))
            leftMargin = dp(10); rightMargin = dp(10)
        })
        if (animate) strip.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(Ui.softBounce).start()
        fillStrip = strip
    }

    private fun doFill(p: Autofill.Profile) {
        val s = fillSession ?: geckoFill?.first ?: active?.session
        val g = geckoFill
        val opt = g?.second?.options?.firstOrNull { it.value.guid == p.id }
        if (g != null && opt != null) {
            geckoFill = null
            try { g.third.complete(g.second.confirm(opt)) } catch (_: Exception) { }
        }
        hideFillStrip()
        if (s == null) return
        // Gecko handles full address forms; the page filler catches what it skips (short sign-ups etc.)
        main.postDelayed({
            Autofill.fill(s, p) { n -> main.post { if (n > 0) toast("Filled $n box${if (n == 1) "" else "es"}") else if (opt == null) toast("Nothing here to fill") } }
        }, if (opt != null) 200 else 0)
    }

    /** The list of saved profiles. */
    private fun showAutofill() {
        showSheet("✨ My info", action = "＋ Add" to { editProfile(null) }) { list ->
            val profiles = Autofill.profiles()
            if (profiles.isEmpty()) {
                list.addView(Ui.text(this, "Save your name, email, phone and address once. When you tap into a form, a ✨ Fill my info button pops up above the keyboard.", 14f, color = Ui.SOFT).apply {
                    setPadding(dp(14), dp(6), dp(14), dp(10))
                })
                list.addView(chips(listOf("add" to "＋ Add my info"), "add") { editProfile(null) })
                return@showSheet
            }
            profiles.forEach { p ->
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Ui.chip(this@MainActivity, radiusDp = 20f)
                    setPadding(dp(16), dp(12), dp(16), dp(12)); isClickable = true
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(6), dp(4), dp(6), dp(4)) }
                    setOnClickListener { editProfile(p) }
                }
                r.addView(Ui.text(this, p.label, 16f, bold = true))
                if (p.summary.isNotBlank()) r.addView(Ui.text(this, p.summary, 13f, color = Ui.SOFT).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                Ui.squish(r)
                list.addView(r)
            }
            list.addView(Ui.text(this, "Kept only on this phone. Sites you send an address to can offer to save it here too.", 12.5f, color = Ui.SOFT).apply {
                setPadding(dp(14), dp(10), dp(14), dp(4))
            })
        }
    }

    private fun editProfile(existing: Autofill.Profile?) {
        val p = existing?.copy() ?: Autofill.Profile()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), 0) }
        fun field(hint: String, value: String, type: Int, half: LinearLayout? = null): EditText {
            val e = EditText(this).apply {
                this.hint = hint; setText(value); isSingleLine = true
                inputType = type; imeOptions = EditorInfo.IME_ACTION_NEXT
            }
            if (half != null) half.addView(e, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) else box.addView(e)
            return e
        }
        fun pair(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }.also { box.addView(it) }
        val words = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        val names = pair()
        val first = field("First name", p.first, words or InputType.TYPE_TEXT_VARIATION_PERSON_NAME, names)
        val last = field("Last name", p.last, words or InputType.TYPE_TEXT_VARIATION_PERSON_NAME, names)
        val email = field("Email", p.email, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val phone = field("Phone", p.phone, InputType.TYPE_CLASS_PHONE)
        val street = field("Street address", p.street, words or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS)
        val apt = field("Apt, suite, unit (optional)", p.apt, words)
        val cityRow = pair()
        val city = field("City", p.city, words, cityRow)
        val state = field("State", p.state, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, cityRow)
        (state.layoutParams as LinearLayout.LayoutParams).weight = 0.45f
        val zipRow = pair()
        val zip = field("ZIP", p.zip, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED, zipRow)
        val country = field("Country", p.country, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, zipRow)
        val org = field("Company (optional)", p.org, words)
        org.imeOptions = EditorInfo.IME_ACTION_DONE
        zip.keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789-")

        val b = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (existing == null) "Add my info" else "Edit info")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                p.first = first.text.toString().trim(); p.last = last.text.toString().trim()
                p.email = email.text.toString().trim(); p.phone = phone.text.toString().trim()
                p.street = street.text.toString().trim(); p.apt = apt.text.toString().trim()
                p.city = city.text.toString().trim(); p.state = state.text.toString().trim().let { if (it.length == 2) it.uppercase() else it }
                p.zip = zip.text.toString().trim(); p.country = country.text.toString().trim().ifBlank { "US" }.uppercase()
                p.org = org.text.toString().trim()
                if (p.isEmpty) { toast("Nothing to save"); return@setPositiveButton }
                if (existing == null && Autofill.load().isEmpty()) p.lastUsed = System.currentTimeMillis()
                Autofill.upsert(p)
                fillMutedFor = null
                toast("Saved · tap into any form to fill it")
                if (sheet != null) showAutofill()
            }
            .setNegativeButton("Cancel", null)
        if (existing != null) b.setNeutralButton("Delete") { _, _ ->
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Delete ${existing.label}?")
                .setPositiveButton("Delete") { _, _ -> Autofill.delete(existing.id); if (sheet != null) showAutofill() }
                .setNegativeButton("Cancel", null).create().apply { window?.setBackgroundDrawable(Ui.glass(this@MainActivity, 26f, 0xFA)) }.show()
        }
        val d = b.create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA))
        d.show()
    }

    private fun askIcsLink() {
        val field = EditText(this).apply { setText(prefs.icsUrl); hint = "webcal://p00-caldav.icloud.com/…"; isSingleLine = true }
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Work calendar link")
            .setMessage("On your iPhone: Calendar › Calendars › ⓘ next to your work calendar › Public Calendar › Share Link.")
            .setView(field)
            .setPositiveButton("Save") { _, _ ->
                var link = Regex("""(webcal|https?)://\S+""", RegexOption.IGNORE_CASE).find(field.text.toString())?.value ?: field.text.toString().trim()
                link = link.replace(Regex("""^((?:webcal|https?)://)(-caldav\.icloud\.com)""", RegexOption.IGNORE_CASE), "$1p01$2")
                prefs.icsUrl = link; refreshGlance(fetch = true)
            }.setNegativeButton("Cancel", null).create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA))
        d.show()
    }

    // ---- find in page
    private fun startFind() {
        val t = active ?: return
        if (t.session == null) return
        tucked = false; minimized = false; settleBar()
        barFull.visibility = View.INVISIBLE; findBar.visibility = View.VISIBLE
        findField.setText(""); findCount.text = ""
        findField.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(findField, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun findQuery(q: String) {
        val f = active?.session?.finder ?: return
        if (q.isBlank()) { f.clear(); findCount.text = ""; return }
        f.find(q, 0).accept({ r -> main.post { findCount.text = if (r == null || r.total == 0) "0/0" else "${r.current}/${r.total}" } }, { })
    }

    private fun findNext(back: Boolean) {
        val f = active?.session?.finder ?: return
        if (findField.text.isBlank()) return
        f.find(null, if (back) GeckoSession.FINDER_FIND_BACKWARDS else 0).accept({ r ->
            main.post { findCount.text = if (r == null || r.total == 0) "0/0" else "${r.current}/${r.total}" }
        }, { })
    }

    private fun closeFind() {
        active?.session?.finder?.clear()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(findField.windowToken, 0)
        findBar.visibility = View.GONE; barFull.visibility = View.VISIBLE
    }

    // ---- add to home screen
    private fun addShortcut(t: Tab) {
        try {
            val sm = getSystemService(android.content.pm.ShortcutManager::class.java)
            if (!sm.isRequestPinShortcutSupported) { toast("Your launcher doesn't allow adding shortcuts"); return }
            val size = dp(96)
            val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val v = Ui.siteBubble(this, t.url, 96)
            v.measure(View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, size, size); v.draw(android.graphics.Canvas(bmp))
            val info = android.content.pm.ShortcutInfo.Builder(this, "site_" + t.url.hashCode())
                .setShortLabel(t.title.ifBlank { host(t.url) }.take(24))
                .setIcon(android.graphics.drawable.Icon.createWithBitmap(bmp))
                .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(t.url)).setClass(this, MainActivity::class.java))
                .build()
            sm.requestPinShortcut(info, null)
        } catch (e: Exception) { toast("Couldn't add a shortcut") }
    }

    // ---- save as PDF
    private fun savePdf(t: Tab) {
        val s = t.session ?: return
        toast("Saving PDF…")
        s.saveAsPdf().accept({ input ->
            if (input == null) { main.post { toast("Couldn't save this page") }; return@accept }
            Thread {
                try {
                    val name = (t.title.ifBlank { host(t.url) }).replace(Regex("""[\\/:*?"<>|]"""), " ").take(60).trim() + ".pdf"
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/pdf")
                    }
                    val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw Exception()
                    contentResolver.openOutputStream(uri)?.use { out -> input.use { it.copyTo(out) } }
                    main.post { toast("Saved $name to Downloads") }
                } catch (_: Exception) { main.post { toast("Couldn't save this page") } }
            }.start()
        }, { main.post { toast("Couldn't save this page") } })
    }

    /** Reopens the tab's page in a fresh session (new desktop or protection setting). */
    private fun restartSession(t: Tab, inPlace: Boolean = false) {
        if (t !in tabs) return
        closeSession(t)
        t.stateJson = null
        when {
            !inPlace -> select(t)
            t === active -> { ensureSession(t); refreshBar(); applySite(); saveTabsSoon() }
            t === splitTab -> showSplitPane(t, 0)
            else -> ensureSession(t)
        }
    }

    private fun toggleDesktop(t: Tab) {
        if (t !in tabs) return
        t.desktop = !t.desktop
        setSite(t, "desk", if (t.desktop) 1 else if (t.private) 0 else -1)
        restartSession(t)
    }

    private fun showContextMenu(t: Tab, el: GeckoSession.ContentDelegate.ContextElement) {
        val link = el.linkUri
        val src = el.srcUri
        val items = ArrayList<Triple<String, String, () -> Unit>>()
        if (link != null) {
            items += Triple("＋", "Open in new tab") { newTab(link, select = true); Unit }
            items += Triple("⧉", "Open in background") { val nt = newTab(link, select = false); snack("Opened in the background", "Switch" to { select(nt) }) }
            if (rootW() >= dp(560) && splitTab == null) items += Triple("◫", "Open next to this page") { enterSplit(newTab(link, select = false)) }
            if (!t.private) items += Triple("⏸", "Save to Later") { parked.addFront(Page(link, el.linkText ?: el.title ?: "")); snack("Saved to Later") }
            items += Triple("☆", "Bookmark link") { bookmarks.addFront(Page(link, el.linkText ?: el.title ?: "")); snack("Bookmarked") }
            items += Triple("⎘", "Copy link") { copy(link) }
            items += Triple("⇪", "Share link") { share(link) }
        }
        if (src != null && el.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE) {
            items += Triple("🖼", "Open image in new tab") { newTab(src, select = true); Unit }
            items += Triple("⇩", "Download image") { Downloads.url(this, src, page = t.url, hidden = t.private); Unit }
            if (src.startsWith("http")) items += Triple("◎", "Search with Google Lens") { newTab("https://lens.google.com/uploadbyurl?url=" + Uri.encode(src), select = true); Unit }
            items += Triple("⎘", "Copy image link") { copy(src) }
        }
        if (items.isEmpty()) return
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val name = el.linkText?.trim()?.takeIf { it.isNotBlank() && it.length < 80 } ?: el.title?.trim()?.takeIf { it.isNotBlank() } ?: host(link ?: src ?: "")
        showSheet(name.take(60)) { list ->
            list.addView(Ui.text(this, (link ?: src ?: "").take(200), 12.5f, color = Ui.SOFT).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(12), 0, dp(12), dp(8)) })
            items.forEach { (icon, label, act) ->
                val r = pageRow(Ui.text(this, icon, 18f, bold = true).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)) },
                    label, "", onClick = { closeSheet(); if (t in tabs) act() }, onSwipe = null)
                r.minimumHeight = dp(48)
                list.addView(r)
            }
        }
    }

    // ============================================================ search shortcuts, backup

    private fun addSearchKey(old: SearchKey? = null) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), 0) }
        fun field(hint: String, value: String, type: Int) = EditText(this).apply { this.hint = hint; setText(value); isSingleLine = true; inputType = type; box.addView(this) }
        val key = field("Short word, like ebay", old?.key ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val url = field("The site's search link", old?.url ?: active?.url?.takeIf { SearchKeys.template(it) != null } ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(if (old == null) "Add a search shortcut" else "Edit shortcut")
            .setMessage("Search for anything on the site, copy the link of the results page, and paste it here.").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val k = key.text.toString().trim().lowercase(); val u = SearchKeys.template(url.text.toString())
                when {
                    k.isEmpty() || ' ' in k -> toast("The short word needs to be one word")
                    u == null -> toast("Couldn't tell where the search words go in that link")
                    else -> { prefs.searchKeys = prefs.searchKeys.filter { it.key != k && it.key != old?.key } + SearchKey(k, host(u).substringBeforeLast('.').replaceFirstChar { it.uppercase() }, u); toast("Type \u201c$k\u201d and a space to use it"); showSettingsCat("search", false) }
                }
            }.setNegativeButton("Cancel", null).create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA)); d.show()
    }

    private fun askBackup() {
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Back up Connectable")
            .setMessage("Puts your bookmarks, Later, history, open tabs, themes and settings in one file.\n\nAnyone with the file can read it, so keep it somewhere private. Your sign-ins, My info and Privacy mode aren't in it.")
            .setPositiveButton("Choose where") { _, _ ->
                val name = "Connectable backup ${java.time.LocalDate.now()}.json"
                try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, name), REQ_BACKUP) } catch (_: Exception) { toast("No files app found") }
            }.setNegativeButton("Cancel", null).create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA)); d.show()
    }

    private fun writeBackup(to: Uri) {
        val b = bookmarks.items.toList(); val l = parked.items.toList(); val h = history.items.toList()
        val open = normalTabs.filter { it.url.isNotBlank() }.map { Backup.OpenTab(it.url, it.title, it.group, it.pinned) }
        Thread {
            val ok = try { contentResolver.openOutputStream(to, "wt")!!.use { it.write(Backup.write(b, l, h, open, Backup.settings(this), System.currentTimeMillis()).toByteArray()) }; true } catch (_: Exception) { false }
            main.post { toast(if (ok) "Backed up ${b.size} bookmarks and ${open.size} tabs" else "Couldn't write the backup") }
        }.start()
    }

    private fun askRestore(c: Backup.Contents) {
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Restore this backup?")
            .setMessage("From ${java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(java.util.Date(c.time))}: ${c.bookmarks.size} bookmarks, ${c.tabs.size} tabs and ${c.later.size} in Later.\n\nWhat you have now stays. Settings and themes change to the ones in the backup.")
            .setPositiveButton("Restore") { _, _ -> restore(c) }.setNegativeButton("Cancel", null).create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA)); d.show()
    }

    private fun restore(c: Backup.Contents) {
        val n = bookmarks.merge(c.bookmarks); parked.merge(c.later); history.merge(c.history)
        val have = normalTabs.mapTo(HashSet()) { it.url }
        c.tabs.filter { have.add(it.url) }.forEach { o -> normalTabs.add(if (o.pinned) normalTabs.count { it.pinned } else normalTabs.size, Tab(o.url, o.title).apply { group = o.group; pinned = o.pinned }) }
        Backup.restoreSettings(this, c.settings)
        Themes.custom = prefs.customThemes; Ui.style = prefs.style; Ui.theme = savedTheme()
        runtime.settings.setForceUserScalableEnabled(prefs.pinchZoom); Stay.sync(this, runtime); Gecko.applyPrivacy(this); Gecko.applyDarkMode(this)
        reskin(); refreshTabCount(); saveTabsSoon(); applySite()
        toast("Restored · $n new bookmark${if (n == 1) "" else "s"}")
    }

    /** Sign-ins from a password app's export: keep them, then get rid of the file, because anyone can read it. */
    private fun askImportLogins(list: List<Logins.Login>, file: Uri) {
        if (list.isEmpty()) { toast("No sign-ins in that file"); return }
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Bring in ${list.size} sign-in${if (list.size == 1) "" else "s"}?")
            .setMessage("They'll be locked on this phone, and one tap away when a site asks. Nothing changes in your password app.")
            .setPositiveButton("Bring them in") { _, _ ->
                val n = Logins.saveAll(list)
                if (n < 0) { toast("Couldn't save them"); return@setPositiveButton }
                val e = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Delete the exported file?")
                    .setMessage("${if (n == 0) "You already had all of them." else "Added $n."} The file still has every password in it, and anyone who opens it can read them.")
                    .setPositiveButton("Delete it") { _, _ -> toast(if (try { android.provider.DocumentsContract.deleteDocument(contentResolver, file) } catch (_: Exception) { false }) "File deleted" else "Couldn't delete it. Please delete it in your files app.") }
                    .setNegativeButton("Keep it", null).create()
                e.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA)); e.show()
            }.setNegativeButton("Cancel", null).create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xFA)); d.show()
    }

    // ============================================================ import / updates / helpers

    private fun pickImport() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/html", "application/json", "text/csv", "text/plain", "text/comma-separated-values"))
        try { startActivityForResult(i, REQ_IMPORT) } catch (_: Exception) { toast("No file picker found") }
    }

    private fun runImport(uri: Uri) {
        toast("Importing…")
        Thread {
            val msg = try {
                val r = Importer.import(this, uri, bookmarks, history)
                if (r.logins != null) { main.post { askImportLogins(r.logins, uri) }; return@Thread }
                if (r.backup != null) { main.post { askRestore(r.backup) }; return@Thread }
                when {
                    r.bookmarks > 0 || r.sorted > 0 -> listOf(if (r.bookmarks > 0) "Imported ${r.bookmarks} bookmarks" else "", if (r.sorted > 0) "put ${r.sorted} you already had into folders" else "").filter { it.isNotBlank() }.joinToString(", ").replaceFirstChar { it.uppercase() }
                    r.history > 0 -> "Imported ${r.history} history entries"
                    else -> "Didn't find anything to bring in from that file"
                }
            } catch (e: Exception) { "Import failed: ${e.message}" }
            main.post { toast(msg); refreshBar() }
        }.start()
    }

    private fun checkUpdateNow() {
        toast("Checking…")
        Thread {
            val r = try { Updater.check(this, 0L) } catch (_: Throwable) { null }
            main.post {
                if (r == null) toast(when {
                    Updater.lastError.isNotBlank() -> "Couldn't check: ${Updater.lastError}"
                    else -> "Up to date · you're on build ${Updater.installedBuild(this)}" + (if (Updater.lastSeenBuild > 0) ", newest is ${Updater.lastSeenBuild}" else "")
                }) else { showUpdatePill(r); showFullMenu(false) }
            }
        }.start()
    }

    private fun installUpdate(r: Updater.Release) {
        if (!Updater.canInstall(this)) {
            toast("Allow Connectable to install updates, then tap again")
            startActivity(Updater.installPermissionIntent(this)); return
        }
        closeSheet()
        // already downloaded and checked: go straight to installing
        Updater.ready(this)?.let { installReady(it); return }
        if (updating) { toast("Still downloading the update…"); return }
        updating = true
        toast("Downloading update…")
        Thread {
            var lastShown = -1
            val result = try {
                Result.success(Updater.download(this, r) { pct ->
                    // a short note every 25% so you can see it's moving
                    if (pct / 25 > lastShown && pct < 100) { lastShown = pct / 25; if (pct >= 25) main.post { toast("Downloading update… $pct%") } }
                })
            } catch (e: Throwable) { Result.failure(e) }
            main.post {
                updating = false
                result.onSuccess { if (isResumedNow) installReady(it) else { installOnResume = true; toast("Update downloaded · it'll install when you come back") } }
                    .onFailure { toast("Update download failed: ${it.message ?: "no connection"}. Tap Update to try again") }
            }
        }.start()
    }

    /** Hands a downloaded, checked update to Android's installer, and listens for its answer. */
    private fun installReady(apk: java.io.File) {
        if (updateReceiver == null) {
            val rcv = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    when (i.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999)) {
                        android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                            @Suppress("DEPRECATION") val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                            if (confirm != null) runCatching { startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                .onFailure { toast("Tap Update again to install") }
                        }
                        android.content.pm.PackageInstaller.STATUS_SUCCESS -> Unit // the app restarts on the new build
                        android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED -> toast("Update cancelled · tap Update to install it")
                        else -> toast("Couldn't install the update: ${i.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"}")
                    }
                }
            }
            updateReceiver = rcv
            registerReceiver(rcv, IntentFilter(Updater.ACTION_STATUS), RECEIVER_NOT_EXPORTED)
        }
        toast("Installing update…")
        Thread {
            val err = try { Updater.install(this, apk); null } catch (e: Throwable) { e.message ?: e.javaClass.simpleName }
            if (err != null) main.post { toast("Couldn't install the update: $err") }
        }.start()
    }

    private fun copy(s: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", s))
        toast("Copied")
    }

    private fun share(s: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s), "Share"))

    private fun toast(s: String) = Toast.makeText(this, Icons.plain(s), Toast.LENGTH_SHORT).show()

    private fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60_000
        return when {
            t <= 0 -> ""
            m < 1 -> "just now"
            m < 60 -> "${m}m ago"
            m < 1440 -> "${m / 60}h ago"
            m < 1440 * 14 -> "${m / 1440}d ago"
            else -> java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("MMM d"))
        }
    }
}
