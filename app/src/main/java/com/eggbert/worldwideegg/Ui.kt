package com.eggbert.worldwideegg

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/** A colour theme. The built-in ones are Eggiku's theme-studio themes so the apps match. */
data class Theme(
    val id: String, val name: String,
    val glassA: Int, val glassB: Int, val glassC: Int,  // glass gradient
    val accent: Int,                                     // buttons, highlights, progress
    val label: Int,                                      // small section labels
    val bg: Int,                                         // app background
    val moods: Set<String> = emptySet(),
    val custom: Boolean = false,
    val effect: String = "",                             // hero themes: moving home background + their own tab close (see Fx.kt)
) {
    fun json(): org.json.JSONObject = org.json.JSONObject().put("id", id).put("name", name)
        .put("a", glassA).put("b", glassB).put("c", glassC).put("accent", accent).put("label", label).put("bg", bg)

    companion object {
        fun of(o: org.json.JSONObject) = Theme(o.getString("id"), o.optString("name", "My theme"),
            o.getInt("a"), o.getInt("b"), o.getInt("c"), o.getInt("accent"), o.getInt("label"), o.getInt("bg"),
            setOf("mine"), custom = true)

        /** Builds a full theme from the four colours you pick in the studio. */
        fun fromRoles(id: String, name: String, background: Int, glass: Int, accent: Int, label: Int) = Theme(
            id, name, glass, blend(glass, accent, 0.28f), blend(background, glass, 0.35f), accent, label, background, setOf("mine"), true)

        fun blend(a: Int, b: Int, t: Float): Int {
            fun ch(x: Int, s: Int) = (x shr s) and 0xFF
            fun mix(s: Int) = (ch(a, s) + (ch(b, s) - ch(a, s)) * t).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }
    }
}

object Themes {
    private fun c(hex: String) = android.graphics.Color.parseColor("#$hex")
    private fun t(id: String, name: String, a: String, b: String, cc: String, accent: String, label: String, bg: String, moods: String, effect: String = "") =
        Theme(id, name, c(a), c(b), c(cc), c(accent), c(label), c(bg), moods.split(',').filter { it.isNotBlank() }.toSet(), effect = effect)

