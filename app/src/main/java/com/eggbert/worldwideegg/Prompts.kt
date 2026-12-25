package com.eggbert.worldwideegg

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse

/** Web page dialogs (alerts, dropdowns, file pickers, logins) and site permissions. */
class Prompts(private val a: MainActivity) : PromptDelegate, PermissionDelegate {

    private fun dialog() = AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun AlertDialog.glass(): AlertDialog {
        window?.setBackgroundDrawable(Ui.glass(a, 26f, 0xF2))
        return this
    }

    // ---------- prompts ----------

    override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        dialog().setTitle(prompt.title ?: host(a.currentUrl())).setMessage(prompt.message)
            .setPositiveButton("OK") { _, _ -> r.complete(prompt.dismiss()) }
            .setOnCancelListener { r.complete(prompt.dismiss()) }
            .create().glass().show()
        return r
    }

    override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        dialog().setTitle(prompt.title ?: host(a.currentUrl())).setMessage(prompt.message)
            .setPositiveButton("OK") { _, _ -> r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) }
            .setNegativeButton("Cancel") { _, _ -> r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }
            .setOnCancelListener { r.complete(prompt.dismiss()) }
            .create().glass().show()
        return r
    }

    override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        val field = EditText(a).apply { setText(prompt.defaultValue ?: ""); typeface = Ui.MONO }
        dialog().setTitle(prompt.title ?: host(a.currentUrl())).setMessage(prompt.message).setView(field)
            .setPositiveButton("OK") { _, _ -> r.complete(prompt.confirm(field.text.toString())) }
            .setNegativeButton("Cancel") { _, _ -> r.complete(prompt.dismiss()) }
            .setOnCancelListener { r.complete(prompt.dismiss()) }
            .create().glass().show()
        return r
    }

    override fun onAuthPrompt(session: GeckoSession, prompt: PromptDelegate.AuthPrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dpi(a, 20), 0, Ui.dpi(a, 20), 0) }
        val user = EditText(a).apply { hint = "Username"; setText(prompt.authOptions.username ?: "") }
        val pass = EditText(a).apply { hint = "Password"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        box.addView(user); box.addView(pass)
        dialog().setTitle(prompt.title ?: "Sign in").setMessage(prompt.message).setView(box)
            .setPositiveButton("Sign in") { _, _ -> r.complete(prompt.confirm(user.text.toString(), pass.text.toString())) }
            .setNegativeButton("Cancel") { _, _ -> r.complete(prompt.dismiss()) }
            .setOnCancelListener { r.complete(prompt.dismiss()) }
            .create().glass().show()
        return r
    }

    override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        val flat = ArrayList<PromptDelegate.ChoicePrompt.Choice>()
        val labels = ArrayList<String>()
        fun walk(list: Array<PromptDelegate.ChoicePrompt.Choice>?, indent: String) {
            list?.forEach { ch ->
                if (ch.separator) return@forEach
                if (ch.items != null) {
                    walk(ch.items, "$indent  ")
                } else if (!ch.disabled) {
                    flat += ch; labels += indent + ch.label
                }
            }
        }
        walk(prompt.choices, "")
        if (flat.isEmpty()) return GeckoResult.fromValue(prompt.dismiss())
        val b = dialog().setTitle(prompt.title ?: prompt.message)
        if (prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE) {
            val checked = BooleanArray(flat.size) { flat[it].selected }
            b.setMultiChoiceItems(labels.toTypedArray(), checked) { _, i, on -> checked[i] = on }
                .setPositiveButton("Done") { _, _ ->
                    r.complete(prompt.confirm(flat.filterIndexed { i, _ -> checked[i] }.map { it.id }.toTypedArray()))
                }
                .setNegativeButton("Cancel") { _, _ -> r.complete(prompt.dismiss()) }
        } else {
            val sel = flat.indexOfFirst { it.selected }
            b.setSingleChoiceItems(labels.toTypedArray(), sel) { d, i -> r.complete(prompt.confirm(flat[i])); d.dismiss() }
        }
        b.setOnCancelListener { r.complete(prompt.dismiss()) }
        b.create().glass().show()
        return r
    }


    // ---------- autofill (My info) ----------

    /** Gecko found an address / checkout form: offer the saved profiles in the fill strip above the keyboard. */
    override fun onAddressSelect(
        session: GeckoSession, request: PromptDelegate.AutocompleteRequest<Autocomplete.AddressSelectOption>,
    ): GeckoResult<PromptResponse> {
        if (!Autofill.enabled || request.options.isEmpty()) return GeckoResult.fromValue(request.dismiss())
        val r = GeckoResult<PromptResponse>()
        request.setDelegate(object : PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(prompt: PromptDelegate.BasePrompt) { a.autofillGeckoGone(request) }
        })
        a.autofillGecko(session, request, r)
        return r
    }

    /** After a form with an address is sent: ask before saving it. */
    override fun onAddressSave(
        session: GeckoSession, request: PromptDelegate.AutocompleteRequest<Autocomplete.AddressSaveOption>,
    ): GeckoResult<PromptResponse> {
        val opt = request.options.firstOrNull()
        if (!Autofill.enabled || opt == null) return GeckoResult.fromValue(request.dismiss())
        val v = opt.value
        val lines = listOfNotNull(
            v.name?.takeIf { it.isNotBlank() } ?: listOf(v.givenName, v.familyName).filter { !it.isNullOrBlank() }.joinToString(" ").ifBlank { null },
            v.streetAddress?.replace("\n", ", ")?.takeIf { it.isNotBlank() },
            listOf(v.addressLevel2, v.addressLevel1, v.postalCode).filter { !it.isNullOrBlank() }.joinToString(", ").ifBlank { null },
            v.email?.takeIf { it.isNotBlank() }, v.tel?.takeIf { it.isNotBlank() },
        )
        val r = GeckoResult<PromptResponse>()
        dialog().setTitle("Save for autofill?").setMessage(lines.joinToString("\n"))
            .setPositiveButton("Save") { _, _ -> r.complete(request.confirm(opt)) }
            .setNegativeButton("Not now") { _, _ -> r.complete(request.dismiss()) }
            .setOnCancelListener { r.complete(request.dismiss()) }
            .create().glass().show()
        return r
    }

    // ---------- remembered sign-ins ----------

    /** A sign-in box is in focus: show the sign-ins that fit in the strip above the keyboard. */
    override fun onLoginSelect(
        session: GeckoSession, request: PromptDelegate.AutocompleteRequest<Autocomplete.LoginSelectOption>,
    ): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        request.setDelegate(object : PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(prompt: PromptDelegate.BasePrompt) { a.loginGeckoGone(request) }
        })
        a.loginGecko(session, request, r)
        return r
    }

    /** You just signed in. Connectable asks in its own card and saves it itself, so the page is let go right away. */
    override fun onLoginSave(
        session: GeckoSession, request: PromptDelegate.AutocompleteRequest<Autocomplete.LoginSaveOption>,
    ): GeckoResult<PromptResponse> {
        // half-typed guesses come through here too; only a real sign-in is worth a card
        request.options.firstOrNull()?.takeIf { it.hint and Autocomplete.SaveOption.Hint.LOW_CONFIDENCE == 0 }?.value?.let { a.offerLogin(session, it.origin, it.username, it.password) }
        return GeckoResult.fromValue(request.dismiss())
    }

    override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt): GeckoResult<PromptResponse> =
        GeckoResult.fromValue(prompt.confirm(AllowOrDeny.ALLOW))

    override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt): GeckoResult<PromptResponse> =
        GeckoResult.fromValue(prompt.confirm(AllowOrDeny.ALLOW))

    // File uploads
    private var pendingFile: Pair<PromptDelegate.FilePrompt, GeckoResult<PromptResponse>>? = null

    override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        pendingFile?.let { (p, res) -> res.complete(p.dismiss()) }
        pendingFile = prompt to r
        // sites list types as "image/*" or as extensions like ".pdf"; turn extensions into types the picker understands
        val mime = android.webkit.MimeTypeMap.getSingleton()
        val types = (prompt.mimeTypes ?: emptyArray()).mapNotNull { t ->
            val x = t.trim().lowercase()
            if (x.contains('/')) x else mime.getMimeTypeFromExtension(x.removePrefix("."))
        }.distinct().toTypedArray()
        val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (types.size == 1) types[0] else "*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE)
        if (types.size > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, types)
        try { a.startActivityForResult(Intent.createChooser(i, "Choose file"), MainActivity.REQ_FILE) }
        catch (_: Exception) { pendingFile = null; r.complete(prompt.dismiss()) }
        return r
    }

    /** True while the system file picker is open for a page, so leaving the app doesn't lock Privacy mode under it. */
    val choosingFile get() = pendingFile != null

    fun onFileResult(data: Intent?) {
        val (prompt, r) = pendingFile ?: return
        pendingFile = null
        val uris = ArrayList<Uri>()
        data?.clipData?.let { cd -> for (k in 0 until cd.itemCount) uris += cd.getItemAt(k).uri }
        data?.data?.let { if (uris.isEmpty()) uris += it }
        if (uris.isEmpty()) { r.complete(prompt.dismiss()); return }
        // The picker hands back content:// links. The engine can only upload real files, so copy each pick
        // into the app's cache first (what Firefox does too), keeping its name so the site sees the right one.
        Thread {
            val files = uris.mapNotNull { copyForUpload(it) }
            a.runOnUiThread {
                r.complete(when {
                    files.isEmpty() -> { android.widget.Toast.makeText(a, "Couldn't read that file", android.widget.Toast.LENGTH_SHORT).show(); prompt.dismiss() }
                    files.size == 1 -> prompt.confirm(a, Uri.fromFile(files[0]))
                    else -> prompt.confirm(a, files.map { Uri.fromFile(it) }.toTypedArray())
                })
            }
        }.start()
    }

    private fun copyForUpload(uri: Uri): java.io.File? = try {
        if (uri.scheme == "file") java.io.File(uri.path!!) else {
            val cr = a.contentResolver
            var name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "upload"
            name = name.replace(Regex("""[/\\\u0000]"""), "_").take(120).ifBlank { "upload" }
            if (!name.contains('.')) {
                android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(cr.getType(uri))?.let { name += ".$it" }
            }
            // its own folder per pick, so two files with the same name don't overwrite each other
            val dir = java.io.File(uploadDir(a), System.nanoTime().toString()).apply { mkdirs() }
            val out = java.io.File(dir, name)
            cr.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it, 256 * 1024) } }
            out
        }
    } catch (_: Exception) { null }

    companion object {
        fun uploadDir(c: android.content.Context) = java.io.File(c.cacheDir, "uploads")
        /** Clears copies from earlier uploads (call when nothing is waiting to be sent). */
        fun clearUploads(c: android.content.Context) { try { uploadDir(c).deleteRecursively() } catch (_: Exception) { } }
        val ANDROID_PERMS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    }

    // ---------- permissions ----------

    private var pendingAndroid: PermissionDelegate.Callback? = null

    override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<out String>?, callback: PermissionDelegate.Callback) {
        val need = permissions?.filter { a.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED } ?: emptyList()
        if (need.isEmpty()) { callback.grant(); return }
        pendingAndroid = callback
        a.requestPermissions(need.toTypedArray(), MainActivity.REQ_PERM)
    }

    fun onAndroidPermissionResult(granted: Boolean) {
        val cb = pendingAndroid ?: return
        pendingAndroid = null
        if (granted) cb.grant() else cb.reject()
    }

    override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int> {
        val allow = ContentPermission.VALUE_ALLOW
        val deny = ContentPermission.VALUE_DENY
        val site = host(perm.uri ?: a.currentUrl())
        val what = when (perm.permission) {
            PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> return GeckoResult.fromValue(allow)
            PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE -> return GeckoResult.fromValue(deny)
            PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> return GeckoResult.fromValue(allow) // protected video (Netflix etc.)
            PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> return GeckoResult.fromValue(allow)
            PermissionDelegate.PERMISSION_GEOLOCATION -> "use your location"
            PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> "send you notifications"
            PermissionDelegate.PERMISSION_STORAGE_ACCESS -> "use its cookies here (often needed to sign in)"
            else -> return GeckoResult.fromValue(deny)
        }
        val r = GeckoResult<Int>()
        dialog().setTitle(site).setMessage("Allow this site to $what?")
            .setPositiveButton("Allow") { _, _ -> r.complete(allow) }
            .setNegativeButton("Block") { _, _ -> r.complete(deny) }
            .setOnCancelListener { r.complete(deny) }
            .create().glass().show()
        return r
    }

    override fun onMediaPermissionRequest(
        session: GeckoSession, uri: String,
        video: Array<out PermissionDelegate.MediaSource>?, audio: Array<out PermissionDelegate.MediaSource>?,
        callback: PermissionDelegate.MediaCallback,
    ) {
        val v = video?.firstOrNull { it.source == PermissionDelegate.MediaSource.SOURCE_CAMERA } ?: video?.firstOrNull()
        val au = audio?.firstOrNull()
        val what = listOfNotNull(if (v != null) "camera" else null, if (au != null) "microphone" else null).joinToString(" and ")
        if (what.isEmpty()) { callback.reject(); return }
        dialog().setTitle(host(uri)).setMessage("Allow this site to use your $what?")
            .setPositiveButton("Allow") { _, _ -> callback.grant(v, au) }
            .setNegativeButton("Block") { _, _ -> callback.reject() }
            .setOnCancelListener { callback.reject() }
            .create().glass().show()
    }


}
