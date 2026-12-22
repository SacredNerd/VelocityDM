package com.velocitydm.feature.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import java.net.URI
import java.util.Locale

internal object ExternalUrlHandler {
    private val INTERNAL_WEB_SCHEMES = setOf(
        "http",
        "https",
        "about",
        "data",
        "javascript",
        "blob",
        "file",
        "content",
        "velocity"
    )

    private val BLOCKED_INTENT_DATA_SCHEMES = setOf(
        "about",
        "data",
        "javascript",
        "blob",
        "file",
        "content",
        "velocity"
    )

    private val SCHEME_REGEX = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*):""")
    private val PACKAGE_NAME_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$""")

    fun extractScheme(url: String): String? {
        return SCHEME_REGEX.find(url.trim())?.groupValues?.getOrNull(1)?.lowercase(Locale.US)
    }

    fun isExternalScheme(url: String): Boolean {
        val scheme = extractScheme(url) ?: return false
        return scheme !in INTERNAL_WEB_SCHEMES
    }

    fun isHttpOrHttpsUrl(url: String?): Boolean {
        val trimmed = url?.trim() ?: return false
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: runCatching { URI(trimmed.replace(" ", "%20")) }.getOrNull()
            ?: return false
        return !uri.host.isNullOrBlank()
    }

    internal fun isAllowedIntentDataScheme(scheme: String?): Boolean {
        val normalized = scheme?.trim()?.lowercase(Locale.US) ?: return true
        return normalized !in BLOCKED_INTENT_DATA_SCHEMES
    }

    internal fun isValidPackageName(packageName: String?): Boolean {
        val trimmed = packageName?.trim() ?: return false
        return PACKAGE_NAME_REGEX.matches(trimmed)
    }

    fun handle(
        context: Context,
        webView: WebView?,
        targetUrl: String
    ): Boolean {
        val trimmed = targetUrl.trim()
        val scheme = extractScheme(trimmed) ?: return false
        if (scheme in INTERNAL_WEB_SCHEMES) {
            return false
        }

        val launchContext = webView?.context ?: context
        val activity = launchContext.findActivity()

        fun startSafely(intent: Intent): Boolean {
            val dataScheme = intent.data?.scheme?.lowercase(Locale.US)
            if (!isAllowedIntentDataScheme(dataScheme)) {
                return false
            }
            if ((dataScheme == "http" || dataScheme == "https") && intent.`package`.isNullOrBlank()) {
                return false
            }
            val grantFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            intent.setFlags(intent.flags and grantFlags.inv())
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            intent.component = null
            intent.selector = null
            if (activity == null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.`package` == launchContext.packageName) {
                return false
            }
            return runCatching {
                (activity ?: launchContext).startActivity(intent)
                true
            }.getOrDefault(false)
        }

        if (scheme == "intent") {
            val parsedIntent = runCatching {
                Intent.parseUri(trimmed, Intent.URI_INTENT_SCHEME)
            }.getOrNull() ?: return true

            if (startSafely(parsedIntent)) {
                return true
            }

            val fallbackUrl = parsedIntent.getStringExtra("browser_fallback_url")?.trim()
            if (isHttpOrHttpsUrl(fallbackUrl) && fallbackUrl != null) {
                webView?.loadUrl(fallbackUrl)
                return true
            }

            val targetPackage = parsedIntent.`package`?.trim()?.takeIf { isValidPackageName(it) }
            if (targetPackage != null && targetPackage != launchContext.packageName) {
                val marketIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=${Uri.encode(targetPackage)}")
                )
                if (startSafely(marketIntent)) {
                    return true
                }
            }

            Toast.makeText(launchContext, "No app available to open this link", Toast.LENGTH_SHORT).show()
            return true
        }

        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return true
        val externalIntent = Intent(Intent.ACTION_VIEW, uri)
        if (!startSafely(externalIntent)) {
            Toast.makeText(launchContext, "No app available to open $scheme link", Toast.LENGTH_SHORT).show()
        }
        return true
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
