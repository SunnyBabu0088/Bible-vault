package com.biblevault.app.age

import android.net.Uri
import android.os.SystemClock

/** Keep one instance in the account ViewModel. Never persist or log URLs or tokens. */
class AgeKeySession(private val callback: String) {
    private class Pending(val uid: String, val state: String, val nonce: String, val started: Long)
    private var pending: Pending? = null

    @Synchronized
    fun begin(uid: String, authorizationUrl: String, state: String, nonce: String): Uri? {
        pending = null
        if (uid.isBlank() || !Regex("https://[a-z0-9.-]+/agekey/callback").matches(callback)) return null
        val random = Regex("[A-Za-z0-9_-]{43}")
        if (!random.matches(state) || !random.matches(nonce)) return null
        val url = Uri.parse(authorizationUrl)
        if (url.scheme != "https" || url.encodedAuthority != "api.agekey.org" ||
            url.encodedPath != "/v1/oidc/use" || url.fragment != null) return null
        fun one(k: String) = url.getQueryParameters(k).singleOrNull()
        if (one("state") != state || one("nonce") != nonce || one("redirect_uri") != callback ||
            one("response_type") != "id_token" || one("response_mode") != "fragment") return null
        pending = Pending(uid, state, nonce, SystemClock.elapsedRealtime())
        return url
    }

    /** Post the returned body only with the same signed-in account. All eligibility is server-side. */
    @Synchronized
    fun finish(uid: String, uri: Uri): Map<String, String>? {
        val p = pending ?: return null
        if (uid != p.uid || SystemClock.elapsedRealtime() - p.started !in 0L until 300000L) {
            clear()
            return null
        }
        if (uri.toString().substringBefore('#') != callback) return null
        val fragment = uri.encodedFragment ?: return null
        if (fragment.length > 20000) return null
        val fields = Uri.Builder().scheme("https").authority("invalid.example").encodedQuery(fragment).build()
        if (fields.getQueryParameters("state").singleOrNull() != p.state) return null
        clear()
        if ("error" in fields.queryParameterNames) return null
        val token = fields.getQueryParameters("id_token").singleOrNull() ?: return null
        if (token.length > 16384 || !Regex("[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+[.][A-Za-z0-9_-]+").matches(token)) return null
        return mapOf("provider" to "agekey_oidc", "nonce" to p.nonce, "idToken" to token)
    }

    @Synchronized
    fun clear() {
        pending = null
    }
}
