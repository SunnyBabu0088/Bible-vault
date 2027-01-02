package com.biblevault.app.age

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * In-memory, non-persistent handoff for the verified HTTPS AgeKey callback.
 * Never logs, persists, replays, or exposes URIs/tokens to analytics or UI.
 */
object AgeKeyCallbackBus {
    private val _callbacks = MutableSharedFlow<Uri>(extraBufferCapacity = 1)
    val callbacks: SharedFlow<Uri> = _callbacks.asSharedFlow()

    fun emit(uri: Uri) {
        _callbacks.tryEmit(uri)
    }

    fun clear() {
        // SharedFlow has replay = 0 so no stale URI is retained.
    }
}

/**
 * Dedicated no-history, zero-UI callback activity for verified HTTPS Android App Link
 * `/agekey/callback`. Clears intent data immediately, never renders tokens, never uses
 * WebView, clipboard, custom URL schemes, or intent-forwarding redirects.
 */
class AgeKeyCallbackActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleAndClearIntent(intent)
        if (isTaskRoot) finishAndRemoveTask() else finish()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleAndClearIntent(intent)
        if (isTaskRoot) finishAndRemoveTask() else finish()
    }

    private fun handleAndClearIntent(incoming: Intent?) {
        val callbackUri = incoming?.data
        // Immediately scrub result data from Intent so it cannot linger in task history.
        incoming?.data = null
        incoming?.clipData = null
        incoming?.replaceExtras(Bundle())
        if (callbackUri != null && callbackUri.scheme == "https") {
            AgeKeyCallbackBus.emit(callbackUri)
        }
    }

    override fun onDestroy() {
        AgeKeyCallbackBus.clear()
        super.onDestroy()
    }
}
