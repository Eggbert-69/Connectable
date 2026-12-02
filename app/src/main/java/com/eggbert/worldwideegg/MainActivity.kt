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
import android.window.OnBackInvokedDispatcher
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebResponse
import java.io.File

class MainActivity : Activity() {

    companion object {
        const val REQ_FILE = 11
        const val REQ_PERM = 12
        const val REQ_IMPORT = 13
        private const val MAX_LIVE_SESSIONS = 6
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var runtime: GeckoRuntime
    private lateinit var prefs: Prefs
    private lateinit var prompts: Prompts
    private lateinit var bookmarks: PageList
    private lateinit var history: PageList
    private lateinit var parked: PageList

    private val tabs = ArrayList<Tab>()
    private var active: Tab? = null

    // views
    private lateinit var root: FrameLayout
    private lateinit var gecko: GeckoView
    private lateinit var progress: View
    private lateinit var tabPill: LinearLayout
    private lateinit var barHolder: FrameLayout
    private lateinit var barFull: LinearLayout
    private lateinit var barMini: TextView
    private lateinit var engineChip: TextView
    private lateinit var urlField: EditText
    private lateinit var starBtn: TextView
    private lateinit var menuBtn: TextView
    private lateinit var suggestScroll: ScrollView
    private lateinit var suggestList: LinearLayout
    private var sheet: FrameLayout? = null

    private var minimized = false
    private var fullscreen = false
    private var statusInset = 0
    private var bottomInset = 0
    private var navInset = 0
    private lateinit var home: ScrollView
    private lateinit var homeCol: LinearLayout
    private var updateDownloadId = -1L
    private var updateReceiver: BroadcastReceiver? = null

    fun currentUrl() = active?.url ?: ""

    // ============================================================ lifecycle

    private var started = false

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
        history = PageList(this, "history", 20000)
        parked = PageList(this, "parked", 2000)
        runtime = Gecko.runtime(this)
        prompts = Prompts(this)
        Ui.theme = Themes.byId(prefs.themeId)

        buildUi()
        restoreTabs()
        if (!handleIntent(intent)) {
            if (tabs.isEmpty()) newTab("", select = true) else select(active ?: tabs.first())
        }
        main.postDelayed({ Gecko.syncAdBlock(this) }, 1500)

        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        started = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (started) handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (!started) return
        autoPark()
        refreshTabPill()
        Thread {
            val r = try { Updater.check(this) } catch (_: Throwable) { null }
            main.post { menuBtn.setTextColor(if (r != null) Ui.LABEL else Ui.TEXT); menuBtn.text = if (r != null) "⋯•" else "⋯" }
        }.start()
    }

    override fun onPause() {
        super.onPause()
        if (started) saveTabs()
    }

    override fun onDestroy() {
        updateReceiver?.let { runCatching { unregisterReceiver(it) } }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (started) main.post { sizeBar() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_FILE -> prompts.onFileResult(if (resultCode == RESULT_OK) data else null)
            REQ_IMPORT -> if (resultCode == RESULT_OK) data?.data?.let { runImport(it) }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERM) prompts.onAndroidPermissionResult(grantResults.isNotEmpty() && grantResults.all { it == 0 })
    }

