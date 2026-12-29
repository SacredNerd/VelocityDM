package com.velocitydm.feature.browser

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.PersistableBundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class SavedPasswordEntry(
    val id: String,
    val origin: String,
    val host: String,
    val username: String,
    val password: String,
    val updatedAt: Long
)

@Serializable
internal data class PasswordVaultPayload(
    val entries: List<SavedPasswordEntry> = emptyList(),
    val neverSaveHosts: Set<String> = emptySet()
)

interface VaultCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

class AndroidKeystoreVaultCipher(
    private val keyAlias: String = KEYSTORE_ALIAS
) : VaultCipher {

    override fun encrypt(plain: ByteArray): ByteArray {
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain)
        return ByteBuffer.allocate(2 + iv.size + encrypted.size)
            .put(BLOB_VERSION)
            .put(iv.size.toByte())
            .put(iv)
            .put(encrypted)
            .array()
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        if (blob.size < 4) error("Corrupted credential storage blob")
        val buffer = ByteBuffer.wrap(blob)
        val version = buffer.get()
        require(version == BLOB_VERSION) { "Unsupported version: $version" }
        val ivLen = buffer.get().toInt() and 0xFF
        require(ivLen in 12..32 && blob.size > 2 + ivLen) { "Invalid IV length: $ivLen" }
        val iv = ByteArray(ivLen)
        buffer.get(iv)
        val cipherText = ByteArray(buffer.remaining())
        buffer.get(cipherText)
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(cipherText)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "velocity_browser_password_vault_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val BLOB_VERSION: Byte = 1
        private const val GCM_TAG_BITS = 128
    }
}