    val builtIn = listOf(
        t("garden", "Garden", "3A2A1A", "34301E", "20261B", "F0C890", "F0C890", "141210", "eggiku"),
        t("aurora", "Aurora", "151C3A", "005236", "0B1022", "5EE6A8", "7FD4FF", "0B1022", "bold"),
        t("autumn_orchard", "Autumn Orchard", "221915", "4F2D16", "140C08", "E8833A", "B8935F", "140C08", "new,cozy"),
        t("bubble_tea", "Bubble Tea", "2B2632", "523484", "17131C", "D3B6FF", "F2B8D0", "17131C", "cozy"),
        t("campfire", "Campfire", "231D1B", "723100", "141110", "FF8A3D", "FFD166", "141110", "cozy"),
        t("catppuccin", "Catppuccin", "1E1E2E", "1E1E2E", "181825", "CBA6F7", "CBA6F7", "181825", "cozy"),
        t("cherry_cola", "Cherry Cola", "201514", "4E1E22", "120807", "E85566", "F2D6C9", "120807", "new,bold"),
        t("cloudflare", "Cloudflare", "3F3F46", "3F3F46", "1B1B22", "F38020", "F38020", "1B1B22", "bold"),
        t("cottoncandy", "Cotton Candy", "261D1E", "733336", "1A1111", "FFB3B4", "EBB5ED", "1A1111", "cozy"),
        t("deep_space_station", "Deep Space Station", "191A1D", "4F301D", "0A0D10", "FF8A3D", "8FA3B5", "0A0D10", "new,bold"),
        t("default", "Classic", "211F26", "00429B", "1B1B1F", "B0C6FF", "7ADC77", "1B1B1F", "calm"),
        t("desert_dusk", "Desert Dusk", "221C21", "4F352C", "140E14", "E59A6B", "E6CF9A", "140E14", "new,cozy"),
        t("dino_egg", "Dino Egg", "1B231D", "0E5229", "0F1712", "7BD88F", "D9C36A", "0F1712", "eggiku"),
        t("doom", "Doom", "303030", "FF0000", "1B1B1B", "FF0000", "BFBFBF", "1B1B1B", "bold"),
        t("dracula", "Dracula", "373843", "584C74", "282A36", "BD93F9", "50FA7B", "282A36", "bold"),
        t("easter_basket", "Easter Basket", "231F29", "53377F", "17141C", "D6B8FF", "FFE08A", "17141C", "eggiku"),
        t("egg_carton", "Egg Carton", "23201A", "54441A", "15120D", "F5C33B", "E8D9B5", "15120D", "new,eggiku"),
        t("espresso", "Espresso", "141210", "73391D", "000000", "C27A4A", "E3B985", "000000", "cozy,eggiku"),
        t("everforest", "Everforest", "393F43", "546151", "2D353B", "A7C080", "DBBC7F", "2D353B", "cozy"),
        t("frostbite", "Frostbite", "20282E", "004B70", "0E1418", "A6D8FF", "C6E8F0", "0E1418", "calm"),
        t("glib_glorb", "Glib Glorb", "0A140A", "12420F", "000000", "7CFF6B", "C79BFF", "000000", "bold,eggiku"),
        t("golden_hour", "Golden Hour", "272118", "5F4100", "1B160E", "F4B740", "FFC08A", "1B160E", "cozy,eggiku"),
        t("graphite", "Graphite", "17181B", "2E3E52", "0A0B0C", "A9BCD0", "CDB9A0", "0A0B0C", "calm"),
        t("green_apple", "Green Apple", "1C211C", "017737", "0F1510", "7ADB8F", "FFB3AC", "0F1510", "calm"),
        t("gruvbox", "Gruvbox", "363532", "6B582A", "282828", "FABD2F", "8EC07C", "282828", "cozy"),
        t("hot_sauce", "Hot Sauce", "271D1C", "8A2410", "1A1110", "FF6B4A", "FFC247", "1A1110", "bold,eggiku"),
        t("ink_paper", "Ink & Paper", "201F1D", "8C1D24", "121212", "FF5A5F", "D9C27A", "121212", "bold"),
        t("kanagawa", "Kanagawa", "2C2C32", "3D4760", "1F1F28", "7E9CD8", "98BB6C", "1F1F28", "calm"),
        t("koi_pond", "Koi Pond", "152628", "483829", "06191C", "F2894B", "6FC3B8", "06191C", "new,calm"),
        t("lavender", "Lavender", "1D193B", "A177FF", "111129", "A177FF", "CDBDFF", "111129", "calm"),
        t("library_at_midnight", "Library At Midnight", "1C1915", "473A24", "0E0B08", "D9B36C", "B98A5E", "0E0B08", "new,cozy"),
        t("lighthouse", "Lighthouse", "161E2A", "4C472A", "07101E", "FFD54A", "E5574F", "07101E", "new,calm"),
        t("matcha_latte", "Matcha Latte", "24291F", "2F5114", "12150F", "A8D48A", "E8D6A8", "12150F", "cozy"),
        t("matrix", "Matrix", "212121", "212121", "111111", "00FF00", "FFFFFF", "111111", "bold"),
        t("midnight_arcade", "Midnight Arcade", "170933", "5E0B3F", "0D0221", "FF3EA5", "B98CFF", "0D0221", "bold,eggiku"),
        t("midnight_dusk", "Midnight Dusk", "281624", "BD1C5C", "16151D", "F02475", "55971C", "16151D", "calm"),
        t("midnight_velvet", "Midnight Velvet", "111628", "4A3D1C", "070A14", "D9C08A", "C8B4D8", "070A14", "calm"),
        t("mocha", "Mocha", "261E18", "6C3A08", "19120C", "FFB77F", "AED18D", "19120C", "cozy"),
        t("monochrome", "Monochrome", "000000", "000000", "000000", "FFFFFF", "777777", "000000", "calm"),
        t("nord", "Nord", "414C5C", "414C5C", "2E3440", "88C0D0", "5E81AC", "2E3440", "calm"),
        t("obsidian_jade", "Obsidian Jade", "101715", "13493A", "050807", "7FC4A4", "9DB8B0", "050807", "calm"),
        t("old_arcade", "Old Arcade", "16131B", "4C1A46", "07060D", "FF4FD8", "FFE14D", "07060D", "new,bold"),
        t("one_dark", "One Dark", "32363E", "3A5670", "282C34", "61AFEF", "98C379", "282C34", "calm"),
        t("oxblood", "Oxblood", "181213", "5C1A22", "0B0808", "C98A8F", "B8A89A", "0B0808", "calm"),
        t("paper_lantern", "Paper Lantern", "191413", "4F221E", "0A0606", "FF6A5A", "E9C77B", "0A0606", "new,cozy"),
        t("parchment_quill", "Parchment Quill", "27211A", "4F4230", "1A140D", "D9B98A", "9C8762", "1A140D", "new,cozy"),
        t("pocket_pixel", "Pocket Pixel", "172617", "306230", "0F1A0F", "9BBC0F", "CADC9F", "0F1A0F", "bold"),
        t("porcelain", "Porcelain", "181D2D", "1E2E56", "0B1020", "4F7BE0", "C9A955", "0B1020", "new,calm"),
        t("rainy_window", "Rainy Window", "1D2126", "4E412C", "0F141A", "F0B35A", "C7A3D6", "0F141A", "new,calm"),
        t("ramen_night", "Ramen Night", "241C15", "6B3800", "16120F", "F09A3E", "9CCB9A", "16120F", "cozy"),
        t("rose_pine", "Rosé Pine", "272533", "5C4C54", "191724", "EBBCBA", "9CCFD8", "191724", "cozy"),
        t("sakura_drift", "Sakura Drift", "302528", "7B2948", "1A1114", "FFB0C8", "B5D3A8", "1A1114", "cozy"),
        t("sapphire", "Sapphire", "424242", "1E88E5", "212121", "1E88E5", "1E88E5", "212121", "calm"),
        t("sea_glass", "Sea Glass", "162227", "2E4B4A", "08141A", "8FD9C4", "D6E8C8", "08141A", "new,calm"),
        t("smoked_amethyst", "Smoked Amethyst", "18131C", "553027", "0B080D", "D9A99A", "C7B39C", "0B080D", "calm"),
        t("solarized", "Solarized", "0C353F", "0C4A68", "002B36", "268BD2", "B58900", "002B36", "calm"),
        t("strawberry_daiquiri", "Strawberry Daiquiri", "322727", "D53855", "201A1A", "FFB2B8", "E8C08E", "201A1A", "cozy"),
        t("sunny_side_up", "Sunny Side Up", "282219", "5B4100", "1C1710", "FFC23D", "FF9E6B", "1C1710", "eggiku"),
        t("tako", "Tako", "2A2A3C", "2A2A3C", "21212E", "F3B375", "66577E", "21212E", "bold"),
        t("tealturquoise", "Teal & Turquoise", "233133", "233133", "202125", "40E0D0", "40E0D0", "202125", "calm"),
        t("thunderstorm", "Thunderstorm", "21262B", "544600", "111418", "FFE14D", "9EC9FF", "111418", "bold"),
        t("tidal_wave", "Tidal Wave", "082B4B", "004D61", "001C3B", "5ED4FC", "92F7BC", "001C3B", "calm"),
        t("tokyo_night", "Tokyo Night", "262734", "394669", "1A1B26", "7AA2F7", "9ECE6A", "1A1B26", "calm"),
        t("volcanic", "Volcanic", "191514", "4F2311", "0A0807", "FF6A2B", "A8998F", "0A0807", "new,bold"),
        t("yinyang", "Yin & Yang", "313131", "313131", "1E1E1E", "FFFFFF", "FFFFFF", "1E1E1E", "bold"),
        t("yotsuba", "Yotsuba", "332723", "862200", "211A18", "FFB59D", "D7C68D", "211A18", "cozy"),
        // hero themes: each one animates the home screen and closes tabs its own way
        t("voltline", "Voltline", "121C40", "0F3A5C", "0B1026", "3FE0FF", "FFE14D", "0B1026", "new,bold,hero", "volt"),
        t("ember_forge", "Ember Forge", "241A14", "6B2E0E", "16110E", "FF7A1A", "FFB547", "16110E", "new,bold,hero", "ember"),
        t("eclipse", "Eclipse", "140E13", "4A1622", "07060A", "E5304B", "F2E9E4", "07060A", "new,bold,hero", "eclipse"),
        t("halftone_hero", "Halftone Hero", "1E1A24", "5C0A3A", "111015", "FFD400", "FF5CA8", "111015", "new,bold,hero", "halftone"),
        // Marvel: Doomsday Collection — each has its own moving background and tab close (MarvelFx.kt).
        // A few accents/labels are a touch lighter than first specced, so they pass WCAG AA (4.5:1) on the glass.
        t("doomsday", "Doomsday", "20291B", "38462B", "10170D", "E5D18A", "B4E7A0", "090E07", "new,bold,hero,marvel", "incursion"),
        t("doctor_doom", "Doctor Doom", "142A20", "24543A", "0A1912", "C9DBCD", "97E8B2", "080F0B", "new,bold,hero,marvel", "doom_magic"),
        t("spider_man", "Spider-Man", "29152C", "651D30", "101A30", "90BEFF", "FFB4B8", "0C101E", "new,bold,hero,marvel", "web_swing"),
        t("iron_man", "Iron Man", "291719", "591C24", "211014", "F4CA78", "9BEAFF", "10090C", "new,bold,hero,marvel", "arc_reactor"),
        t("mister_fantastic", "Mister Fantastic", "14263D", "244B78", "0B1729", "B9E4FF", "D9EEFF", "080F1D", "new,calm,hero,marvel", "elastic"),
        t("invisible_woman", "Invisible Woman", "142B35", "21505D", "0C1C28", "A5F3FC", "C7E8FF", "080F18", "new,calm,hero,marvel", "force_field"),
        t("human_torch", "Human Torch", "351810", "702B12", "210D08", "FFB969", "FFE29A", "160A06", "new,bold,hero,marvel", "flame_on"),
        t("the_thing", "The Thing", "302419", "604027", "211810", "B2D6FF", "F5C997", "17110C", "new,cozy,hero,marvel", "rock_break"),
        t("loki", "Loki", "182C18", "354A20", "101B0D", "EAD078", "B7E99B", "0B1208", "new,bold,hero,marvel", "timeline"),
        t("thor", "Thor", "202637", "303D60", "101521", "A6D5FF", "E0E6F2", "090D16", "new,bold,hero,marvel", "bifrost"),
        t("magneto", "Magneto", "30152D", "592343", "1D1026", "D8ADFF", "FFA8C8", "130A19", "new,bold,hero,marvel", "magnetic"),
        t("cyclops", "Cyclops", "14213B", "263D67", "0C1426", "FFB2B7", "F9D875", "080F1C", "new,bold,hero,marvel", "optic"),
        t("black_panther", "Black Panther", "191623", "35234E", "100D18", "C9A1FF", "E0C9FF", "09070F", "new,bold,hero,marvel", "vibranium"),
    )