    private fun handleIntent(i: Intent?): Boolean {
        i ?: return false
        val target = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { t ->
                Regex("""https?://\S+""").find(t)?.value ?: toUrl(t, prefs)
            }
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra("query")?.let { prefs.searchUrl(it) }
            else -> null
        }
        if (target.isNullOrBlank()) return false
        newTab(target, select = true)
        return true
    }

    // ============================================================ UI

    private fun dp(v: Int) = Ui.dpi(this, v)

    private fun buildUi() {
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#141210")) }

        gecko = GeckoView(this)
        root.addView(gecko, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        homeCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        home = ScrollView(this).apply {
            addView(homeCol, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            isVerticalScrollBarEnabled = false; visibility = View.GONE
        }
        root.addView(home, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        progress = View(this).apply {
            setBackgroundColor(Color.parseColor("#F0C890")); pivotX = 0f; scaleX = 0f; alpha = 0f
        }
        root.addView(progress, FrameLayout.LayoutParams(MATCH_PARENT, dp(3), Gravity.TOP))

        // ---- tab pill (top-right, away from the palm)
        tabPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(12), dp(4))
            elevation = dp(6).toFloat()
        }
        root.addView(tabPill, FrameLayout.LayoutParams(WRAP_CONTENT, dp(42), Gravity.TOP or Gravity.END))

        // ---- suggestions (above the bar while typing)
        suggestList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        suggestScroll = ScrollView(this).apply {
            addView(suggestList)
            visibility = View.GONE
            elevation = dp(8).toFloat()
            isVerticalScrollBarEnabled = false
        }
        root.addView(suggestScroll, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))

        // ---- floating bar
        barHolder = SwipeUpFrame(this) { showTabs() }.apply { clipChildren = false }
        barFull = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
            elevation = dp(10).toFloat()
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
            setOnLongClickListener { if (!hasFocus()) { toggleEngine(); true } else false }
        }
        starBtn = Ui.text(this, "☆", 20f).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { toggleBookmark() }
            Ui.squish(this)
        }
        menuBtn = Ui.text(this, "⋯", 22f, bold = true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { showMenu() }
            Ui.squish(this)
        }
        barFull.addView(engineChip); barFull.addView(urlField); barFull.addView(starBtn); barFull.addView(menuBtn)
        barHolder.addView(barFull, FrameLayout.LayoutParams(MATCH_PARENT, dp(54)))

        barMini = Ui.text(this, "", 12.5f, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0); visibility = View.GONE
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            elevation = dp(8).toFloat()
            setOnClickListener { setMinimized(false) }
        }
        barHolder.addView(barMini, FrameLayout.LayoutParams(WRAP_CONTENT, dp(30), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
        root.addView(barHolder, FrameLayout.LayoutParams(MATCH_PARENT, dp(54), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))

        root.setOnApplyWindowInsetsListener { _, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars())
            val ime = ins.getInsets(WindowInsets.Type.ime())
            statusInset = bars.top
            bottomInset = maxOf(bars.bottom, ime.bottom)
            navInset = bars.bottom
            home.setPadding(0, statusInset + dp(56), 0, navInset + dp(96))
            (gecko.layoutParams as FrameLayout.LayoutParams).topMargin = if (fullscreen) 0 else statusInset
            (progress.layoutParams as FrameLayout.LayoutParams).topMargin = statusInset
            (tabPill.layoutParams as FrameLayout.LayoutParams).apply { topMargin = statusInset + dp(8); marginEnd = dp(12) }
            sizeBar()
            root.requestLayout()
            ins
        }
        skin()
        setContentView(root)
        window.insetsController?.setSystemBarsAppearance(0,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    /** Bubble width: full width on the cover screen, a comfy centred bubble when unfolded. */
    private fun sizeBar() {
        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val barW = minOf(w - dp(24), dp(620))
        (barHolder.layoutParams as FrameLayout.LayoutParams).apply {
            width = barW; bottomMargin = bottomInset + dp(10)
        }
        (suggestScroll.layoutParams as FrameLayout.LayoutParams).apply {
            width = barW; bottomMargin = bottomInset + dp(10) + dp(54) + dp(8)
            height = minOf(dp(420), (root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels) / 2)
        }
        barHolder.requestLayout(); suggestScroll.requestLayout()
    }

    private fun setMinimized(min: Boolean) {
        if (min == minimized || fullscreen) return
        if (min && urlField.hasFocus()) return
        minimized = min
        val t = ChangeBounds().apply { duration = 320; interpolator = Ui.softBounce; addTarget(barHolder); addTarget(barFull); addTarget(barMini) }
        TransitionManager.beginDelayedTransition(root, t)
        barFull.visibility = if (min) View.GONE else View.VISIBLE
        barMini.visibility = if (min) View.VISIBLE else View.GONE
        (barHolder.layoutParams as FrameLayout.LayoutParams).height = if (min) dp(30) else dp(54)
        barHolder.requestLayout()
        if (!min) barFull.apply { scaleX = 0.94f; scaleY = 0.94f; animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(Ui.bounce).start() }
    }

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        barHolder.visibility = if (on) View.GONE else View.VISIBLE
        tabPill.visibility = if (on) View.GONE else View.VISIBLE
        (gecko.layoutParams as FrameLayout.LayoutParams).topMargin = if (on) 0 else statusInset
        gecko.requestLayout()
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
        barMini.text = if (t == null || t.url.isBlank()) "New tab" else host(t.url)
        starBtn.text = if (t != null && bookmarks.contains(t.url)) "★" else "☆"
        starBtn.setTextColor(if (starBtn.text == "★") Ui.LABEL else Ui.TEXT)
        engineChip.text = if (prefs.engine == "bing") "B" else "G"
        val p = t?.progress ?: 100
        if (p in 1..99) {
            progress.animate().alpha(1f).scaleX(p / 100f).setDuration(200).start()
        } else {
            progress.animate().scaleX(1f).setDuration(150).withEndAction {
                progress.animate().alpha(0f).setDuration(250).withEndAction { progress.scaleX = 0f }.start()
            }.start()
        }
    }

    private fun refreshTabPill() {
        tabPill.removeAllViews()
        val recent = tabs.sortedByDescending { it.lastUsed }.take(3)
        recent.forEachIndexed { i, t ->
            val b = Ui.siteBubble(this, t.url.ifBlank { "new" }, 24)
            (b.layoutParams as LinearLayout.LayoutParams).marginStart = if (i == 0) 0 else -dp(6)
            if (t === active) b.alpha = 1f else b.alpha = 0.85f
            tabPill.addView(b)
        }
        val count = Ui.text(this, tabs.size.toString(), 13f, bold = true).apply {
            setPadding(dp(8), 0, 0, 0)
        }
        tabPill.addView(count)
        tabPill.setOnClickListener { showTabs() }
    }

    private fun toggleEngine() {
        prefs.engine = if (prefs.engine == "bing") "google" else "bing"
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        engineChip.animate().rotationY(180f).setDuration(220).withEndAction {
            engineChip.rotationY = 0f; refreshBar()
        }.start()
        Toast.makeText(this, "Searching with ${prefs.engineName}", Toast.LENGTH_SHORT).show()
        if (urlField.hasFocus()) showSuggestions(urlField.text.toString())
    }

    // ============================================================ address bar

    private fun onUrlFocus(has: Boolean) {
        if (has) {
            setMinimized(false)
            val u = active?.url ?: ""
            urlField.setText(u)
            urlField.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            urlField.selectAll()
            showSuggestions("")
        } else {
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
        val url = toUrl(input, prefs)
        hideKeyboard()
        if (url.isBlank()) return
        load(url)
    }

    private fun load(url: String) {
        val t = active ?: newTab("", select = true)
        t.url = url
        showHome(false)
        val s = ensureSession(t)
        s.loadUri(url)
        attachWhenOpen(s, 0)
        refreshBar()
    }

    private fun showSuggestions(q: String) {
        suggestList.removeAllViews()
        val query = q.trim()
        val rows = ArrayList<Triple<String, String, () -> Unit>>() // icon+title, subtitle, action
        if (query.isNotEmpty()) {
            val asUrl = toUrl(query, prefs)
            if (!asUrl.startsWith(prefs.searchUrl(""))) rows += Triple("→  ${host(asUrl)}", asUrl) { go(query) }
            rows += Triple("⌕  $query", "Search ${prefs.engineName}") { hideKeyboard(); load(prefs.searchUrl(query)) }
            val lq = query.lowercase()
            fun match(p: Page) = p.url.lowercase().contains(lq) || p.title.lowercase().contains(lq)
            val seen = HashSet<String>()
            tabs.filter { it !== active && (it.url.lowercase().contains(lq) || it.title.lowercase().contains(lq)) }.take(2).forEach { t ->
                seen += t.url; rows += Triple("⧉  ${t.label}", "Switch to tab") { hideKeyboard(); select(t) }
            }
            bookmarks.items.filter { match(it) && seen.add(it.url) }.take(3).forEach { p -> rows += Triple("★  ${p.label}", p.url) { hideKeyboard(); load(p.url) } }
            parked.items.filter { match(it) && seen.add(it.url) }.take(2).forEach { p -> rows += Triple("⏸  ${p.label}", "Parked · " + host(p.url)) { hideKeyboard(); unpark(p) } }
            history.items.asSequence().filter { match(it) && seen.add(it.url) }.take(5).forEach { p -> rows += Triple("↺  ${p.label}", p.url) { hideKeyboard(); load(p.url) } }
        } else {
            bookmarks.items.take(6).forEach { p -> rows += Triple("★  ${p.label}", p.url) { hideKeyboard(); load(p.url) } }
            parked.items.take(4).forEach { p -> rows += Triple("⏸  ${p.label}", "Parked · " + host(p.url)) { hideKeyboard(); unpark(p) } }
        }
        rows.take(12).forEach { (title, sub, act) -> suggestList.addView(row(title, sub) { act() }) }
        suggestScroll.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        sizeBar()
    }

    private fun row(title: String, sub: String?, onClick: () -> Unit): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(9), dp(14), dp(9))
            isClickable = true
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.parseColor("#33FFF1DC")), null,
                Ui.chip(this@MainActivity, Color.WHITE, 16f))
            setOnClickListener { onClick() }
        }
        r.addView(Ui.text(this, title, 16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (!sub.isNullOrBlank()) r.addView(Ui.text(this, sub, 13f, color = Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        return r
    }

    // ============================================================ tabs

    private fun newTab(url: String, select: Boolean, after: Tab? = active): Tab {
        val t = Tab(url)
        val idx = after?.let { tabs.indexOf(it) + 1 } ?: tabs.size
        tabs.add(idx.coerceIn(0, tabs.size), t)
        if (select) {
            select(t)

        } else {
            t.lastUsed = System.currentTimeMillis() - 1
        }
        refreshTabPill()
        saveTabsSoon()
        return t
    }

    private fun showKeyboard() {
        getSystemService(InputMethodManager::class.java).showSoftInput(urlField, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun select(t: Tab) {
        if (active !== t && grid == null) capture()
        val prev = active
        active = t
        t.lastUsed = System.currentTimeMillis()
        if (t.url.isBlank() && t.session == null) {
            // blank tab: no page to show yet
            prev?.session?.let { runtime.webExtensionController.setTabActive(it, false) }
            gecko.releaseSession()
        } else {
            val s = ensureSession(t)
            attachWhenOpen(s, 0)
        }
        minimized = true; setMinimized(false)
        showHome(t.url.isBlank())
        refreshBar(); refreshTabPill(); trimSessions(); saveTabsSoon()
    }

    private fun attachWhenOpen(s: GeckoSession, tries: Int) {
        if (active?.session !== s) return
        if (!s.isOpen) {
            if (tries < 40) main.postDelayed({ attachWhenOpen(s, tries + 1) }, 50)
            return
        }
        if (gecko.session !== s) {
            gecko.session?.let { runtime.webExtensionController.setTabActive(it, false) }
            gecko.releaseSession()
            gecko.coverUntilFirstPaint(Ui.theme.bg)
            gecko.setSession(s)
            runtime.webExtensionController.setTabActive(s, true)
            gecko.alpha = 0.6f; gecko.animate().alpha(1f).setDuration(180).start()
        }
    }

    private fun ensureSession(t: Tab): GeckoSession {
        t.session?.let { return it }
        val s = Gecko.newSession(t.desktop || prefs.desktopSites)
        attach(t, s)
        t.session = s
        s.open(runtime)
        val state = t.stateJson
        var restored = false
        if (state != null) {
            try { GeckoSession.SessionState.fromString(state)?.let { s.restoreState(it); restored = true } } catch (_: Throwable) { }
        }
        if (!restored && t.url.isNotBlank()) s.loadUri(t.url)
        if (t === active) attachWhenOpen(s, 0)
        return s
    }

    private fun trimSessions() {
        val live = tabs.filter { it.session != null && it !== active }.sortedByDescending { it.lastUsed }
        live.drop(MAX_LIVE_SESSIONS - 1).forEach { t -> t.session?.close(); t.session = null }
    }

    private fun closeTab(t: Tab, park: Boolean = false) {
        val i = tabs.indexOf(t)
        if (i < 0) return
        if (park && t.url.isNotBlank()) parked.addFront(Page(t.url, t.title))
        tabs.removeAt(i)
        if (gecko.session === t.session) gecko.releaseSession()
        t.session?.close(); t.session = null
        if (t === active) {
            active = null
            val next = tabs.firstOrNull { it.id == t.parentId } ?: tabs.getOrNull(i) ?: tabs.getOrNull(i - 1)
            if (next != null) select(next) else newTab("", select = true)
        }
        refreshTabPill(); saveTabsSoon()
    }

    private fun unpark(p: Page) {
        parked.remove(p.url)
        newTab(p.url, select = true).title = p.title
    }

    private fun autoPark() {
        val days = prefs.autoParkDays
        if (days <= 0) return
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val old = tabs.filter { it !== active && it.lastUsed < cutoff }
        if (old.isEmpty()) return
        old.forEach { closeTab(it, park = true) }
        Toast.makeText(this, "Parked ${old.size} old tab${if (old.size == 1) "" else "s"}", Toast.LENGTH_SHORT).show()
    }

    // ---- persistence
    private val tabsFile get() = File(filesDir, "tabs.json")
    private val saveRunnable = Runnable { saveTabs() }
    private fun saveTabsSoon() { main.removeCallbacks(saveRunnable); main.postDelayed(saveRunnable, 1200) }

    private fun saveTabs() {
        try {
            val a = JSONArray()
            tabs.forEach { t ->
                a.put(JSONObject().put("u", t.url).put("t", t.title).put("ts", t.lastUsed).put("d", t.desktop)
                    .put("s", t.stateJson ?: JSONObject.NULL).put("a", t === active))
            }
            tabsFile.writeText(a.toString())
        } catch (_: Exception) { }
    }

    private fun restoreTabs() {
        try {
            val a = JSONArray(tabsFile.readText())
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val t = Tab(o.optString("u"), o.optString("t"), o.optLong("ts"))
                t.desktop = o.optBoolean("d")
                t.stateJson = if (o.isNull("s")) null else o.optString("s")
                tabs += t
                if (o.optBoolean("a")) active = t
            }
        } catch (_: Exception) { }
    }

    // ============================================================ gecko delegates

    private fun attach(t: Tab, s: GeckoSession) {
        s.promptDelegate = prompts
        s.permissionDelegate = prompts

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(session: GeckoSession, url: String?, perms: List<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
                if (url != null && url != "about:blank") t.url = url
                if (t === active) refreshBar()
                saveTabsSoon()
            }
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { t.canGoBack = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { t.canGoForward = canGoForward }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                val scheme = Uri.parse(request.uri).scheme?.lowercase() ?: return GeckoResult.allow()
                if (scheme in setOf("http", "https", "about", "data", "blob", "file", "moz-extension", "resource", "javascript", "view-source"))
                    return GeckoResult.allow()
                openExternal(request.uri)
                return GeckoResult.deny()
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                val nt = Tab(uri)
                nt.parentId = t.id
                val ns = Gecko.newSession(t.desktop || prefs.desktopSites)
                attach(nt, ns)
                nt.session = ns
                tabs.add((tabs.indexOf(t) + 1).coerceIn(0, tabs.size), nt)
                main.post { select(nt) }
                return GeckoResult.fromValue(ns)
            }
        }

        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                t.title = title ?: ""
                if (t === active) refreshBar()
            }
            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) { if (t === active) setFullscreen(fullScreen) }
            override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: GeckoSession.ContentDelegate.ContextElement) {
                showContextMenu(t, element)
            }
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) { Downloads.save(this@MainActivity, response) }
            override fun onCloseRequest(session: GeckoSession) { closeTab(t) }
            override fun onCrash(session: GeckoSession) { recover(t) }
            override fun onKill(session: GeckoSession) { recover(t) }
        }

        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                t.progress = 5; if (t === active) { refreshBar(); setMinimized(false) }
            }
            override fun onProgressChange(session: GeckoSession, p: Int) { t.progress = p; if (t === active) refreshBar() }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                t.progress = 100
                if (t === active) { refreshBar(); main.postDelayed({ if (t === active && grid == null) capture() }, 900) }
                if (success && t.url.startsWith("http")) {
                    history.items.removeAll { it.url == t.url }
                    history.items.add(0, Page(t.url, t.title))
                    historySaveSoon()
                }
            }
            override fun onSessionStateChange(session: GeckoSession, sessionState: GeckoSession.SessionState) {
                t.stateJson = sessionState.toString()
                saveTabsSoon()
            }
        }

        s.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                if (t !== active) return
                val dy = scrollY - t.lastScrollY
                when {
                    scrollY <= dp(8) -> setMinimized(false)
                    dy > dp(6) -> setMinimized(true)
                    dy < -dp(18) -> setMinimized(false)
                }
                t.lastScrollY = scrollY
            }
        }
    }

    private val historySave = Runnable { history.save() }
    private fun historySaveSoon() { main.removeCallbacks(historySave); main.postDelayed(historySave, 2000) }

    private fun recover(t: Tab) {
        if (gecko.session === t.session) gecko.releaseSession()
        t.session = null
        if (t === active) main.post { select(t) }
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
                if (fb != null) load(fb)
            } catch (_: Exception) { }
        }
    }

    // ============================================================ back

    private fun handleBack() {
        val t = active
        when {
            fullscreen -> t?.session?.exitFullScreen()
            sheet != null -> closeSheet()
            grid != null -> closeGrid(active)
            urlField.hasFocus() -> hideKeyboard()
            t?.canGoBack == true -> t.session?.goBack()
            t != null && t.parentId >= 0 && tabs.any { it.id == t.parentId } -> closeTab(t)
            else -> moveTaskToBack(true)
        }
    }

    // ============================================================ bookmarks

    private fun toggleBookmark() {
        val t = active ?: return
        if (t.url.isBlank()) return
        if (bookmarks.contains(t.url)) {
            bookmarks.remove(t.url)
            Toast.makeText(this, "Bookmark removed", Toast.LENGTH_SHORT).show()
        } else {
            bookmarks.addFront(Page(t.url, t.title))
            starBtn.animate().scaleX(1.4f).scaleY(1.4f).setDuration(120).withEndAction {
                starBtn.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(Ui.bounce).start()
            }.start()
        }
        refreshBar()
    }

    // ============================================================ sheets

    private fun showSheet(title: String, action: Pair<String, () -> Unit>? = null, animate: Boolean = true, fill: (LinearLayout) -> Unit) {
        closeSheet(animate = false)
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
        if (action != null) {
            head.addView(Ui.text(this, action.first, 14f, bold = true).apply {
                background = Ui.chip(this@MainActivity); setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener { action.second() }; Ui.squish(this)
            })
        }
        panel.addView(head)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fill(list)
        panel.addView(ScrollView(this).apply { addView(list); isVerticalScrollBarEnabled = false; isFillViewport = false },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val rootW = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val rootH = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val w = minOf(rootW - dp(16), dp(640))
        panel.maxHeight = (rootH - statusInset - navInset - dp(40)).coerceAtLeast(dp(240))
        scrim.addView(panel, FrameLayout.LayoutParams(w, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = navInset + dp(10)
        })
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        sheet = scrim
        if (animate) {
            scrim.animate().alpha(1f).setDuration(160).start()
            panel.translationY = dp(300).toFloat()
            panel.animate().translationY(0f).setDuration(380).setInterpolator(Ui.softBounce).start()
        } else scrim.alpha = 1f
    }

    private fun closeSheet(animate: Boolean = true) {
        val s = sheet ?: return
        sheet = null
        if (!animate) { root.removeView(s); return }
        s.animate().alpha(0f).setDuration(160).withEndAction { root.removeView(s) }.start()
    }

    private fun section(list: LinearLayout, label: String) {
        list.addView(Ui.text(this, label, 12.5f, bold = true, color = Ui.LABEL).apply {
            letterSpacing = 0.25f; setPadding(dp(12), dp(14), dp(12), dp(4))
        })
    }

    private fun pageRow(icon: View?, title: String, sub: String, onClick: () -> Unit, onSwipe: (() -> Unit)?, onX: (() -> Unit)? = null, highlight: Boolean = false): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(6), dp(8))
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

    private fun showParked() {
        showSheet("Parked · ${parked.items.size}") { list ->
            if (parked.items.isEmpty()) list.addView(Ui.text(this, "Nothing parked. Swipe a tab sideways in the tab view to park it.", 13f, color = Ui.SOFT).apply { setPadding(dp(12), dp(8), dp(12), dp(8)) })
            else list.addView(Ui.text(this, "Tap to reopen · swipe to delete", 12f, color = Ui.SOFT).apply { setPadding(dp(12), 0, 0, dp(6)) })
            parked.items.forEach { p ->
                list.addView(pageRow(Ui.siteBubble(this, p.url, 32), p.label, "${host(p.url)} · ${ago(p.time)}",
                    onClick = { closeSheet(); closeGrid(null); unpark(p) },
                    onSwipe = { parked.remove(p.url) }))
            }
        }
    }

    // ============================================================ tab grid (Safari-style zoom out)

    private var grid: FrameLayout? = null
    private val thumbDir by lazy { File(cacheDir, "thumbs").apply { mkdirs() } }
    private fun thumbFile(t: Tab) = File(thumbDir, "t${(t.url.hashCode().toLong() and 0xffffffffL)}.webp")

    /** Snapshot of the page on screen, used for the tab cards. */
    private fun capture(done: (() -> Unit)? = null) {
        val t = active
        if (t == null || t.url.isBlank() || gecko.session == null || gecko.session !== t.session || home.visibility == View.VISIBLE) { done?.invoke(); return }
        var finished = false
        val finish = { if (!finished) { finished = true; done?.invoke() } }
        main.postDelayed({ finish() }, 450)
        try {
            gecko.capturePixels().accept({ bmp ->
                if (bmp != null) {
                    val w = 420
                    val h = (bmp.height * w.toFloat() / bmp.width).toInt().coerceAtLeast(1)
                    val small = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
                    t.thumb = small
                    Thread { try { thumbFile(t).outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.WEBP_LOSSY, 70, it) } } catch (_: Exception) { } }.start()
                }
                main.post { finish() }
            }, { main.post { finish() } })
        } catch (_: Throwable) { finish() }
    }

    private fun thumbOf(t: Tab): android.graphics.Bitmap? {
        t.thumb?.let { return it }
        if (t.url.isBlank()) return null
        val f = thumbFile(t)
        if (!f.exists()) return null
        return try { android.graphics.BitmapFactory.decodeFile(f.path)?.also { t.thumb = it } } catch (_: Throwable) { null }
    }

    private fun showTabs() {
        if (grid != null) return
        closeSheet(animate = false)
        if (urlField.hasFocus()) hideKeyboard()
        capture { openGrid() }
    }

    private fun openGrid() {
        if (grid != null) return
        val rootW = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val rootH = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val cols = when { rootW >= dp(840) -> 4; rootW >= dp(560) -> 3; else -> 2 }
        val gap = dp(14)
        val cardW = (rootW - gap * (cols + 1)) / cols
        val pageH = (rootH - statusInset).toFloat()
        val ratio = (pageH / rootW).coerceIn(1.0f, 1.7f)
        val thumbH = (cardW * ratio).toInt()

        val overlay = FrameLayout(this).apply { setBackgroundColor(Ui.theme.bg); alpha = 0f; isClickable = true }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(gap, statusInset + dp(12), gap, navInset + dp(100)) }
        col.addView(Ui.text(this, "${tabs.size} tab${if (tabs.size == 1) "" else "s"}", 20f, bold = true).apply { setPadding(dp(4), 0, 0, dp(4)) })
        col.addView(Ui.text(this, "Tap to open · swipe sideways to park · × to close", 12.5f, color = Ui.SOFT).apply { setPadding(dp(4), 0, 0, dp(12)) })

        val cardViews = HashMap<Long, View>()
        tabs.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEachIndexed { i, t ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; isClickable = true
                    layoutParams = LinearLayout.LayoutParams(cardW, WRAP_CONTENT).apply {
                        if (i > 0) marginStart = gap; bottomMargin = gap
                    }
                }
                val frame = FrameLayout(this).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat(); setColor(Ui.theme.glassA or (0xFF shl 24))
                        setStroke(dp(if (t === active) 3 else 1), if (t === active) Ui.ACCENT else Color.parseColor("#40FFFFFF"))
                    }
                    clipToOutline = true
                    setPadding(dp(if (t === active) 3 else 1), dp(if (t === active) 3 else 1), dp(if (t === active) 3 else 1), dp(if (t === active) 3 else 1))
                }
                val img = android.widget.ImageView(this).apply {
                    scaleType = android.widget.ImageView.ScaleType.MATRIX
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(16).toFloat()) }
                    }
                }
                val bmp = thumbOf(t)
                if (bmp != null) {
                    img.setImageBitmap(bmp)
                    img.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                        val iv = v as android.widget.ImageView
                        val s = iv.width.toFloat() / bmp.width
                        iv.imageMatrix = android.graphics.Matrix().apply { setScale(s, s) } // top-aligned, like Safari
                    }
                    frame.addView(img, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                } else {
                    val ph = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
                    ph.addView(Ui.siteBubble(this, t.url.ifBlank { "new" }, 56))
                    ph.addView(Ui.text(this, if (t.url.isBlank()) "Home" else host(t.url), 13f, color = Ui.SOFT).apply { setPadding(0, dp(8), 0, 0) })
                    frame.addView(ph, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                }
                frame.addView(Ui.text(this, "×", 18f, bold = true).apply {
                    gravity = Gravity.CENTER
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.parseColor("#B3000000")) }
                    setOnClickListener { closeTab(t); rebuildGrid() }
                }, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(8), dp(8), 0) })
                card.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, thumbH))
                val label = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(7), dp(4), 0) }
                label.addView(Ui.siteBubble(this, t.url.ifBlank { "new" }, 20))
                label.addView(Ui.text(this, t.label, 13f, bold = t === active).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(7), 0, 0, 0)
                })
                card.addView(label)
                card.setOnClickListener { closeGrid(t) }
                card.setOnTouchListener(Swipe(card) { closeTab(t, park = true); toast("Parked"); rebuildGrid() })
                cardViews[t.id] = frame
                row.addView(card)
            }
            col.addView(row)
        }
        val scroll = ScrollView(this).apply { addView(col); isVerticalScrollBarEnabled = false }
        overlay.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // bottom bar
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.glass(this@MainActivity, 27f, 0xF4); setPadding(dp(6), 0, dp(6), 0); elevation = dp(10).toFloat()
        }
        fun barBtn(label: String, weight: Float, act: () -> Unit) = bar.addView(Ui.text(this, label, 15f, bold = true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, weight)
            setOnClickListener { act() }; Ui.squish(this)
        })
        barBtn("＋ New", 1f) { closeGrid(null); newTab("", select = true) }
        barBtn("⏸ Parked · ${parked.items.size}", 1.4f) { showParked() }
        barBtn("Done", 1f) { closeGrid(active) }
        overlay.addView(bar, FrameLayout.LayoutParams(minOf(rootW - dp(24), dp(620)), dp(54), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = navInset + dp(10)
        })

        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        grid = overlay

        // scroll so the current tab is in view, then zoom out from the page into its card
        overlay.post {
            val target = active?.let { cardViews[it.id] }
            if (target != null) {
                val loc = IntArray(2); target.getLocationInWindow(loc)
                val oloc = IntArray(2); overlay.getLocationInWindow(oloc)
                val y = loc[1] - oloc[1]
                if (y + target.height > rootH - navInset - dp(90)) scroll.scrollTo(0, y - rootH / 3)
            }
            overlay.post { zoom(overlay, target, active?.let { thumbOf(it) }, out = true, end = null) }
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
        val fly = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.MATRIX
            setImageBitmap(bmp)
            imageMatrix = android.graphics.Matrix().apply { val s = rootW / bmp.width; setScale(s, s) }
            pivotX = 0f; pivotY = 0f
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(16) / sx) }
            }
            elevation = dp(20).toFloat()
        }
        val cardHInFull = card.height / sx
        root.addView(fly, FrameLayout.LayoutParams(rootW.toInt(), fullH.toInt()))
        fun setState(t: Float) { // t = 0 full screen, 1 = card
            val s = 1f + (sx - 1f) * t
            fly.scaleX = s; fly.scaleY = s
            fly.translationX = cx * t
            fly.translationY = statusInset + (cy - statusInset) * t
            fly.layoutParams.height = (fullH + (cardHInFull - fullH) * t).toInt()
            fly.requestLayout()
        }
        setState(if (out) 0f else 1f)
        card.alpha = 0f
        val anim = android.animation.ValueAnimator.ofFloat(if (out) 0f else 1f, if (out) 1f else 0f).apply {
            duration = if (out) 360 else 320
            interpolator = if (out) android.view.animation.DecelerateInterpolator(1.6f) else android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { setState(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    root.removeView(fly); card.alpha = 1f; end?.invoke()
                }
            })
        }
        overlay.animate().alpha(if (out) 1f else 0f).setDuration(if (out) 260 else 300).start()
        anim.start()
    }

    private fun rebuildGrid() {
        val g = grid ?: return
        root.removeView(g); grid = null
        openGrid()
        grid?.alpha = 1f
    }

    /** Leaves the tab view, zooming into [t] (or just fading when null). */
    private fun closeGrid(t: Tab?) {
        val g = grid ?: return
        grid = null
        if (t == null) { g.animate().alpha(0f).setDuration(180).withEndAction { root.removeView(g) }.start(); return }
        // find that tab's card
        var card: View? = null
        val idx = tabs.indexOf(t)
        val scroll = g.getChildAt(0) as? ScrollView
        val colView = scroll?.getChildAt(0) as? LinearLayout
        val cols = (colView?.getChildAt(2) as? LinearLayout)?.childCount?.coerceAtLeast(1) ?: 1
        if (idx >= 0 && colView != null) {
            val row = colView.getChildAt(2 + idx / maxOf(cols, 1)) as? LinearLayout
            card = (row?.getChildAt(idx % maxOf(cols, 1)) as? LinearLayout)?.getChildAt(0)
        }
        if (t !== active) select(t)
        zoom(g, card, thumbOf(t), out = false) { root.removeView(g) }
    }

    private fun showBookmarks() {
        showSheet("Bookmarks · ${bookmarks.items.size}") { list ->
            if (bookmarks.items.isEmpty()) list.addView(Ui.text(this, "Tap ☆ in the bar to save a page.", 13f, color = Ui.SOFT).apply { setPadding(dp(12), dp(8), 0, dp(8)) })
            else list.addView(Ui.text(this, "Swipe to delete", 11.5f, color = Ui.SOFT).apply { setPadding(dp(12), 0, 0, dp(6)) })
            bookmarks.items.forEach { p ->
                list.addView(pageRow(Ui.siteBubble(this, p.url, 32), p.label, host(p.url),
                    onClick = { closeSheet(); load(p.url) },
                    onSwipe = { bookmarks.remove(p.url); refreshBar(); showBookmarks() }))
            }
        }
    }

    private fun showHistory() {
        showSheet("History", "Clear" to {
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Clear all history?")
                .setPositiveButton("Clear") { _, _ -> history.items.clear(); history.save(); closeSheet() }
                .setNegativeButton("Cancel", null).show()
        }) { list ->
            if (history.items.isEmpty()) list.addView(Ui.text(this, "Nothing yet.", 13f, color = Ui.SOFT).apply { setPadding(dp(12), dp(8), 0, dp(8)) })
            history.items.take(400).forEach { p ->
                list.addView(pageRow(null, p.label, "${host(p.url)} · ${ago(p.time)}",
                    onClick = { closeSheet(); load(p.url) },
                    onSwipe = { history.remove(p.url) }))
            }
        }
    }

    // ============================================================ menu (one flat panel)

    private fun showMenu(animate: Boolean = true) {
        val t = active
        val update = Updater.available(this)
        showSheet("Connectable", animate = animate) { list ->
            if (update != null) list.addView(pageRow(null, "⬆  Install update", "Build ${update.build} is ready",
                onClick = { installUpdate(update) }, onSwipe = null, highlight = true))

            // one-tap actions
            val acts = ArrayList<Triple<String, String, () -> Unit>>()
            acts += Triple("＋", "New tab") { closeSheet(); newTab("", select = true); Unit }
            acts += Triple("⧉", "Tabs") { showTabs() }
            acts += Triple("★", "Bookmarks") { showBookmarks() }
            acts += Triple("↺", "History") { showHistory() }
            if (t != null && t.url.isNotBlank()) {
                acts += Triple("⇪", "Share") { closeSheet(); share(t.url) }
                acts += Triple("⟳", "Reload") { closeSheet(); t.session?.reload(); Unit }
                acts += Triple("▭", if (t.desktop) "Mobile" else "Desktop") { closeSheet(); toggleDesktop(t) }
            }
            val wide = (root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) >= dp(560)
            val perRow = if (wide) 7 else 4
            acts.chunked(perRow).forEach { chunk ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(2), dp(2), dp(2), dp(2)) }
                chunk.forEach { (icon, label, act) ->
                    val b = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                        background = Ui.chip(this@MainActivity, radiusDp = 20f)
                        setPadding(0, dp(10), 0, dp(10)); isClickable = true
                        setOnClickListener { act() }
                        layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                    }
                    b.addView(Ui.text(this, icon, 22f, bold = true).apply { gravity = Gravity.CENTER })
                    b.addView(Ui.text(this, label, 12f, color = Ui.SOFT).apply { gravity = Gravity.CENTER; maxLines = 1 })
                    Ui.squish(b)
                    r.addView(b)
                }
                repeat(perRow - chunk.size) { r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
                list.addView(r)
            }

            // settings that change right here
            section(list, "SEARCH")
            list.addView(chips(listOf("google" to "Google", "bing" to "Bing"), prefs.engine) {
                prefs.engine = it; refreshBar(); refreshHome(); showMenu(false)
            })
            section(list, "DARK MODE")
            list.addView(chips(listOf("dark" to "Dark sites", "force" to "Force every site dark", "off" to "Off"), prefs.darkMode) {
                prefs.darkMode = it; Gecko.applyDarkMode(this)
                toast(when (it) { "force" -> "Darkening every site (Dark Reader)"; "dark" -> "Sites with a dark mode will use it"; else -> "Dark mode off" })
                showMenu(false)
            })
            section(list, "AD & TRACKER BLOCKER")
            list.addView(chips(listOf("on" to "On · uBlock Origin", "off" to "Off"), if (prefs.adBlock) "on" else "off") {
                prefs.adBlock = it == "on"; Gecko.syncAdBlock(this); showMenu(false)
            })
            section(list, "AUTO-PARK UNUSED TABS")
            list.addView(chips(listOf("3" to "3 days", "7" to "7 days", "14" to "14 days", "30" to "30 days", "0" to "Never"),
                prefs.autoParkDays.toString()) { prefs.autoParkDays = it.toInt(); showMenu(false) })
            section(list, "THEME")
            list.addView(themePicker())

            section(list, "MORE")
            list.addView(chips(listOf("import" to "⇩ Import", "clear" to "⌫ Clear site data", "update" to "⬆ Updates · b${Updater.installedBuild(this)}"), "") {
                when (it) {
                    "import" -> { closeSheet(); pickImport() }
                    "clear" -> AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Clear cookies and site data?")
                        .setMessage("You'll be signed out of websites. Bookmarks, history and tabs stay.")
                        .setPositiveButton("Clear") { _, _ -> runtime.storageController.clearData(StorageController.ClearFlags.ALL); toast("Cleared") }
                        .setNegativeButton("Cancel", null).show()
                    "update" -> checkUpdateNow()
                }
            })
        }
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

    private fun themePicker(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(4), dp(8), dp(8)) }
        Themes.all.forEach { th ->
            val sel = th.id == Ui.theme.id
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(dp(78), WRAP_CONTENT)
                isClickable = true
                setOnClickListener {
                    prefs.themeId = th.id; Ui.theme = th
                    skin(); refreshBar(); refreshTabPill(); refreshHome(); showMenu(false)
                }
            }
            cell.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(th.glassA or (0xFF shl 24), th.glassB or (0xFF shl 24), th.accent)).apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setStroke(dp(if (sel) 3 else 1), if (sel) th.accent else Color.parseColor("#66FFFFFF"))
                }
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            })
            cell.addView(Ui.text(this, th.name, 11f, bold = sel, color = if (sel) th.accent else Ui.SOFT).apply {
                gravity = Gravity.CENTER; maxLines = 2; setPadding(0, dp(4), 0, 0)
            })
            Ui.squish(cell)
            row.addView(cell)
        }
        return android.widget.HorizontalScrollView(this).apply { addView(row); isHorizontalScrollBarEnabled = false }
    }

    /** Re-applies the current theme to the always-visible pieces. */
    private fun skin() {
        root.setBackgroundColor(Ui.theme.bg)
        window.decorView.setBackgroundColor(Ui.theme.bg)
        tabPill.background = Ui.glass(this, 21f, 0xF0)
        suggestScroll.background = Ui.glass(this, 24f, 0xF8)
        barFull.background = Ui.glass(this, 27f, 0xF4)
        barMini.background = Ui.glass(this, 15f, 0xF2)
        progress.setBackgroundColor(Ui.ACCENT)
        engineChip.background = Ui.chip(this, radiusDp = 18f)
    }

    // ============================================================ home screen

    private fun showHome(on: Boolean) {
        if (on) {
            refreshHome()
            if (home.visibility != View.VISIBLE) {
                home.visibility = View.VISIBLE; home.alpha = 0f
                home.animate().alpha(1f).setDuration(200).start()
            }
        } else home.visibility = View.GONE
    }

    private fun refreshHome() {
        if (!::homeCol.isInitialized) return
        homeCol.removeAllViews()
        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val colW = minOf(w - dp(32), dp(640))
        fun add(v: View, top: Int = 0) = homeCol.addView(v, LinearLayout.LayoutParams(colW, WRAP_CONTENT).apply { topMargin = top })

        add(Ui.text(this, "Connectable", 30f, bold = true).apply { gravity = Gravity.CENTER })
        add(Ui.text(this, java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d")), 14f, color = Ui.SOFT)
            .apply { gravity = Gravity.CENTER }, dp(4))

        // big search bubble
        add(Ui.text(this, "⌕  Search ${prefs.engineName} or type a site", 16f).apply {
            gravity = Gravity.CENTER_VERTICAL; background = Ui.glass(this@MainActivity, 28f, 0xF4)
            setPadding(dp(22), dp(18), dp(22), dp(18)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { urlField.requestFocus(); showKeyboard() }
            Ui.squish(this)
        }, dp(24))

        val perRow = if (colW >= dp(520)) 6 else 4
        fun tiles(label: String, pages: List<Page>) {
            if (pages.isEmpty()) return
            add(Ui.text(this, label, 12.5f, bold = true, color = Ui.LABEL).apply { letterSpacing = 0.25f; setPadding(dp(6), 0, 0, dp(6)) }, dp(26))
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = Ui.glass(this@MainActivity, 24f, 0xEC); setPadding(dp(6), dp(10), dp(6), dp(10))
            }
            pages.chunked(perRow).forEach { chunk ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                chunk.forEach { p ->
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(dp(2), dp(6), dp(2), dp(6)); isClickable = true
                        setOnClickListener { load(p.url) }
                        layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                    }
                    cell.addView(Ui.siteBubble(this, p.url, 46))
                    cell.addView(Ui.text(this, p.title.ifBlank { host(p.url) }.take(40), 12f, color = Ui.SOFT).apply {
                        gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(2), dp(6), dp(2), 0)
                    })
                    Ui.squish(cell)
                    r.addView(cell)
                }
                repeat(perRow - chunk.size) { r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
                panel.addView(r)
            }
            add(panel)
        }
        tiles("BOOKMARKS", bookmarks.items.take(perRow * 2))
        val bookmarked = bookmarks.items.map { host(it.url) }.toSet()
        val most = history.items.take(3000).groupBy { host(it.url) }
            .filterKeys { it !in bookmarked && it.isNotBlank() }
            .entries.sortedByDescending { it.value.size }.take(perRow * 2)
            .map { (h, pages) -> Page("https://${Uri.parse(pages.first().url).host ?: h}/", h) }
        tiles("MOST VISITED", most)

        if (parked.items.isNotEmpty()) {
            add(Ui.text(this, "PARKED", 12.5f, bold = true, color = Ui.LABEL).apply { letterSpacing = 0.25f; setPadding(dp(6), 0, 0, dp(6)) }, dp(26))
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = Ui.glass(this@MainActivity, 24f, 0xEC); setPadding(dp(4), dp(6), dp(4), dp(6))
            }
            parked.items.take(5).forEach { p ->
                panel.addView(pageRow(Ui.siteBubble(this, p.url, 32), p.label, "${host(p.url)} · ${ago(p.time)}",
                    onClick = { parked.remove(p.url); active?.title = p.title; load(p.url) }, onSwipe = null))
            }
            add(panel)
        }
        if (bookmarks.items.isEmpty() && history.items.isEmpty()) {
            add(Ui.text(this, "Tip: ⋯ › Import brings in your Edge or Chrome bookmarks. Swipe up on the bar for your tabs.", 13f, color = Ui.SOFT)
                .apply { gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0) }, dp(28))
        }
    }

    private fun toggleDesktop(t: Tab) {
        t.desktop = !t.desktop
        t.session?.let { s -> if (gecko.session === s) gecko.releaseSession(); s.close() }
        t.session = null; t.stateJson = null
        select(t)
    }

    private fun showContextMenu(t: Tab, el: GeckoSession.ContentDelegate.ContextElement) {
        val link = el.linkUri
        val src = el.srcUri
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (link != null) {
            items += "Open in new tab" to { newTab(link, select = true); Unit }
            items += "Open in background" to { newTab(link, select = false); toast("Opened in background") }
            items += "Copy link" to { copy(link) }
            items += "Share link" to { share(link) }
            items += "Bookmark link" to { bookmarks.addFront(Page(link, el.linkText ?: el.title ?: "")); toast("Bookmarked") }
        }
        if (src != null && el.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE) {
            items += "Open image in new tab" to { newTab(src, select = true); Unit }
            items += "Download image" to { Downloads.url(this, src) }
            items += "Copy image link" to { copy(src) }
        }
        if (items.isEmpty()) return
        val title = link ?: src ?: ""
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title.take(120))
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .create()
        d.window?.setBackgroundDrawable(Ui.glass(this, 26f, 0xF2))
        d.show()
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
                when {
                    r.bookmarks > 0 -> "Imported ${r.bookmarks} bookmarks"
                    r.history > 0 -> "Imported ${r.history} history entries"
                    else -> "Didn't find any bookmarks or history in that file"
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
                if (r == null) toast("You're up to date") else { menuBtn.text = "⋯•"; menuBtn.setTextColor(Ui.LABEL); showMenu(false) }
            }
        }.start()
    }

    private fun installUpdate(r: Updater.Release) {
        if (!Updater.canInstall(this)) {
            toast("Allow Connectable to install updates, then tap again")
            startActivity(Updater.installPermissionIntent(this)); return
        }
        closeSheet()
        try {
            updateDownloadId = Updater.download(this, r)
            toast("Downloading update…")
            val rcv = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val id = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
                    if (id != updateDownloadId) return
                    if (!Updater.install(this@MainActivity, id)) toast("Update download failed")
                }
            }
            updateReceiver?.let { runCatching { unregisterReceiver(it) } }
            updateReceiver = rcv
            registerReceiver(rcv, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), RECEIVER_EXPORTED)
        } catch (e: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.apkUrl)))
        }
    }

    private fun copy(s: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", s))
        toast("Copied")
    }

    private fun share(s: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s), "Share"))

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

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