class BrowserPasswordStore internal constructor(
    private val vaultFile: File,
    private val cipher: VaultCipher,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val idProvider: () -> String = { UUID.randomUUID().toString() }
) {
    constructor(context: Context) : this(
        vaultFile = File((context.applicationContext ?: context).filesDir, VAULT_FILE_NAME),
        cipher = AndroidKeystoreVaultCipher()
    )

    private val lock = Any()

    fun getAll(): List<SavedPasswordEntry> = synchronized(lock) {
        readPayloadLocked().entries.sortedByDescending { it.updatedAt }
    }

    fun search(query: String): List<SavedPasswordEntry> {
        val q = query.trim().lowercase(Locale.US)
        val all = getAll()
        if (q.isBlank()) return all
        return all.filter { entry ->
            entry.host.contains(q) ||
                entry.origin.lowercase(Locale.US).contains(q) ||
                entry.username.lowercase(Locale.US).contains(q)
        }
    }

    fun findForUrl(url: String?): List<SavedPasswordEntry> {
        val pageHost = extractHost(url) ?: return emptyList()
        return synchronized(lock) {
            readPayloadLocked().entries
                .filter { hostsMatch(it.host, pageHost) }
                .sortedByDescending { it.updatedAt }
        }
    }

    fun hasExactCredential(url: String?, username: String, password: String): Boolean {
        val pageHost = extractHost(url) ?: return false
        val normalizedUser = username.trim().lowercase(Locale.US)
        return synchronized(lock) {
            readPayloadLocked().entries.any { entry ->
                hostsMatch(entry.host, pageHost) &&
                    entry.username.trim().lowercase(Locale.US) == normalizedUser &&
                    entry.password == password
            }
        }
    }

    fun upsert(url: String, username: String, password: String): SavedPasswordEntry? {
        val origin = normalizeOrigin(url) ?: return null
        val host = extractHost(origin) ?: return null
        if (password.isEmpty()) return null
        val cleanUsername = username.trim()
        val now = nowProvider()

        return synchronized(lock) {
            val payload = readPayloadLocked()
            val updated = payload.entries.toMutableList()
            val existingIdx = updated.indexOfFirst { entry ->
                entry.host == host && entry.username.trim().lowercase(Locale.US) == cleanUsername.lowercase(Locale.US)
            }
            val result = if (existingIdx >= 0) {
                updated[existingIdx].copy(
                    origin = origin,
                    username = cleanUsername,
                    password = password,
                    updatedAt = now
                ).also { updated[existingIdx] = it }
            } else {
                SavedPasswordEntry(
                    id = idProvider(),
                    origin = origin,
                    host = host,
                    username = cleanUsername,
                    password = password,
                    updatedAt = now
                ).also { updated.add(0, it) }
            }
            if (updated.size > MAX_ENTRIES) {
                updated.subList(MAX_ENTRIES, updated.size).clear()
            }
            writePayloadLocked(
                payload.copy(
                    entries = updated,
                    neverSaveHosts = payload.neverSaveHosts - host
                )
            )
            result
        }
    }

    fun delete(id: String) {
        synchronized(lock) {
            val payload = readPayloadLocked()
            writePayloadLocked(payload.copy(entries = payload.entries.filterNot { it.id == id }))
        }
    }

    fun clearAll() {
        synchronized(lock) {
            writePayloadLocked(PasswordVaultPayload())
        }
    }

    fun markNeverSave(url: String) {
        val host = extractHost(url) ?: return
        synchronized(lock) {
            val payload = readPayloadLocked()
            writePayloadLocked(payload.copy(neverSaveHosts = payload.neverSaveHosts + host))
        }
    }

    fun isNeverSave(url: String?): Boolean {
        val host = extractHost(url) ?: return false
        return synchronized(lock) {
            host in readPayloadLocked().neverSaveHosts
        }
    }

    private fun readPayloadLocked(): PasswordVaultPayload {
        if (!vaultFile.exists() || vaultFile.length() == 0L) return PasswordVaultPayload()
        return runCatching {
            val encrypted = vaultFile.readBytes()
            val plain = cipher.decrypt(encrypted).toString(Charsets.UTF_8)
            json.decodeFromString<PasswordVaultPayload>(plain)
        }.getOrElse {
            PasswordVaultPayload()
        }
    }

    private fun writePayloadLocked(payload: PasswordVaultPayload) {
        vaultFile.parentFile?.mkdirs()
        if (payload.entries.isEmpty() && payload.neverSaveHosts.isEmpty()) {
            if (vaultFile.exists()) vaultFile.delete()
            return
        }
        val plainBytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val encrypted = cipher.encrypt(plainBytes)
        val tmp = File(vaultFile.parentFile, "${vaultFile.name}.tmp")
        tmp.writeBytes(encrypted)
        if (!tmp.renameTo(vaultFile)) {
            vaultFile.writeBytes(encrypted)
            tmp.delete()
        }
    }

    companion object {
        private const val VAULT_FILE_NAME = "velocity_browser_vault.enc"
        const val MAX_ENTRIES = 250

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun normalizeOrigin(rawUrl: String?): String? {
            val trimmed = rawUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val lower = trimmed.lowercase(Locale.US)
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
            return runCatching {
                val uri = URI(trimmed)
                val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
                val host = uri.host?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
                val port = uri.port
                val includePort = port > 0 &&
                    !((scheme == "http" && port == 80) || (scheme == "https" && port == 443))
                if (includePort) "$scheme://$host:$port" else "$scheme://$host"
            }.getOrNull()
        }

        fun extractHost(rawUrl: String?): String? {
            val origin = normalizeOrigin(rawUrl) ?: return null
            return runCatching {
                URI(origin).host?.lowercase(Locale.US)?.removePrefix("www.")?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }

        fun hostsMatch(entryHost: String, pageHost: String): Boolean {
            val a = entryHost.trim().lowercase(Locale.US).removePrefix("www.")
            val b = pageHost.trim().lowercase(Locale.US).removePrefix("www.")
            if (a.isBlank() || b.isBlank()) return false
            if (a == b) return true
            if (!a.contains('.') || !b.contains('.')) return false
            return b.endsWith(".$a") || a.endsWith(".$b")
        }

        fun buildAutofillCredentialsJs(username: String, password: String): String {
            val userJson = JsonPrimitive(username).toString()
            val passJson = JsonPrimitive(password).toString()
            return """
                (function() {
                    try {
                        var u = $userJson;
                        var p = $passJson;
                        var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                        function setVal(el, val) {
                            if (!el || !val) return false;
                            el.focus();
                            if (setter) {
                                setter.call(el, val);
                            } else {
                                el.value = val;
                            }
                            el.dispatchEvent(new Event('input', { bubbles: true }));
                            el.dispatchEvent(new Event('change', { bubbles: true }));
                            return true;
                        }
                        function queryAllInputs(root) {
                            var out = [];
                            if (!root || !root.querySelectorAll) return out;
                            var list = root.querySelectorAll('input');
                            for (var i = 0; i < list.length; i++) out.push(list[i]);
                            var all = root.querySelectorAll('*');
                            for (var j = 0; j < all.length; j++) {
                                if (all[j].shadowRoot) {
                                    out = out.concat(queryAllInputs(all[j].shadowRoot));
                                }
                            }
                            return out;
                        }
                        function isVisible(el) {
                            if (!el || el.disabled || el.readOnly) return false;
                            var rect = el.getBoundingClientRect();
                            return rect.width > 4 && rect.height > 4;
                        }
                        var allInputs = queryAllInputs(document);
                        var pwFields = allInputs.filter(function(el) {
                            return ((el.type || '').toLowerCase() === 'password' || el.dataset.velPw === '1') && isVisible(el);
                        });
                        var pw = pwFields[0] || allInputs.find(function(el) {
                            return (el.type || '').toLowerCase() === 'password';
                        });
                        if (!pw) return;
                        var form = pw.form || (pw.closest ? pw.closest('form') : null);
                        var scopeInputs = form ? queryAllInputs(form) : allInputs;
                        function pickUser(list) {
                            var candidates = list.filter(function(el) {
                                if (el === pw || !isVisible(el)) return false;
                                var t = (el.type || 'text').toLowerCase();
                                return t === 'text' || t === 'email' || t === 'tel' || t === 'search';
                            });
                            return candidates.find(function(el) {
                                var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
                                var meta = ((el.name || '') + ' ' + (el.id || '') + ' ' + (el.placeholder || '')).toLowerCase();
                                return ac.indexOf('user') >= 0 || ac.indexOf('email') >= 0 ||
                                    (el.type || '').toLowerCase() === 'email' ||
                                    /(user|mail|login|account|phone|id)/.test(meta);
                            }) || candidates[candidates.length - 1] || null;
                        }
                        var userEl = pickUser(scopeInputs) || (form ? pickUser(allInputs) : null);
                        if (userEl && u) setVal(userEl, u);
                        setVal(pw, p);
                    } catch (e) {}
                })();
            """.trimIndent()
        }
    }
}

class VelocityPasswordJsBridge(
    private val isDebuggable: Boolean = false,
    private val handleCredentialsSubmitted: (pageUrl: String, username: String, password: String) -> Unit,
    private val handleCredentialsDraft: (pageUrl: String, username: String, password: String) -> Unit = { _, _, _ -> },
    private val handleUsernameDraft: (pageUrl: String, username: String) -> Unit = { _, _ -> },
    private val handleLoginFormDetected: (pageUrl: String, hasUsernameField: Boolean, hasPasswordField: Boolean) -> Unit
) {
    @JavascriptInterface
    fun onCredentialsSubmitted(pageUrl: String?, username: String?, password: String?) {
        val url = pageUrl?.trim().orEmpty()
        val pass = password ?: ""
        if (url.isBlank() || pass.isEmpty()) return
        if (isDebuggable) {
            Log.d("VelocityPW", "onCredentialsSubmitted url=$url userLen=${username?.trim()?.length ?: 0} passLen=${pass.length}")
        }
        handleCredentialsSubmitted(url, username?.trim().orEmpty(), pass)
    }

    @JavascriptInterface
    fun onCredentialsDraft(pageUrl: String?, username: String?, password: String?) {
        val url = pageUrl?.trim().orEmpty()
        val pass = password ?: ""
        if (url.isBlank() || pass.isEmpty()) return
        if (isDebuggable) {
            Log.d("VelocityPW", "onCredentialsDraft url=$url userLen=${username?.trim()?.length ?: 0} passLen=${pass.length}")
        }
        handleCredentialsDraft(url, username?.trim().orEmpty(), pass)
    }

    @JavascriptInterface
    fun onUsernameDraft(pageUrl: String?, username: String?) {
        val url = pageUrl?.trim().orEmpty()
        val user = username?.trim().orEmpty()
        if (url.isBlank() || user.isBlank()) return
        if (isDebuggable) {
            Log.d("VelocityPW", "onUsernameDraft url=$url userLen=${user.length}")
        }
        handleUsernameDraft(url, user)
    }

    @JavascriptInterface
    fun onLoginFormDetected(pageUrl: String?, hasUsernameField: Boolean, hasPasswordField: Boolean) {
        val url = pageUrl?.trim().orEmpty()
        if (url.isBlank() || !hasPasswordField) return
        if (isDebuggable) {
            Log.d("VelocityPW", "onLoginFormDetected url=$url hasUser=$hasUsernameField")
        }
        handleLoginFormDetected(url, hasUsernameField, hasPasswordField)
    }
}

internal val PASSWORD_BRIDGE_JS = """
    (function() {
        var bridge = window.VelocityPasswordBridge;
        if (!bridge) return;
        function queryAllInputs(root) {
            var out = [];
            if (!root || !root.querySelectorAll) return out;
            try {
                var list = root.querySelectorAll('input');
                for (var i = 0; i < list.length; i++) out.push(list[i]);
                var all = root.querySelectorAll('*');
                for (var j = 0; j < all.length; j++) {
                    if (all[j].shadowRoot) {
                        out = out.concat(queryAllInputs(all[j].shadowRoot));
                    }
                }
            } catch (e) {}
            return out;
        }
        function isVisible(el) {
            if (!el || el.disabled) return false;
            try {
                var rect = el.getBoundingClientRect();
                return rect.width > 4 && rect.height > 4;
            } catch (e) {
                return false;
            }
        }
        function isPwInput(el) {
            if (!el || el.tagName !== 'INPUT') return false;
            var t = (el.type || '').toLowerCase();
            var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
            return t === 'password' || el.dataset.velPw === '1' ||
                ac === 'current-password' || ac === 'new-password';
        }
        function findUserInput(pw, scope) {
            var allDoc = queryAllInputs(document);
            var scopeList = scope && scope !== document ? queryAllInputs(scope) : allDoc;
            function pickFrom(list) {
                var pwIdx = list.indexOf(pw);
                var candidates = list.filter(function(el) {
                    if (el === pw || isPwInput(el) || !isVisible(el)) return false;
                    var t = (el.type || 'text').toLowerCase();
                    return t === 'text' || t === 'email' || t === 'tel' || t === 'search' || t === 'number';
                });
                var preceding = pwIdx >= 0
                    ? candidates.filter(function(el) { return list.indexOf(el) < pwIdx; })
                    : candidates;
                var pool = preceding.length > 0 ? preceding : candidates;
                return pool.find(function(el) {
                    var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
                    var meta = ((el.name || '') + ' ' + (el.id || '') + ' ' + (el.placeholder || '') + ' ' + (el.getAttribute('aria-label') || '')).toLowerCase();
                    return ac.indexOf('user') >= 0 || ac.indexOf('email') >= 0 ||
                        (el.type || '').toLowerCase() === 'email' ||
                        /(user|mail|login|account|phone|mobile|handle|id|name)/.test(meta);
                }) || pool[pool.length - 1] || null;
            }
            return pickFrom(scopeList) || (scope && scope !== document ? pickFrom(allDoc) : null);
        }
        var lastKey = '';
        var lastTs = 0;
        var activeDraft = null;
        var trackedPwEl = null;

        function extractCredsFromPw(pw) {
            if (!pw || !pw.value) return null;
            try { pw.dataset.velPw = '1'; } catch (e) {}
            var form = pw.form || (pw.closest ? pw.closest('form') : null) || document;
            var uEl = findUserInput(pw, form);
            var u = uEl && uEl.value ? String(uEl.value).trim() : '';
            var p = String(pw.value);
            if (!p) return null;
            return { url: location.href, u: u, p: p };
        }
        function reportSubmit(creds) {
            if (!creds || !creds.p) return;
            var key = creds.url + '|' + creds.u + '|' + creds.p;
            var now = Date.now();
            if (key === lastKey && (now - lastTs) < 1500) return;
            lastKey = key;
            lastTs = now;
            activeDraft = null;
            trackedPwEl = null;
            bridge.onCredentialsSubmitted(creds.url, creds.u, creds.p);
        }
        function captureFromPwList(pws) {
            for (var i = 0; i < pws.length; i++) {
                var creds = extractCredsFromPw(pws[i]);
                if (creds) {
                    reportSubmit(creds);
                    return true;
                }
            }
            return false;
        }
        function captureAnyFilled() {
            var pws = queryAllInputs(document).filter(isPwInput);
            if (captureFromPwList(pws)) return true;
            if (activeDraft && activeDraft.p) {
                reportSubmit(activeDraft);
                return true;
            }
            return false;
        }
        function updateDraftFromEventTarget(el) {
            if (!el || el.tagName !== 'INPUT') return;
            if (isPwInput(el)) {
                try { el.dataset.velPw = '1'; } catch (e) {}
                if (el.value) {
                    trackedPwEl = el;
                    var creds = extractCredsFromPw(el);
                    if (creds) {
                        activeDraft = creds;
                        bridge.onCredentialsDraft(creds.url, creds.u, creds.p);
                    }
                } else {
                    if (trackedPwEl === el) trackedPwEl = null;
                    activeDraft = null;
                }
            } else {
                var t = (el.type || 'text').toLowerCase();
                if ((t === 'email' || t === 'text' || t === 'tel') && el.value && el.value.trim()) {
                    var meta = ((el.name || '') + ' ' + (el.id || '') + ' ' + (el.placeholder || '') + ' ' + (el.getAttribute('autocomplete') || '')).toLowerCase();
                    if (t === 'email' || /(user|mail|login|account|phone|id)/.test(meta)) {
                        bridge.onUsernameDraft(location.href, el.value.trim());
                    }
                }
                if (trackedPwEl && trackedPwEl.value) {
                    var updated = extractCredsFromPw(trackedPwEl);
                    if (updated) {
                        activeDraft = updated;
                        bridge.onCredentialsDraft(updated.url, updated.u, updated.p);
                    }
                }
            }
        }
        function syncFilledDrafts() {
            var pws = queryAllInputs(document).filter(isPwInput);
            for (var i = 0; i < pws.length; i++) {
                if (pws[i].value) {
                    updateDraftFromEventTarget(pws[i]);
                    return;
                }
            }
        }
        function eventElement(ev) {
            var raw = (ev.composedPath && ev.composedPath()[0]) || ev.target;
            if (!raw) return null;
            return raw.nodeType === 3 ? raw.parentElement : raw;
        }
        function isToggleOrClearControl(el) {
            if (!el) return false;
            var meta = ((el.getAttribute && (el.getAttribute('aria-label') || el.getAttribute('title') || el.getAttribute('data-testid'))) || '') +
                ' ' + (el.id || '') + ' ' + (el.className || '');
            return /(show|hide|toggle|eye|reveal|visibility|mask|unmask|clear)/i.test(String(meta));
        }
        function isLikelyActionElement(rawEl) {
            var el = rawEl && rawEl.nodeType === 3 ? rawEl.parentElement : rawEl;
            if (!el || !el.closest) return false;
            var target = el.closest('button, input[type="submit"], input[type="button"], input[type="image"], a, [role="button"], [onclick], [type="submit"], [class*="submit" i], [class*="login" i], [class*="signin" i]');
            if (target && !isToggleOrClearControl(target)) return true;
            var txt = (el.textContent || el.value || '').trim().toLowerCase();
            if (txt.length > 0 && txt.length <= 28 && /(sign in|log in|login|signin|submit|continue|next|enter|confirm)/i.test(txt)) {
                return !isToggleOrClearControl(el);
            }
            return false;
        }
        function bodyContainsPassword(body, pass) {
            if (!body || !pass) return false;
            try {
                if (typeof body === 'string') {
                    return body.indexOf(pass) >= 0 || body.indexOf(encodeURIComponent(pass)) >= 0;
                }
                if (typeof URLSearchParams !== 'undefined' && body instanceof URLSearchParams) {
                    return body.toString().indexOf(encodeURIComponent(pass)) >= 0 || body.toString().indexOf(pass) >= 0;
                }
                if (typeof FormData !== 'undefined' && body instanceof FormData) {
                    var matched = false;
                    body.forEach(function(v) { if (String(v) === pass) matched = true; });
                    return matched;
                }
            } catch (e) {}
            return false;
        }
        function scanForms() {
            try {
                var all = queryAllInputs(document);
                var pws = all.filter(function(el) { return isPwInput(el) && isVisible(el); });
                if (pws.length > 0) {
                    var pw = pws[0];
                    try { pw.dataset.velPw = '1'; } catch (e) {}
                    var u = findUserInput(pw, pw.form || (pw.closest ? pw.closest('form') : null) || document);
                    bridge.onLoginFormDetected(location.href, !!u, true);
                }
                syncFilledDrafts();
                if (trackedPwEl && activeDraft && activeDraft.p && (!document.contains(trackedPwEl) || !isVisible(trackedPwEl))) {
                    reportSubmit(activeDraft);
                }
            } catch (e) {}
        }
        window.__velocityPwScan = scanForms;
        if (!window.__velocityPwInstalled) {
            window.__velocityPwInstalled = true;
            if (typeof HTMLFormElement !== 'undefined' && HTMLFormElement.prototype && HTMLFormElement.prototype.submit) {
                var origFormSubmit = HTMLFormElement.prototype.submit;
                HTMLFormElement.prototype.submit = function() {
                    try {
                        var pws = queryAllInputs(this).filter(isPwInput);
                        if (!captureFromPwList(pws)) captureAnyFilled();
                    } catch (e) {}
                    return origFormSubmit.apply(this, arguments);
                };
            }
            if (typeof window.fetch === 'function') {
                var origFetch = window.fetch;
                window.fetch = function(input, init) {
                    try {
                        var draft = activeDraft;
                        if (draft && draft.p && init && bodyContainsPassword(init.body, draft.p)) {
                            reportSubmit(draft);
                        }
                    } catch (e) {}
                    return origFetch.apply(this, arguments);
                };
            }
            if (typeof XMLHttpRequest !== 'undefined' && XMLHttpRequest.prototype && XMLHttpRequest.prototype.send) {
                var origXhrSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.send = function(body) {
                    try {
                        var draft = activeDraft;
                        if (draft && draft.p && bodyContainsPassword(body, draft.p)) {
                            reportSubmit(draft);
                        }
                    } catch (e) {}
                    return origXhrSend.apply(this, arguments);
                };
            }
            document.addEventListener('input', function(ev) {
                try { updateDraftFromEventTarget(eventElement(ev)); } catch (e) {}
            }, true);
            document.addEventListener('change', function(ev) {
                try { updateDraftFromEventTarget(eventElement(ev)); } catch (e) {}
            }, true);
            document.addEventListener('focusout', function(ev) {
                try { updateDraftFromEventTarget(eventElement(ev)); } catch (e) {}
            }, true);
            document.addEventListener('focusin', function(ev) {
                try {
                    var el = eventElement(ev);
                    if (el && el.tagName === 'INPUT') {
                        if (isPwInput(el)) {
                            try { el.dataset.velPw = '1'; } catch (ex) {}
                        }
                        scanForms();
                    }
                } catch (e) {}
            }, true);
            document.addEventListener('submit', function(ev) {
                try {
                    var target = ev.target && ev.target.querySelectorAll ? ev.target : document;
                    var pws = queryAllInputs(target).filter(isPwInput);
                    if (!captureFromPwList(pws)) {
                        captureAnyFilled();
                    }
                } catch (e) {}
            }, true);
            document.addEventListener('pointerdown', function(ev) {
                try {
                    if (isLikelyActionElement(eventElement(ev))) {
                        captureAnyFilled();
                    }
                } catch (e) {}
            }, true);
            document.addEventListener('touchend', function(ev) {
                try {
                    if (isLikelyActionElement(eventElement(ev))) {
                        captureAnyFilled();
                    }
                } catch (e) {}
            }, true);
            document.addEventListener('click', function(ev) {
                try {
                    if (isLikelyActionElement(eventElement(ev))) {
                        captureAnyFilled();
                    }
                } catch (e) {}
            }, true);
            document.addEventListener('keydown', function(ev) {
                try {
                    var code = ev.keyCode || ev.which || 0;
                    if (ev.key !== 'Enter' && ev.key !== 'Go' && code !== 13) return;
                    captureAnyFilled();
                } catch (e) {}
            }, true);
            window.addEventListener('pagehide', function() {
                try {
                    if (!captureAnyFilled() && activeDraft && activeDraft.p) reportSubmit(activeDraft);
                } catch (e) {}
            }, true);
            window.addEventListener('beforeunload', function() {
                try {
                    if (!captureAnyFilled() && activeDraft && activeDraft.p) reportSubmit(activeDraft);
                } catch (e) {}
            }, true);

            var observerInstalled = false;
            function installObserver() {
                if (observerInstalled || typeof MutationObserver === 'undefined' || !document.documentElement) return;
                observerInstalled = true;
                var timer = null;
                var obs = new MutationObserver(function() {
                    if (trackedPwEl && activeDraft && activeDraft.p && (!document.contains(trackedPwEl) || !isVisible(trackedPwEl))) {
                        reportSubmit(activeDraft);
                    }
                    if (timer) clearTimeout(timer);
                    timer = setTimeout(scanForms, 300);
                });
                obs.observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['style', 'class', 'hidden'] });
                scanForms();
            }
            if (document.documentElement) {
                installObserver();
            } else {
                document.addEventListener('DOMContentLoaded', installObserver, { once: true });
            }
        } else {
            scanForms();
        }
    })();
""".trimIndent()

private fun Context.findHostActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun canAuthenticateWithDevice(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bm = context.getSystemService(BiometricManager::class.java)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (bm != null && bm.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS) {
            return true
        }
    }
    val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    return km?.isDeviceSecure == true
}

