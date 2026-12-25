package com.eggbert.worldwideegg

import android.content.Context
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ImageSpan
import android.widget.TextView

/**
 * Soft Plug: Connectable's own icon set (vector drawables named sp_*), standing in for every emoji and symbol.
 * Code keeps writing the old symbols ("★", "⌕", "🕶"…); [decorate] swaps each one for its drawn icon,
 * tinted to the text colour. The rainbow "_on" icons keep their wire colours.
 */
object Icons {
    private class Icon(val res: Int, val label: String, val keepColors: Boolean = false)

    private val map: Map<String, Icon> = mapOf(
        "←" to Icon(R.drawable.sp_back, "Back"),
        "→" to Icon(R.drawable.sp_forward, "Forward"),
        "⟳" to Icon(R.drawable.sp_reload, "Reload"),
        "↻" to Icon(R.drawable.sp_reload, "Turn"),
        "↺" to Icon(R.drawable.sp_history, "History"),
        "☆" to Icon(R.drawable.sp_bookmark, "Bookmark"),
        "★" to Icon(R.drawable.sp_bookmark_on, "Bookmarked", keepColors = true),
        "⌕" to Icon(R.drawable.sp_search, "Search"),
        "🔍" to Icon(R.drawable.sp_search, "Search"),
        "⇪" to Icon(R.drawable.sp_share, "Share"),
        "＋" to Icon(R.drawable.sp_plus, "Add"),
        "⧉" to Icon(R.drawable.sp_tabs, "Tabs"),
        "✕" to Icon(R.drawable.sp_close, "Close"),
        "×" to Icon(R.drawable.sp_close, "Close"),
        "🕶" to Icon(R.drawable.sp_private, "Privacy"),
        "🔥" to Icon(R.drawable.sp_fire, "Fire"),
        "▭" to Icon(R.drawable.sp_desktop, "Desktop site"),
        "⌂" to Icon(R.drawable.sp_add_home, "Add to home screen"),
        "⎙" to Icon(R.drawable.sp_pdf, "Save PDF"),
        "📖" to Icon(R.drawable.sp_reader, "Reader"),
        "⏰" to Icon(R.drawable.sp_alarm, "Reminder"),
        "📥" to Icon(R.drawable.sp_save_offline, "Save offline"),
        "🌐" to Icon(R.drawable.sp_translate, "Translate"),
        "◫" to Icon(R.drawable.sp_split, "Split view"),
        "📚" to Icon(R.drawable.sp_library, "Offline"),
        "✨" to Icon(R.drawable.sp_sparkle, "Autofill"),
        "⇩" to Icon(R.drawable.sp_download, "Downloads"),
        "⬇" to Icon(R.drawable.sp_download, "Downloads"),
        "⬆" to Icon(R.drawable.sp_update, "Update"),
        "⚙" to Icon(R.drawable.sp_settings, "Settings"),
        "🔒" to Icon(R.drawable.sp_lock, "Secure"),
        "⚠" to Icon(R.drawable.sp_warning, "Not secure"),
        "▤" to Icon(R.drawable.sp_pages, "Pages"),
        "🎨" to Icon(R.drawable.sp_theme, "Theme", keepColors = true),
        "🛡" to Icon(R.drawable.sp_shield_on, "Protection", keepColors = true),
        "⛉" to Icon(R.drawable.sp_shield_off, "Protection paused"),
        "⛨" to Icon(R.drawable.sp_shield, "Protection"),
        "⏸" to Icon(R.drawable.sp_later, "Later"),
        "⌫" to Icon(R.drawable.sp_cookie, "Cookies"),
        "📷" to Icon(R.drawable.sp_camera, "Photos"),
        "🖼" to Icon(R.drawable.sp_image, "Photos"),
        "💾" to Icon(R.drawable.sp_save, "Save"),
        "✎" to Icon(R.drawable.sp_edit, "Edit"),
        "✳" to Icon(R.drawable.sp_duet, "Claude Duet"),
        "📅" to Icon(R.drawable.sp_calendar, "Calendar"),
        "⇄" to Icon(R.drawable.sp_swap, "Swap"),
        "▲" to Icon(R.drawable.sp_up, "Previous"),
        "▼" to Icon(R.drawable.sp_down, "Next"),
        "✓" to Icon(R.drawable.sp_check, "Done"),
        "⋯" to Icon(R.drawable.sp_menu, "Menu"),
        "⎘" to Icon(R.drawable.sp_link, "Copy link"),
        "🧩" to Icon(R.drawable.sp_extension, "Extensions"),
        "🎤" to Icon(R.drawable.sp_mic, "Speak"),
        "▣" to Icon(R.drawable.sp_scan, "Scan a code"),
        "📌" to Icon(R.drawable.sp_pin, "Pin"),
        "📁" to Icon(R.drawable.sp_folder, "Folder"),
        "🔑" to Icon(R.drawable.sp_key, "Sign-in"),
        "🔊" to Icon(R.drawable.sp_speaker, "Read out loud"),
        "‖" to Icon(R.drawable.sp_pause, "Pause"),
        "☑" to Icon(R.drawable.sp_select, "Select"),
        "◎" to Icon(R.drawable.sp_lens, "Search this picture"),
        "📄" to Icon(R.drawable.sp_file, "File"),
    )

