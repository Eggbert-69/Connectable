package com.eggbert.worldwideegg

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.io.File
import java.util.UUID

/**
 * "My info" autofill: name, email, phone and address profiles kept in a private file on the phone.
 *
 * Two ways in:
 *  - Gecko's own form detection (address / checkout forms) asks [storage] for profiles.
 *  - A tiny built-in extension (assets/filler) spots name / email / phone / address boxes Gecko skips
 *    (short sign-up forms etc.), tells us when one is focused, and fills the form when asked.
 */
object Autofill {

    data class Profile(
        var id: String = UUID.randomUUID().toString(),
        var first: String = "", var last: String = "",
        var email: String = "", var phone: String = "",
        var street: String = "", var apt: String = "",
        var city: String = "", var state: String = "", var zip: String = "",
        var country: String = "US", var org: String = "",
        var lastUsed: Long = 0,
    ) {
        val fullName get() = listOf(first, last).filter { it.isNotBlank() }.joinToString(" ")
        val label get() = fullName.ifBlank { email.ifBlank { street.ifBlank { "Unnamed" } } }
        val summary get() = listOf(street, city, state).filter { it.isNotBlank() }.joinToString(", ")
            .ifBlank { listOf(email, phone).filter { it.isNotBlank() }.joinToString(" · ") }
        val isEmpty get() = listOf(first, last, email, phone, street, apt, city, state, zip, org).all { it.isBlank() }

        fun json(): JSONObject = JSONObject().put("id", id).put("first", first).put("last", last).put("email", email)
            .put("phone", phone).put("street", street).put("apt", apt).put("city", city).put("state", state)
            .put("zip", zip).put("country", country).put("org", org).put("used", lastUsed)

        /** What the page filler gets: only the values, no ids. */
        fun fillJson(): JSONObject = json().apply { remove("id"); remove("used"); put("full", fullName) }

        companion object {
            fun of(o: JSONObject) = Profile(
                o.optString("id").ifBlank { UUID.randomUUID().toString() },
                o.optString("first"), o.optString("last"), o.optString("email"), o.optString("phone"),
                o.optString("street"), o.optString("apt"), o.optString("city"), o.optString("state"),
                o.optString("zip"), o.optString("country", "US"), o.optString("org"), o.optLong("used"),
            )
        }
    }