    var custom: List<Theme> = emptyList()
    val all get() = builtIn + custom

    private val legacy = mapOf("inkpaper" to "ink_paper", "matcha" to "matcha_latte", "ramen" to "ramen_night",
        "sakura" to "sakura_drift", "bubbletea" to "bubble_tea", "pocketpixel" to "pocket_pixel")

    fun byId(id: String) = all.firstOrNull { it.id == (legacy[id] ?: id) } ?: builtIn[0]
}

/** Corners, glass and font, like Eggiku's Style tab. */
data class Style(
    val corners: String = "bubbly",   // sharp | soft | bubbly
    val glass: Boolean = true,
    val glassStrength: Int = 50,      // 0 = solid, 100 = very clear
    val font: String = "mono",        // mono | sans | serif | rounded
    val compact: Boolean = false,
    val close: String = "theme",     // how tabs close: tv | fade | theme (the hero theme's own, else old TV)
) {
    fun json(): org.json.JSONObject = org.json.JSONObject().put("corners", corners).put("glass", glass)
        .put("strength", glassStrength).put("font", font).put("compact", compact).put("close", close)

    companion object {
        fun of(s: String?): Style = try {
            val o = org.json.JSONObject(s ?: "{}")
            Style(o.optString("corners", "bubbly"), o.optBoolean("glass", true), o.optInt("strength", 50),
                o.optString("font", "mono"), o.optBoolean("compact", false), o.optString("close", "theme"))
        } catch (_: Exception) { Style() }
    }
}