    /** Splits [s] into symbols (whole emoji, not halves), dropping emoji variation selectors. */
    private fun symbols(s: CharSequence): List<String> {
        val out = ArrayList<String>(s.length)
        var i = 0
        while (i < s.length) {
            val cp = Character.codePointAt(s, i)
            val n = Character.charCount(cp)
            if (cp != 0xFE0F) out += s.substring(i, i + n)
            i += n
        }
        return out
    }

    fun drawable(c: Context, glyph: String, sizePx: Int, color: Int): Drawable? {
        val ic = map[glyph] ?: return null
        val d = c.getDrawable(ic.res)?.mutate() ?: return null
        if (!ic.keepColors) d.setTint(color)
        d.setBounds(0, 0, sizePx, sizePx)
        return d
    }

    /** The text with each known symbol drawn as its icon, sized to [textPx]. */
    fun decorate(c: Context, s: CharSequence, textPx: Float, color: Int): CharSequence {
        val parts = symbols(s)
        if (parts.none { it in map }) return s
        val lone = parts.filter { it.isNotBlank() }.size == 1
        val size = (textPx * if (lone) 1.2f else 1.12f).toInt().coerceAtLeast(1)
        val b = SpannableStringBuilder()
        parts.forEach { p ->
            val d = drawable(c, p, size, color)
            if (d == null) b.append(p) else {
                val at = b.length
                b.append("○")
                b.setSpan(ImageSpan(d, ImageSpan.ALIGN_CENTER), at, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return b
    }

    /** Sets a TextView's text, drawing symbols as icons in its current colour and size. */
    fun set(tv: TextView, s: CharSequence) {
        tv.text = decorate(tv.context, s, tv.textSize, tv.currentTextColor)
        label(s)?.let { tv.contentDescription = it }
    }

    /** For a lone symbol, a spoken name for screen readers. */
    fun label(s: CharSequence): String? {
        val parts = symbols(s).filter { it.isNotBlank() }
        return if (parts.size == 1) map[parts[0]]?.label else null
    }

    /** Plain words only, for places that can't draw icons (toasts, dialogs, notifications, widgets). */
    fun plain(s: CharSequence): String {
        val b = StringBuilder()
        var skipSpace = false
        symbols(s).forEach { p ->
            when {
                p in map -> skipSpace = true
                skipSpace && p == " " -> {}
                else -> { skipSpace = false; b.append(p) }
            }
        }
        return b.toString().trim()
    }
}
