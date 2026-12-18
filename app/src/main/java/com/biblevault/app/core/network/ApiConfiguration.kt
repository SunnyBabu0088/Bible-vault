package com.biblevault.app.core.network

import android.net.Uri
import com.biblevault.app.BuildConfig
import javax.inject.Inject
import javax.inject.Singleton

/**
 * BibleVault Central API Configuration
 * 
 * Single source of truth for all network endpoints:
 * - Normalizes and validates API base URLs.
 * - Ensures trailing slash to prevent Retrofit path resolution errors.
 * - Enforces HTTPS in release/production builds.
 * - Rejects localhost, 127.0.0.1, 10.0.2.2, and LAN IPs in release builds.
 * - Derives secure WebSocket (WSS) URLs for realtime services.
 * - Safe internal diagnostic reporting without leaking sensitive credentials.
 */
@Singleton
class ApiConfiguration @Inject constructor() {

    val baseUrl: String
    val socketUrl: String
    val isConfigured: Boolean
    val host: String

    init {
        val rawUrl = BuildConfig.BASE_URL.trim()
        val resolved = resolveAndValidate(rawUrl, isRelease = !BuildConfig.DEBUG)
        
        baseUrl = resolved.normalizedUrl
        socketUrl = resolved.socketUrl
        isConfigured = resolved.isValid
        host = resolved.host

        if (BuildConfig.DEBUG) {
            val protocol = if (baseUrl.startsWith("https://")) "HTTPS" else "HTTP"
            android.util.Log.d("BibleVaultDiag", "========================================")
            android.util.Log.d("BibleVaultDiag", "Environment: DEBUG")
            android.util.Log.d("BibleVaultDiag", "API URL configured: ${if (isConfigured) "YES" else "NO"}")
            android.util.Log.d("BibleVaultDiag", "API protocol: $protocol")
            android.util.Log.d("BibleVaultDiag", "API Host: $host")
            android.util.Log.d("BibleVaultDiag", "Authentication: NO_AUTH_REQUIRED")
            android.util.Log.d("BibleVaultDiag", "========================================")
        } else {
            android.util.Log.d("BibleVaultDiag", "API_BASE_URL_CONFIGURED=$isConfigured")
        }
    }

    private data class ResolutionResult(
        val normalizedUrl: String,
        val socketUrl: String,
        val host: String,
        val isValid: Boolean
    )

    private fun resolveAndValidate(raw: String, isRelease: Boolean): ResolutionResult {
        if (raw.isBlank() ||
            raw.equals("PRODUCTION_BACKEND_URL_NOT_CONFIGURED", ignoreCase = true) ||
            raw.contains("unconfigured.local", ignoreCase = true)
        ) {
            return ResolutionResult(
                normalizedUrl = "https://unconfigured.local/",
                socketUrl = "wss://unconfigured.local/",
                host = "unconfigured.local",
                isValid = false
            )
        }

        val parsed = try {
            Uri.parse(raw)
        } catch (_: Exception) {
            null
        }

        val scheme = parsed?.scheme?.lowercase() ?: ""
        val host = parsed?.host ?: ""

        if (scheme.isBlank() || host.isBlank()) {
            return ResolutionResult(
                normalizedUrl = "https://unconfigured.local/",
                socketUrl = "wss://unconfigured.local/",
                host = "unknown",
                isValid = false
            )
        }

        // Production security guardrails: release builds MUST use HTTPS
        if (isRelease) {
            if (scheme != "https") {
                return ResolutionResult(
                    normalizedUrl = "https://unconfigured.local/",
                    socketUrl = "wss://unconfigured.local/",
                    host = host,
                    isValid = false
                )
            }
            // Reject loopback / LAN addresses in production builds
            val isLoopbackOrLan = host == "localhost" ||
                    host == "127.0.0.1" ||
                    host == "10.0.2.2" ||
                    host.startsWith("192.168.") ||
                    host.startsWith("10.") ||
                    host.endsWith(".local")
            if (isLoopbackOrLan) {
                return ResolutionResult(
                    normalizedUrl = "https://unconfigured.local/",
                    socketUrl = "wss://unconfigured.local/",
                    host = host,
                    isValid = false
                )
            }
        }

        // Normalize trailing slash
        val cleanBase = if (raw.endsWith("/")) raw else "$raw/"
        
        // Derive WebSocket endpoint (wss:// for https, ws:// for http in debug)
        val wsScheme = if (scheme == "https") "wss" else "ws"
        val cleanSocket = cleanBase.replaceFirst(Regex("^https?"), wsScheme)

        return ResolutionResult(
            normalizedUrl = cleanBase,
            socketUrl = cleanSocket,
            host = host,
            isValid = true
        )
    }

    /**
     * Resolves endpoint paths against the base URL cleanly.
     */
    fun endpoint(path: String): String {
        val trimmedPath = path.trimStart('/')
        return "$baseUrl$trimmedPath"
    }
}