/** Theme codes shared with Eggiku (EGK1-…), so a theme made in either app works in both. */
object ThemeCodec {
    private const val PREFIX = "EGK1-"
    private const val ROLES = 5 // background, cards, accent, accent2, text

    fun encode(t: Theme): String {
        val out = java.io.ByteArrayOutputStream()
        fun rgb(x: Int) { out.write((x shr 16) and 0xFF); out.write((x shr 8) and 0xFF); out.write(x and 0xFF) }
        val dark = listOf(t.bg, t.glassA, t.accent, 0, t.label)
        val colors = dark + List(ROLES) { 0 }
        var mask = 0
        colors.forEachIndexed { i, x -> if (x != 0) mask = mask or (1 shl i) }
        out.write((mask shr 8) and 0xFF); out.write(mask and 0xFF)
        colors.filter { it != 0 }.forEach(::rgb)
        rgb(t.accent)        // seed
        out.write(7)         // palette style (Fidelity)
        out.write(0)         // no effect
        out.write(0)         // icon
        val name = t.name.trim().toByteArray(Charsets.UTF_8)
        out.write(name, 0, minOf(name.size, 48))
        return PREFIX + android.util.Base64.encodeToString(out.toByteArray(),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    }

    fun decode(text: String): Theme? = try {
        var tx = text.trim()
        if (tx.startsWith("eggiku://")) tx = android.net.Uri.parse(tx).getQueryParameter("c") ?: tx
        val start = tx.indexOf(PREFIX)
        if (start < 0) null else {
            val body = tx.substring(start + PREFIX.length).takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
            val bytes = android.util.Base64.decode(body, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
            var pos = 0
            fun byte() = bytes[pos++].toInt() and 0xFF
            fun rgb() = (0xFF shl 24) or (byte() shl 16) or (byte() shl 8) or byte()
            val mask = (byte() shl 8) or byte()
            val colors = List(ROLES * 2) { i -> if ((mask and (1 shl i)) != 0) rgb() else 0 }
            val seed = rgb()
            byte(); byte(); byte()
            val name = String(bytes, pos, bytes.size - pos, Charsets.UTF_8).ifBlank { "Shared theme" }
            val accent = colors[2].takeIf { it != 0 } ?: seed
            val bg = colors[0].takeIf { it != 0 } ?: Theme.blend(0xFF0E0E10.toInt(), accent, 0.06f)
            val cards = colors[1].takeIf { it != 0 } ?: Theme.blend(bg, accent, 0.14f)
            val label = colors[4].takeIf { it != 0 } ?: colors[3].takeIf { it != 0 } ?: Theme.blend(accent, 0xFFFFFFFF.toInt(), 0.35f)
            Theme.fromRoles("custom_" + System.currentTimeMillis(), name, bg, cards, accent, label)
        }
    } catch (_: Exception) { null }
}

/** Shared liquid-glass look (matches Eggclock / Eggiku). */
object Ui {
    var theme: Theme = Themes.builtIn[0]
    var style: Style = Style()

    private val cornerScale get() = when (style.corners) { "sharp" -> 0.3f; "soft" -> 0.65f; else -> 1f }

    fun typeface(bold: Boolean): Typeface {
        val fam = when (style.font) { "sans" -> "sans-serif"; "serif" -> "serif"; "rounded" -> "sans-serif-rounded"; else -> "monospace" }
        return Typeface.create(Typeface.create(fam, Typeface.NORMAL), if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    val MONO: Typeface = Typeface.MONOSPACE
    val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    const val TEXT = Color.WHITE
    val SOFT = Color.parseColor("#F2EEE6DC")
    val LABEL get() = theme.label
    val ACCENT get() = theme.accent
    val bounce = OvershootInterpolator(1.4f)
    val softBounce = OvershootInterpolator(0.8f)

    fun dp(c: Context, v: Float) = (v * c.resources.displayMetrics.density)
    fun dpi(c: Context, v: Int) = dp(c, v.toFloat()).toInt()

    private fun withAlpha(color: Int, alpha: Int) = (alpha shl 24) or (color and 0xFFFFFF)

    /** Tinted glass in the current theme, with a top sheen and a light edge. Dark enough to read over white pages. */
    fun glass(c: Context, radiusDp: Float, alphaIn: Int = 0xEC): LayerDrawable {
        val r = dp(c, radiusDp * cornerScale)
        val th = theme
        // Style: solid when glass is off; otherwise the strength slider makes it clearer or more solid
        val alpha = if (!style.glass) 0xFF else
            (alphaIn - (style.glassStrength - 50) * 1.6f).toInt().coerceIn(0x90, 0xFF)
        val base = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(withAlpha(th.glassA, alpha), withAlpha(th.glassB, alpha), withAlpha(th.glassC, alpha))).apply { cornerRadius = r }
        val sheen = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#22FFF4E0"), Color.parseColor("#00FFF4E0"))).apply { cornerRadius = r }
        val edge = GradientDrawable().apply {
            cornerRadius = r; setColor(Color.TRANSPARENT); setStroke(dpi(c, 1), Color.parseColor("#4DFFF1DC"))
        }
        return LayerDrawable(arrayOf(base, sheen, edge))
    }

    fun chip(c: Context, color: Int = Color.parseColor("#2EFFF1DC"), radiusDp: Float = 18f) = GradientDrawable().apply {
        cornerRadius = dp(c, radiusDp * cornerScale); setColor(color)
    }

    fun selectedChip(c: Context, radiusDp: Float = 18f) = GradientDrawable().apply {
        cornerRadius = dp(c, radiusDp * cornerScale); setColor(withAlpha(theme.accent, 0x55)); setStroke(dpi(c, 1), theme.accent)
    }

    /** Text, with any symbols in it drawn as Soft Plug icons (see [Icons]). */
    fun text(c: Context, s: CharSequence, size: Float, bold: Boolean = false, color: Int = TEXT) = TextView(c).apply {
        textSize = size; typeface = typeface(bold); setTextColor(color)
        Icons.set(this, s)
        setShadowLayer(5f, 0f, 1f, Color.parseColor("#80000000"))
    }

    /** The site's own icon in a circle, or a coloured letter until there is one. [fetch] goes and gets it if it's missing. */
    fun siteBubble(c: Context, url: String, sizeDp: Int, fetch: Boolean = false): TextView {
        val h = host(url)
        val letter = h.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•"
        val hues = intArrayOf(0xFFB5643C.toInt(), 0xFF8A6A2E.toInt(), 0xFF5F7A3E.toInt(), 0xFF3E6F6A.toInt(),
            0xFF6A4C7A.toInt(), 0xFF8A3E4E.toInt(), 0xFF73391D.toInt(), 0xFF46607E.toInt())
        val color = hues[(h.hashCode() and 0x7fffffff) % hues.size]
        return TextView(c).apply {
            text = letter; textSize = sizeDp * 0.42f; typeface = MONO_BOLD; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(color); setStroke(dpi(c, 1), Color.parseColor("#66FFFFFF"))
            }
            val px = dpi(c, sizeDp)
            layoutParams = LinearLayout.LayoutParams(px, px)
            SiteIcons.into(this, h, fetch)
        }
    }

    /**
     * Old-TV switch-off: the picture brightens as it squashes into a thin glowing line,
     * the line shrinks to a dot, and the dot fades out. Calls [end] when it's gone.
     */
    fun tvOff(v: View, glowColor: Int = Color.WHITE, end: () -> Unit) {
        v.animate().cancel()
        v.isEnabled = false
        v.pivotX = v.width / 2f; v.pivotY = v.height / 2f
        val glow = android.graphics.drawable.ColorDrawable(glowColor).apply { alpha = 0 }
        v.foreground = glow
        val minY = (dp(v.context, 2.5f) / v.height.coerceAtLeast(1)).coerceAtMost(0.05f)
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                if (f < 0.5f) {
                    // squash top and bottom together, getting brighter
                    val p = f / 0.5f
                    val e = p * p * (3 - 2 * p)
                    v.scaleY = 1f - e * (1f - minY)
                    v.scaleX = 1f + 0.05f * e
                    glow.alpha = (e * 245).toInt()
                } else {
                    // the bright line pulls in to a dot and fades
                    val p = (f - 0.5f) / 0.5f
                    val e = p * p
                    v.scaleY = minY
                    v.scaleX = (1.05f * (1f - e)).coerceAtLeast(0.004f)
                    v.alpha = if (p < 0.6f) 1f else 1f - (p - 0.6f) / 0.4f
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { end() }
            })
            start()
        }
    }

    /** Pressed-state squish with a little jiggle when it settles. */
    fun squish(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.93f).scaleY(0.93f).setDuration(90).setInterpolator(null).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(bounce).start()
            }
            false
        }
    }
}

/** A vertical LinearLayout that never grows taller than [maxHeight] (so sheets stay on screen and scroll). */
class CappedColumn(c: Context) : LinearLayout(c) {
    var maxHeight = Int.MAX_VALUE
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = MeasureSpec.getSize(heightMeasureSpec)
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val cap = if (mode == MeasureSpec.UNSPECIFIED) maxHeight else minOf(size, maxHeight)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }
}

/** A ScrollView that wraps its content but never grows past [maxHeight]. */
class CappedScroll(c: Context) : android.widget.ScrollView(c) {
    var maxHeight = Int.MAX_VALUE
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
    }
}