@Composable
fun PasswordsScreen(
    onBack: () -> Unit,
    onFillCredential: ((SavedPasswordEntry) -> Unit)? = null,
    pageUrlForHighlight: String? = null,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val passwordStore = remember(context) { BrowserPasswordStore(context) }
    val keyguardManager = remember(context) {
        context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    }
    val deviceSecure = remember(context) { canAuthenticateWithDevice(context) }

    var entries by remember { mutableStateOf(passwordStore.getAll()) }
    var isUnlocked by remember { mutableStateOf(!deviceSecure) }
    var revealedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var searchQuery by remember { mutableStateOf("") }
    var confirmClearAll by remember { mutableStateOf(false) }

    val keyguardLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            isUnlocked = true
        }
    }

    val launchDeviceCredentialCheck: () -> Unit = {
        val activity = context.findHostActivity()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activity != null) {
            val handledWithBiometrics = runCatching {
                val builder = BiometricPrompt.Builder(activity)
                    .setTitle("Unlock Passwords")
                    .setSubtitle("Use biometrics or device PIN")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    builder.setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                } else {
                    @Suppress("DEPRECATION")
                    builder.setDeviceCredentialAllowed(true)
                }
                val prompt = builder.build()
                val cancellationSignal = CancellationSignal()
                val callback = object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        isUnlocked = true
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT ||
                            errorCode == BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS ||
                            errorCode == BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL
                        ) {
                            @Suppress("DEPRECATION")
                            val kmIntent = keyguardManager?.createConfirmDeviceCredentialIntent(
                                "Passwords",
                                "Verify your PIN or biometrics to show saved passwords"
                            )
                            if (kmIntent != null) {
                                runCatching { keyguardLauncher.launch(kmIntent) }
                            } else {
                                isUnlocked = true
                            }
                        }
                    }
                }
                prompt.authenticate(cancellationSignal, activity.mainExecutor, callback)
                true
            }.getOrDefault(false)
            if (!handledWithBiometrics) {
                @Suppress("DEPRECATION")
                val intent = keyguardManager?.createConfirmDeviceCredentialIntent(
                    "Passwords",
                    "Verify your PIN or biometrics to show saved passwords"
                )
                if (intent != null) {
                    runCatching { keyguardLauncher.launch(intent) }
                        .onFailure { isUnlocked = true }
                } else {
                    isUnlocked = true
                }
            }
        } else {
            @Suppress("DEPRECATION")
            val intent = keyguardManager?.createConfirmDeviceCredentialIntent(
                "Passwords",
                "Verify your PIN or biometrics to show saved passwords"
            )
            if (intent != null) {
                runCatching { keyguardLauncher.launch(intent) }
                    .onFailure { isUnlocked = true }
            } else {
                isUnlocked = true
            }
        }
    }

    LaunchedEffect(deviceSecure) {
        if (deviceSecure && !isUnlocked) {
            launchDeviceCredentialCheck()
        }
    }

    val pageHost = remember(pageUrlForHighlight) { BrowserPasswordStore.extractHost(pageUrlForHighlight) }
    val filteredEntries = remember(entries, searchQuery, pageHost) {
        val q = searchQuery.trim().lowercase(Locale.US)
        val base = if (q.isBlank()) {
            entries
        } else {
            entries.filter {
                it.host.contains(q) ||
                    it.origin.lowercase(Locale.US).contains(q) ||
                    it.username.lowercase(Locale.US).contains(q)
            }
        }
        if (pageHost != null) {
            base.sortedByDescending { BrowserPasswordStore.hostsMatch(it.host, pageHost) }
        } else {
            base
        }
    }

    val cardShape = RoundedCornerShape(10.dp)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Full-page header matching Settings screen
        Box(modifier = Modifier.fillMaxWidth()) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianColors.ElevatedCard, RoundedCornerShape(10.dp))
                    .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(10.dp))
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = ObsidianColors.OffWhite,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = "PASSWORDS",
                style = NeoPopTypography.HeadlineMedium.copy(fontSize = 18.sp),
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center)
            )
            if (isUnlocked && entries.isNotEmpty() && !confirmClearAll) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(8.dp))
                        .background(ObsidianColors.CoralRed.copy(alpha = 0.12f))
                        .clickable { confirmClearAll = true }
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "CLEAR",
                        style = NeoPopTypography.LabelUppercase.copy(
                            fontSize = 9.5.sp,
                            color = ObsidianColors.CoralRed
                        )
                    )
                }
            }
        }

        if (confirmClearAll) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(ObsidianColors.ElevatedCard, cardShape)
                    .border(1.dp, ObsidianColors.CoralRed.copy(alpha = 0.45f), cardShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Delete all saved passwords?",
                    style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(ObsidianColors.SubtleSurface)
                            .clickable { confirmClearAll = false }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "CANCEL",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 9.5.sp,
                                color = ObsidianColors.OffWhite
                            )
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(ObsidianColors.CoralRed)
                            .clickable {
                                passwordStore.clearAll()
                                entries = emptyList()
                                confirmClearAll = false
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "DELETE ALL",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 9.5.sp,
                                color = ObsidianColors.PureWhite
                            )
                        )
                    }
                }
            }
        }

        if (!isUnlocked) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(ObsidianColors.ElevatedCard, cardShape)
                        .border(1.dp, ObsidianColors.HairlineBorder, cardShape)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(ObsidianColors.SubtleSurface)
                            .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Fingerprint,
                            contentDescription = null,
                            tint = ObsidianColors.ElectricMint,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Text(
                        text = "Authentication required",
                        style = NeoPopTypography.TitleMedium.copy(
                            fontSize = 15.sp,
                            color = ObsidianColors.PureWhite
                        )
                    )
                    Text(
                        text = "Verify your PIN or biometrics to view saved passwords.",
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.MutedText),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    NeoPopButton(
                        onClick = launchDeviceCredentialCheck,
                        faceColor = ObsidianColors.ElectricMint,
                        edgeColor = ObsidianColors.ElectricMintDim,
                        bottomEdgeColor = ObsidianColors.ElectricMintDim,
                        height = 44.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = ObsidianColors.Background,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "UNLOCK WITH PIN OR BIOMETRICS",
                                style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                            )
                        }
                    }
                }
            }
        } else if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = null,
                        tint = ObsidianColors.MutedText,
                        modifier = Modifier.size(34.dp)
                    )
                    Text(
                        text = "NO SAVED PASSWORDS",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                    )
                    Text(
                        text = "Logins you save in the browser will appear here.",
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.MutedText),
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(ObsidianColors.ElevatedCard, cardShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, cardShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = ObsidianColors.MutedText,
                    modifier = Modifier.size(17.dp)
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search websites or usernames",
                            style = NeoPopTypography.BodyMedium.copy(
                                color = ObsidianColors.SubtleText
                            )
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = NeoPopTypography.BodyMedium.copy(
                            color = ObsidianColors.PureWhite
                        ),
                        cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear search",
                        tint = ObsidianColors.MutedText,
                        modifier = Modifier
                            .size(17.dp)
                            .clickable { searchQuery = "" }
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredEntries, key = { it.id }) { entry ->
                    val isRevealed = entry.id in revealedIds
                    val matchesCurrentPage = pageHost != null &&
                        BrowserPasswordStore.hostsMatch(entry.host, pageHost)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(ObsidianColors.ElevatedCard, cardShape)
                            .border(
                                1.dp,
                                if (matchesCurrentPage) ObsidianColors.ElectricMint.copy(alpha = 0.55f)
                                else ObsidianColors.HairlineBorder,
                                cardShape
                            )
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            WebsiteFavicon(
                                url = entry.origin,
                                fallbackTint = ObsidianColors.ElectricMint,
                                size = 22.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.host,
                                    style = NeoPopTypography.TitleMedium.copy(
                                        fontSize = 13.5.sp,
                                        color = ObsidianColors.PureWhite
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = entry.username.ifBlank { "(no username)" },
                                    style = NeoPopTypography.BodyMedium.copy(
                                        fontSize = 12.sp,
                                        color = ObsidianColors.OffWhite
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (matchesCurrentPage && onFillCredential != null) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(ObsidianColors.ElectricMint)
                                        .clickable {
                                            onFillCredential(entry)
                                            onBack()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = "FILL",
                                        style = NeoPopTypography.LabelUppercase.copy(
                                            fontSize = 9.5.sp,
                                            color = ObsidianColors.Background
                                        )
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    passwordStore.delete(entry.id)
                                    entries = passwordStore.getAll()
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete credential",
                                    tint = ObsidianColors.CoralRed,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }

                        HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (isRevealed) entry.password else "•".repeat(entry.password.length.coerceIn(8, 14)),
                                style = NeoPopTypography.MetricSmall.copy(
                                    fontSize = 12.sp,
                                    color = if (isRevealed) ObsidianColors.NeoGold else ObsidianColors.MutedText
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    revealedIds = if (isRevealed) {
                                        revealedIds - entry.id
                                    } else {
                                        revealedIds + entry.id
                                    }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = if (isRevealed) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (isRevealed) "Hide password" else "Show password",
                                    tint = ObsidianColors.OffWhite,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            if (entry.username.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(ObsidianColors.SubtleSurface)
                                        .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(6.dp))
                                        .clickable {
                                            copyToClipboard(context, "Username", entry.username, sensitive = false)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "USER",
                                        style = NeoPopTypography.LabelUppercase.copy(
                                            fontSize = 9.sp,
                                            color = ObsidianColors.OffWhite
                                        )
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    copyToClipboard(context, "Password", entry.password, sensitive = true)
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy password",
                                    tint = ObsidianColors.ElectricMint,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, value: String, sensitive: Boolean) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, value).apply {
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            description.extras = PersistableBundle().apply {
                putBoolean(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        ClipDescription.EXTRA_IS_SENSITIVE
                    } else {
                        "android.content.extra.IS_SENSITIVE"
                    },
                    true
                )
            }
        }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}