    private lateinit var app: Context
    private val file get() = File(app.filesDir, "autofill.json")
    private val enabledPrefs get() = app.getSharedPreferences("wwe", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = enabledPrefs.getBoolean("autofill", true)
        set(v) = enabledPrefs.edit().putBoolean("autofill", v).apply()

    fun init(c: Context) { app = c.applicationContext }

    @Synchronized fun load(): MutableList<Profile> = try {
        val a = JSONArray(file.readText())
        MutableList(a.length()) { Profile.of(a.getJSONObject(it)) }
    } catch (_: Exception) { mutableListOf() }

    /** Most recently used first. */
    fun profiles(): List<Profile> = load().sortedByDescending { it.lastUsed }

    @Synchronized fun save(list: List<Profile>) {
        val a = JSONArray(); list.forEach { a.put(it.json()) }
        try { val tmp = File(file.path + ".tmp"); tmp.writeText(a.toString()); tmp.renameTo(file) } catch (_: Exception) { }
    }

    fun upsert(p: Profile) {
        val list = load()
        val i = list.indexOfFirst { it.id == p.id }
        if (i >= 0) list[i] = p else list += p
        save(list)
    }

    fun delete(id: String) = save(load().filter { it.id != id })

    fun markUsed(id: String) {
        val list = load()
        list.firstOrNull { it.id == id }?.lastUsed = System.currentTimeMillis()
        save(list)
    }

    // ---------------------------------------------------------------- Gecko's own address autofill

    private fun toGecko(p: Profile): Autocomplete.Address = Autocomplete.Address.Builder()
        .guid(p.id)
        .name(p.fullName)
        .givenName(p.first)
        .familyName(p.last)
        .organization(p.org)
        .streetAddress(listOf(p.street, p.apt).filter { it.isNotBlank() }.joinToString("\n"))
        .addressLevel2(p.city)
        .addressLevel1(p.state)
        .postalCode(p.zip)
        .country(p.country.ifBlank { "US" })
        .tel(p.phone)
        .email(p.email)
        .build()

    fun entry(l: Logins.Login, pass: String): Autocomplete.LoginEntry = Autocomplete.LoginEntry.Builder()
        .guid(l.id).origin(l.origin).formActionOrigin(l.origin).username(l.user).password(pass).build()

    private fun fromGecko(a: Autocomplete.Address): Profile {
        val lines = (a.streetAddress ?: "").split("\n").map { it.trim() }.filter { it.isNotBlank() }
        var first = a.givenName ?: ""
        var last = a.familyName ?: ""
        if (first.isBlank() && last.isBlank() && !a.name.isNullOrBlank()) {
            val parts = a.name!!.trim().split(Regex("\\s+"))
            first = parts.first(); last = parts.drop(1).joinToString(" ")
        }
        return Profile(
            id = a.guid ?: UUID.randomUUID().toString(),
            first = first, last = last, email = a.email ?: "", phone = a.tel ?: "",
            street = lines.firstOrNull() ?: "", apt = lines.drop(1).joinToString(", "),
            city = a.addressLevel2 ?: "", state = a.addressLevel1 ?: "", zip = a.postalCode ?: "",
            country = (a.country ?: "").ifBlank { "US" }, org = a.organization ?: "",
            lastUsed = System.currentTimeMillis(),
        )
    }

    /** Fills blanks in [into] from [from]; anything typed fresh on the page wins. */
    private fun merge(into: Profile, from: Profile): Profile {
        fun pick(new: String, old: String) = new.ifBlank { old }
        return into.copy(
            first = pick(from.first, into.first), last = pick(from.last, into.last), email = pick(from.email, into.email),
            phone = pick(from.phone, into.phone), street = pick(from.street, into.street), apt = pick(from.apt, into.apt),
            city = pick(from.city, into.city), state = pick(from.state, into.state), zip = pick(from.zip, into.zip),
            country = pick(from.country, into.country), org = pick(from.org, into.org), lastUsed = System.currentTimeMillis(),
        )
    }

    val storage = object : Autocomplete.StorageDelegate {
        /** The engine only learns which usernames there are. The password goes out when you tap one (see MainActivity.doLogin). */
        override fun onLoginFetch(domain: String): GeckoResult<Array<Autocomplete.LoginEntry>> =
            GeckoResult.fromValue(Logins.forDomain(domain).map { entry(it, Logins.HIDDEN) }.toTypedArray())

        override fun onLoginSave(login: Autocomplete.LoginEntry) { Logins.save(login.origin, login.username, login.password) }

        override fun onAddressFetch(): GeckoResult<Array<Autocomplete.Address>> =
            GeckoResult.fromValue(if (enabled) profiles().filter { !it.isEmpty }.map { toGecko(it) }.toTypedArray() else emptyArray())

        override fun onAddressSave(address: Autocomplete.Address) {
            val incoming = fromGecko(address)
            val list = load()
            fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")
            val match = list.firstOrNull { it.id == address.guid }
                ?: list.firstOrNull { incoming.street.isNotBlank() && norm(it.street) == norm(incoming.street) && norm(it.zip) == norm(incoming.zip) }
                ?: list.firstOrNull { incoming.street.isBlank() && incoming.email.isNotBlank() && it.email.equals(incoming.email, true) }
            if (match != null) {
                list[list.indexOf(match)] = merge(match, incoming).copy(id = match.id)
            } else list += incoming
            save(list)
        }
    }

    // ---------------------------------------------------------------- the little page filler

    private const val EXT_ID = "filler@connectable.egg"
    private const val EXT_URI = "resource://android/assets/filler/"
    private const val APP = "connectable"

    private var ext: WebExtension? = null
    private val waiting = ArrayList<GeckoSession>()
    /** The frame (port) in each tab that last had a fillable box focused. */
    private val focusPort = HashMap<GeckoSession, WebExtension.Port>()
    private val pendingFill = HashMap<GeckoSession, (Int) -> Unit>()

    /** Called with (session, kind) when a fillable box gets focus, (session, null) when it loses it. */
    var onFocus: ((GeckoSession, String?) -> Unit)? = null

    /** The colour at the top of a tab's page, or null if it didn't have a plain one. */
    var onColor: ((GeckoSession, Int?) -> Unit)? = null

    fun install(rt: GeckoRuntime) {
        rt.autocompleteStorageDelegate = storage
        val ctl = rt.webExtensionController
        ctl.ensureBuiltIn(EXT_URI, EXT_ID).accept({ e ->
            if (e == null) return@accept
            ext = e
            try { ctl.setAllowedInPrivateBrowsing(e, true) } catch (_: Throwable) { }
            synchronized(waiting) { waiting.forEach { hook(it, e) }; waiting.clear() }
        }, { err -> Log.w("Connectable", "autofill filler failed to load", err) })
    }

    /** Lets this tab's pages talk to us. Call once per new session. */
    fun attach(s: GeckoSession) {
        val e = ext
        if (e != null) hook(s, e) else synchronized(waiting) { waiting += s }
    }

    private fun hook(s: GeckoSession, e: WebExtension) {
        s.webExtensionController.setMessageDelegate(e, object : WebExtension.MessageDelegate {
            override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
                val m = message as? JSONObject
                if (m?.optString("t") == "page") {
                    if (!s.settings.usePrivateMode) m.optJSONArray("icons")?.takeIf { it.length() > 0 }?.let { SiteIcons.offered(host(sender.url), it) }
                    onColor?.invoke(s, runCatching { android.graphics.Color.parseColor(m.optString("color")) }.getOrNull())
                }
                return null
            }
            override fun onConnect(port: WebExtension.Port) {
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                        val m = message as? JSONObject ?: return
                        when (m.optString("t")) {
                            "focus" -> {
                                if (!enabled) return
                                focusPort[s] = port
                                onFocus?.invoke(s, m.optString("k"))
                            }
                            "blur" -> if (focusPort[s] === port) onFocus?.invoke(s, null)
                            "filled" -> pendingFill.remove(s)?.invoke(m.optInt("n"))
                        }
                    }
                    override fun onDisconnect(port: WebExtension.Port) {
                        if (focusPort[s] === port) { focusPort.remove(s); onFocus?.invoke(s, null) }
                    }
                })
            }
        }, APP)
    }

    /** Fills the form around the last focused box in this tab. [done] gets how many boxes were filled. */
    fun fill(s: GeckoSession, p: Profile, done: (Int) -> Unit) {
        val port = focusPort[s]
        if (port == null) { done(0); return }
        pendingFill[s] = done
        markUsed(p.id)
        try { port.postMessage(JSONObject().put("t", "fill").put("p", p.fillJson())) } catch (_: Throwable) { pendingFill.remove(s); done(0) }
    }

    fun forget(s: GeckoSession) { focusPort.remove(s); pendingFill.remove(s) }
}
