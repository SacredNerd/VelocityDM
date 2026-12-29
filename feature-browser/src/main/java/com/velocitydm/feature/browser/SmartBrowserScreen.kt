package com.velocitydm.feature.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Log
import android.widget.Toast
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.webkit.ProfileStore
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.velocitydm.core.ui.util.Formatters
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

private const val INCOGNITO_PROFILE_NAME = "velocity_incognito"

private fun activeCookieManagerFor(isIncognito: Boolean): CookieManager {
    if (isIncognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        runCatching {
            return ProfileStore.getInstance().getOrCreateProfile(INCOGNITO_PROFILE_NAME).cookieManager
        }
    }
    return CookieManager.getInstance()
}

private fun cleanupIncognitoProfile() {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        runCatching {
            val store = ProfileStore.getInstance()
            if (store.allProfileNames.contains(INCOGNITO_PROFILE_NAME)) {
                val profile = store.getProfile(INCOGNITO_PROFILE_NAME)
                profile?.cookieManager?.removeAllCookies(null)
                profile?.cookieManager?.flush()
                profile?.webStorage?.deleteAllData()
                store.deleteProfile(INCOGNITO_PROFILE_NAME)
            }
        }
    } else {
        runCatching {
            CookieManager.getInstance().removeSessionCookies(null)
            CookieManager.getInstance().flush()
        }
    }
}

private const val HOME_URL = "velocity://home"
private const val BLOCKED_PAGE_BASE_URL = "https://velocity-blocked.invalid/"

private fun showAdultBlockedPage(view: WebView?, blockedUrl: String) {
    (view as? BackgroundMediaWebView)?.blockedAdultTargetUrl = blockedUrl
    view?.stopLoading()
    view?.loadDataWithBaseURL(
        BLOCKED_PAGE_BASE_URL,
        UBlockFilterRepository.buildAdultBlockedHtml(blockedUrl),
        "text/html",
        "utf-8",
        null
    )
}

private fun buildViewportMetaJs(isDesktop: Boolean): String {
    val desktopJs = if (isDesktop) "true" else "false"
    return """
        (function() {
            try {
                var head = document.head || document.getElementsByTagName('head')[0] || document.documentElement;
                if (!head) return;
                var meta = document.querySelector('meta[name="viewport"]');
                if ($desktopJs) {
                    if (!meta) {
                        meta = document.createElement('meta');
                        meta.setAttribute('name', 'viewport');
                        head.appendChild(meta);
                    }
                    meta.setAttribute('content', 'width=1280, initial-scale=0.3, minimum-scale=0.1, maximum-scale=5.0, user-scalable=yes');
                } else if (meta) {
                    var content = meta.getAttribute('content') || '';
                    if (/user-scalable\s*=\s*(no|0)/i.test(content) || /maximum-scale\s*=\s*1(\.0+)?(\b|$)/i.test(content)) {
                        var updated = content
                            .replace(/user-scalable\s*=\s*(no|0)/gi, 'user-scalable=yes')
                            .replace(/maximum-scale\s*=\s*[0-9.]+/gi, 'maximum-scale=5.0');
                        if (!/user-scalable/i.test(updated)) updated += ', user-scalable=yes';
                        if (!/maximum-scale/i.test(updated)) updated += ', maximum-scale=5.0';
                        meta.setAttribute('content', updated);
                    }
                }
            } catch (_) {}
        })();
    """.trimIndent()
}

private fun captureWebViewThumbnail(wv: WebView): Bitmap? {
    val width = wv.width
    val height = wv.height
    if (width <= 0 || height <= 0) return null
    return runCatching {
        val scale = (360f / width.toFloat()).coerceIn(0.1f, 0.5f)
        val bmpW = (width * scale).roundToInt().coerceIn(64, 360)
        val bmpH = (height * scale).roundToInt().coerceIn(64, 720)
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        wv.draw(canvas)
        bitmap
    }.getOrNull()
}

private data class BackHistoryEntry(
    val title: String,
    val url: String,
    val steps: Int
)

internal fun canonicalYouTubeWatchUrl(rawUrl: String): String? {
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.US) ?: return null
    val path = uri.path.orEmpty()
    if (host == "youtu.be" || host.endsWith(".youtu.be")) {
        val id = path.trim('/').substringBefore('/').trim()
        return id.takeIf { it.isNotEmpty() }?.let { "https://www.youtube.com/watch?v=$it" }
    }
    val isYtHost = host == "youtube.com" ||
        host.endsWith(".youtube.com") ||
        host == "youtube-nocookie.com" ||
        host.endsWith(".youtube-nocookie.com")
    if (!isYtHost) return null
    val query = uri.rawQuery.orEmpty()
    val vParam = query.split('&')
        .firstOrNull { it.startsWith("v=", ignoreCase = true) }
        ?.substringAfter('=')
        ?.substringBefore('#')
        ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
        ?.trim()
    if (!vParam.isNullOrEmpty()) {
        return "https://www.youtube.com/watch?v=$vParam"
    }
    val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
    if (segments.size >= 2 && segments[0] in setOf("shorts", "live", "embed")) {
        val id = segments[1].trim()
        if (id.isNotEmpty()) return "https://www.youtube.com/watch?v=$id"
    }
    return null
}

internal fun hasResolvableSocialMediaUrl(rawUrl: String): Boolean {
    if (canonicalYouTubeWatchUrl(rawUrl) != null) return true
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
    val host = uri.host?.lowercase(Locale.US) ?: return false
    val isYtHost = host == "youtube.com" ||
        host.endsWith(".youtube.com") ||
        host == "youtu.be" ||
        host.endsWith(".youtu.be") ||
        host == "youtube-nocookie.com" ||
        host.endsWith(".youtube-nocookie.com")
    if (isYtHost) {
        // Bare YouTube / YT Music browse pages (/, /explore, /search, /library) have no video ID yet
        return false
    }
    val isSocial = SOCIAL_MEDIA_HOSTS.any { target -> host == target || host.endsWith(".$target") }
    return isSocial && uri.path.orEmpty().trim('/').isNotEmpty()
}

private const val CHROME_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 15; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"
private const val CHROME_DESKTOP_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"

private fun buildChromeUaShimJs(isDesktop: Boolean): String {
    val mobileJs = if (isDesktop) "false" else "true"
    val platformJs = if (isDesktop) "Linux" else "Android"
    val archJs = if (isDesktop) "x86" else "arm"
    val modelJs = if (isDesktop) "" else "K"
    val platformVersionJs = if (isDesktop) "6.5.0" else "15.0.0"
    return """
        (function() {
            try {
                if (!('userAgentData' in navigator) && !(window.Navigator && 'userAgentData' in Navigator.prototype)) {
                    return;
                }
                var isMobile = $mobileJs;
                var brands = [
                    { brand: 'Chromium', version: '136' },
                    { brand: 'Google Chrome', version: '136' },
                    { brand: 'Not.A/Brand', version: '99' }
                ];
                var fullVersionList = [
                    { brand: 'Chromium', version: '136.0.0.0' },
                    { brand: 'Google Chrome', version: '136.0.0.0' },
                    { brand: 'Not.A/Brand', version: '99.0.0.0' }
                ];
                var uaData = {
                    brands: brands,
                    mobile: isMobile,
                    platform: '$platformJs',
                    getHighEntropyValues: function(hints) {
                        return Promise.resolve({
                            brands: brands,
                            mobile: isMobile,
                            platform: '$platformJs',
                            platformVersion: '$platformVersionJs',
                            architecture: '$archJs',
                            bitness: '64',
                            model: '$modelJs',
                            uaFullVersion: '136.0.0.0',
                            fullVersionList: fullVersionList,
                            wow64: false
                        });
                    },
                    toJSON: function() {
                        return {
                            brands: brands,
                            mobile: isMobile,
                            platform: '$platformJs'
                        };
                    }
                };
                if (window.Navigator && Navigator.prototype) {
                    try {
                        Object.defineProperty(Navigator.prototype, 'userAgentData', {
                            configurable: true,
                            get: function() { return uaData; }
                        });
                    } catch (_) {}
                }
                try {
                    Object.defineProperty(navigator, 'userAgentData', {
                        configurable: true,
                        get: function() { return uaData; }
                    });
                } catch (_) {}
            } catch (_) {}
        })();
    """.trimIndent()
}

private val BrowserPillShape = RoundedCornerShape(8.dp)
private val BrowserFieldShape = RoundedCornerShape(10.dp)
private val BrowserSurfaceShape = RoundedCornerShape(12.dp)
private val BrowserBottomSheetShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)

data class BrowserDownloadCapture(
    val url: String,
    val fileName: String?,
    val cookies: String?,
    val userAgent: String?,
    val referer: String?,
    val relativeDir: String? = null,
    val preselectedFormatId: String? = null
)

data class BrowserResolvedMediaFormat(
    val id: String,
    val label: String,
    val title: String,
    val ext: String,
    val isAudioOnly: Boolean = false,
    val estimatedBytes: Long = 0L,
    val pageUrl: String = ""
)

private data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val url: String = HOME_URL,
    val title: String = "New Tab",
    val isIncognito: Boolean = false
)

internal data class AutocompleteItem(
    val title: String,
    val url: String,
    val isHistory: Boolean
)

private val COMMON_DOMAINS = listOf(
    "youtube.com",
    "music.youtube.com",
    "github.com",
    "reddit.com",
    "google.com",
    "wikipedia.org",
    "instagram.com",
    "x.com",
    "stackoverflow.com",
    "archive.org",
    "huggingface.co"
)

private val SOCIAL_MEDIA_HOSTS = listOf(
    "youtube.com",
    "music.youtube.com",
    "youtu.be",
    "instagram.com",
    "x.com",
    "twitter.com",
    "tiktok.com",
    "reddit.com",
    "vimeo.com",
    "facebook.com"
)

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface UBlockFilterEntryPoint {
    fun uBlockFilterRepository(): UBlockFilterRepository
}

private val AD_SKIPPER_JS = """
    (function() {
        if (window.__velocityAdGuard) return;
        window.__velocityAdGuard = true;

        var host = String(location.hostname || '').toLowerCase();
        var isYouTube = /(^|\.)(youtube\.com|youtu\.be|youtube-nocookie\.com)$/.test(host);

        // Defuse ad/popunder window.open calls cleanly without interfering with player internals
        try {
            var _origOpen = window.open;
            window.open = function(url, name, specs) {
                var s = String(url || '').toLowerCase();
                if (!s || s === 'about:blank' ||
                    s.indexOf('doubleclick.') !== -1 ||
                    s.indexOf('googlesyndication.') !== -1 ||
                    s.indexOf('popads.') !== -1 ||
                    s.indexOf('popcash.') !== -1 ||
                    s.indexOf('adsterra') !== -1 ||
                    s.indexOf('propeller') !== -1 ||
                    s.indexOf('exoclick.') !== -1 ||
                    s.indexOf('clickadu.') !== -1 ||
                    s.indexOf('hilltopads.') !== -1 ||
                    s.indexOf('mgid.') !== -1 ||
                    s.indexOf('/afu.php') !== -1) {
                    return null;
                }
                return _origOpen ? _origOpen.apply(this, arguments) : null;
            };
        } catch (_) {}

        if (!isYouTube) return;

        function stripAdKeys(obj, depth) {
            if (!obj || typeof obj !== 'object' || (depth || 0) > 4) return obj;
            var d = depth || 0;
            if (Array.isArray(obj)) {
                for (var i = 0; i < obj.length; i++) {
                    stripAdKeys(obj[i], d + 1);
                }
                return obj;
            }
            if ('adPlacements' in obj) delete obj.adPlacements;
            if ('playerAds' in obj) delete obj.playerAds;
            if ('adSlots' in obj) delete obj.adSlots;
            if (obj.playerResponse && typeof obj.playerResponse === 'object') {
                stripAdKeys(obj.playerResponse, d + 1);
            }
            return obj;
        }

        function notifyWatchFromObj(obj) {
            try {
                if (!obj || typeof obj !== 'object') return;
                var vd = obj.videoDetails || (obj.playerResponse && obj.playerResponse.videoDetails);
                if (vd && vd.videoId && window.VelocityMediaSnifferBridge && window.VelocityMediaSnifferBridge.onWatchMedia) {
                    window.VelocityMediaSnifferBridge.onWatchMedia(
                        'https://www.youtube.com/watch?v=' + String(vd.videoId),
                        vd.title ? String(vd.title) : (document.title || '')
                    );
                }
            } catch (_) {}
        }

        // Trap window.ytInitialPlayerResponse
        try {
            var _ytInitResp = window.ytInitialPlayerResponse;
            if (_ytInitResp && typeof _ytInitResp === 'object') {
                notifyWatchFromObj(_ytInitResp);
                stripAdKeys(_ytInitResp);
            }
            Object.defineProperty(window, 'ytInitialPlayerResponse', {
                configurable: true,
                get: function() { return _ytInitResp; },
                set: function(val) {
                    notifyWatchFromObj(val);
                    _ytInitResp = stripAdKeys(val);
                }
            });
        } catch (_) {}

        // Hook JSON.parse for strings containing ad keys
        try {
            var _origParse = JSON.parse;
            JSON.parse = function(text, reviver) {
                var parsed = _origParse.call(this, text, reviver);
                if (typeof text === 'string' && (text.indexOf('adPlacements') !== -1 || text.indexOf('playerAds') !== -1 || text.indexOf('adSlots') !== -1)) {
                    stripAdKeys(parsed);
                }
                return parsed;
            };
        } catch (_) {}

        // Hook Response.prototype.json
        try {
            var _origResJson = Response.prototype.json;
            Response.prototype.json = function() {
                var url = this.url || '';
                return _origResJson.apply(this, arguments).then(function(data) {
                    if (url.indexOf('/youtubei/v1/player') !== -1 || url.indexOf('/youtubei/v1/next') !== -1) {
                        if (url.indexOf('/youtubei/v1/player') !== -1) notifyWatchFromObj(data);
                        stripAdKeys(data);
                    }
                    return data;
                });
            };
        } catch (_) {}

        // Hook window.fetch for /youtubei/v1/player
        try {
            var _origFetch = window.fetch;
            window.fetch = function(input) {
                var reqUrl = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                return _origFetch.apply(this, arguments).then(function(resp) {
                    if (reqUrl.indexOf('/youtubei/v1/player') !== -1 && resp && resp.clone) {
                        var cloned = resp.clone();
                        return cloned.text().then(function(bodyText) {
                            try {
                                var json = JSON.parse(bodyText);
                                notifyWatchFromObj(json);
                                stripAdKeys(json);
                                return new Response(JSON.stringify(json), {
                                    status: resp.status,
                                    statusText: resp.statusText,
                                    headers: resp.headers
                                });
                            } catch (_) {
                                return resp;
                            }
                        }).catch(function() { return resp; });
                    }
                    return resp;
                });
            };
        } catch (_) {}

        function ensureStyle() {
            if (document.getElementById('__velocity_ad_style')) return;
            var style = document.createElement('style');
            style.id = '__velocity_ad_style';
            style.textContent = [
                'ytm-ad-slot-renderer',
                'ytm-promoted-sparkles-web-renderer',
                'ytm-promoted-video-renderer',
                'ytm-in-feed-ad-layout-renderer',
                'ad-slot-renderer',
                '#player-ads',
                '.ytp-ad-overlay-container'
            ].join(',') + '{ display: none !important; visibility: hidden !important; height: 0 !important; min-height: 0 !important; }';
            (document.head || document.documentElement).appendChild(style);
        }

        function updateAdBanner(active, remainingSec) {
            var existing = document.getElementById('__velocity_ad_banner');
            if (!active) {
                if (existing && existing.parentNode) existing.parentNode.removeChild(existing);
                return;
            }
            var hostEl = document.getElementById('movie_player') || document.querySelector('.html5-video-player') || document.body;
            if (!hostEl) return;
            if (!existing) {
                existing = document.createElement('div');
                existing.id = '__velocity_ad_banner';
                existing.style.cssText = 'position:absolute;inset:0;z-index:99999;display:flex;align-items:center;justify-content:center;background:rgba(13,13,13,0.92);color:#00E676;font-family:monospace;font-size:13px;font-weight:700;letter-spacing:1px;border:1px solid #2A2A2A;pointer-events:none;';
                hostEl.appendChild(existing);
            }
            existing.textContent = (remainingSec && remainingSec > 0)
                ? ('Loading video in ' + Math.ceil(remainingSec) + 's...')
                : 'Loading video...';
        }

        function sweepAds() {
            ensureStyle();
            var skipBtns = document.querySelectorAll('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
            for (var s = 0; s < skipBtns.length; s++) {
                var btn = skipBtns[s];
                if (btn && btn.offsetParent !== null) {
                    btn.click();
                }
            }

            var adPlayer = document.querySelector('.ad-showing, .ad-interrupting');
            if (adPlayer) {
                var remaining = 0;
                var videos = document.querySelectorAll('video');
                for (var v = 0; v < videos.length; v++) {
                    var vid = videos[v];
                    vid.muted = true;
                    if (isFinite(vid.duration) && vid.duration > 0) {
                        remaining = Math.max(0, vid.duration - vid.currentTime);
                        vid.currentTime = vid.duration;
                    } else {
                        vid.playbackRate = 16;
                    }
                }
                updateAdBanner(true, remaining);
            } else {
                updateAdBanner(false, 0);
            }

            var ytPromos = document.querySelectorAll('ytm-ad-slot-renderer, ytm-promoted-sparkles-web-renderer, ytm-promoted-video-renderer, ytm-in-feed-ad-layout-renderer, ad-slot-renderer');
            for (var j = 0; j < ytPromos.length; j++) {
                ytPromos[j].style.display = 'none';
            }
        }

        sweepAds();
        var observer = new MutationObserver(sweepAds);
        if (document.body || document.documentElement) {
            observer.observe(document.body || document.documentElement, { childList: true, subtree: true });
        }
        setInterval(sweepAds, 350);
    })();
""".trimIndent()

private val MEDIA_SNIFFER_JS = """
    (function() {
        if (window.__velocitySnifferLoaded) return;
        window.__velocitySnifferLoaded = true;

        function notifyDrm(reason) {
            try {
                if (window.VelocityMediaSnifferBridge && window.VelocityMediaSnifferBridge.onDrmDetected) {
                    window.VelocityMediaSnifferBridge.onDrmDetected(String(reason || 'eme'));
                }
            } catch (_) {}
        }

        function isPotentialMedia(url, ct) {
            var c = String(ct || '').toLowerCase();
            if (c.indexOf('video/') === 0 || c.indexOf('audio/') === 0 ||
                c.indexOf('mpegurl') !== -1 || c.indexOf('dash+xml') !== -1) {
                return true;
            }
            var u = String(url || '').toLowerCase().split('#')[0].split('?')[0];
            return /\.(mp4|m4v|webm|mkv|mov|avi|flv|3gp|m3u8|mpd|mp3|m4a|aac|flac|ogg|opus|wav|zip|rar|7z|pdf|apk|torrent)$/.test(u);
        }

        function notifyCandidate(url, mime) {
            try {
                if (!url || typeof url !== 'string') return;
                if (url.indexOf('http://') !== 0 && url.indexOf('https://') !== 0) return;
                if (!isPotentialMedia(url, mime)) return;
                if (window.VelocityMediaSnifferBridge && window.VelocityMediaSnifferBridge.onMediaCandidate) {
                    window.VelocityMediaSnifferBridge.onMediaCandidate(url, mime || '', document.title || '');
                }
            } catch (_) {}
        }

        var __lastWatchUrl = '';
        function notifyWatchMedia(watchUrl, title) {
            try {
                if (!watchUrl || typeof watchUrl !== 'string') return;
                if (watchUrl === __lastWatchUrl) return;
                __lastWatchUrl = watchUrl;
                if (window.VelocityMediaSnifferBridge && window.VelocityMediaSnifferBridge.onWatchMedia) {
                    window.VelocityMediaSnifferBridge.onWatchMedia(watchUrl, title || document.title || '');
                }
            } catch (_) {}
        }

        function inspectYtPayloadForWatch(obj) {
            try {
                if (!obj || typeof obj !== 'object') return;
                var vd = obj.videoDetails || (obj.playerResponse && obj.playerResponse.videoDetails);
                if (vd && vd.videoId) {
                    notifyWatchMedia(
                        'https://www.youtube.com/watch?v=' + String(vd.videoId),
                        vd.title ? String(vd.title) : (document.title || '')
                    );
                }
            } catch (_) {}
        }

        try {
            if (navigator.requestMediaKeySystemAccess) {
                var origRmk = navigator.requestMediaKeySystemAccess.bind(navigator);
                navigator.requestMediaKeySystemAccess = function(keySystem, configs) {
                    notifyDrm('eme:' + keySystem);
                    return origRmk(keySystem, configs);
                };
            }
        } catch (_) {}

        try {
            if (window.HTMLMediaElement && HTMLMediaElement.prototype.setMediaKeys) {
                var origSetKeys = HTMLMediaElement.prototype.setMediaKeys;
                HTMLMediaElement.prototype.setMediaKeys = function(mediaKeys) {
                    if (mediaKeys) notifyDrm('setMediaKeys');
                    return origSetKeys.apply(this, arguments);
                };
            }
        } catch (_) {}

        document.addEventListener('encrypted', function() {
            notifyDrm('encrypted_event');
        }, true);

        function scanMediaElements() {
            try {
                var els = document.querySelectorAll('audio, video, source');
                for (var i = 0; i < els.length; i++) {
                    var el = els[i];
                    var src = el.currentSrc || el.src || el.getAttribute('src');
                    var type = el.type || el.getAttribute('type') || '';
                    if (src) notifyCandidate(src, type);
                }
                var host = String(location.hostname || '').toLowerCase();
                if (/(^|\.)(youtube\.com|youtu\.be|youtube-nocookie\.com)$/.test(host)) {
                    var href = String(location.href || '');
                    var matchHref = href.match(/[?&]v=([A-Za-z0-9_-]{6,})/);
                    if (matchHref && matchHref[1]) {
                        notifyWatchMedia('https://www.youtube.com/watch?v=' + matchHref[1], document.title || '');
                    } else {
                        var barLink = document.querySelector('ytmusic-player-bar a[href*="watch?v="], ytm-player a[href*="watch?v="], a.ytp-title-link[href*="watch?v="]');
                        var barHref = barLink ? (barLink.getAttribute('href') || '') : '';
                        var matchBar = barHref.match(/[?&]v=([A-Za-z0-9_-]{6,})/);
                        if (matchBar && matchBar[1]) {
                            var metaTitle = (navigator.mediaSession && navigator.mediaSession.metadata && navigator.mediaSession.metadata.title) || barLink.textContent || document.title || '';
                            notifyWatchMedia('https://www.youtube.com/watch?v=' + matchBar[1], metaTitle);
                        } else if (window.ytInitialPlayerResponse) {
                            inspectYtPayloadForWatch(window.ytInitialPlayerResponse);
                        }
                    }
                }
            } catch (_) {}
        }

        try {
            var origFetch = window.fetch;
            if (origFetch) {
                window.fetch = function(input, init) {
                    var reqUrl = typeof input === 'string' ? input : (input && input.url ? input.url : '');
                    return origFetch.apply(this, arguments).then(function(resp) {
                        try {
                            var ct = resp && resp.headers ? (resp.headers.get('content-type') || '') : '';
                            if (reqUrl) notifyCandidate(reqUrl, ct);
                            if (resp && resp.url && resp.url !== reqUrl) notifyCandidate(resp.url, ct);
                            if (reqUrl && reqUrl.indexOf('/youtubei/v1/player') !== -1 && resp && resp.clone) {
                                resp.clone().json().then(inspectYtPayloadForWatch).catch(function() {});
                            }
                        } catch (_) {}
                        return resp;
                    });
                };
            }
        } catch (_) {}

        try {
            var origXhrOpen = XMLHttpRequest.prototype.open;
            XMLHttpRequest.prototype.open = function(method, url) {
                this.__vSniffUrl = typeof url === 'string' ? url : '';
                return origXhrOpen.apply(this, arguments);
            };
            var origXhrSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.send = function() {
                this.addEventListener('load', function() {
                    try {
                        var ct = this.getResponseHeader('content-type') || '';
                        var target = this.responseURL || this.__vSniffUrl || '';
                        if (target) notifyCandidate(target, ct);
                        if (target && target.indexOf('/youtubei/v1/player') !== -1 && typeof this.responseText === 'string' && this.responseText.length > 0) {
                            inspectYtPayloadForWatch(JSON.parse(this.responseText));
                        }
                    } catch (_) {}
                });
                return origXhrSend.apply(this, arguments);
            };
        } catch (_) {}

        scanMediaElements();
        setInterval(scanMediaElements, 2500);
    })();
""".trimIndent()

private class MediaSnifferJsBridge(
    private val tabId: String,
    private val mainHandler: Handler,
    private val onDrm: (tabId: String, reason: String) -> Unit,
    private val onCandidate: (tabId: String, url: String, mimeType: String?, title: String?) -> Unit,
    private val onWatchMedia: (tabId: String, watchUrl: String, title: String?) -> Unit = { _, _, _ -> }
) {
    @JavascriptInterface
    fun onDrmDetected(reason: String?) {
        mainHandler.post {
            onDrm(tabId, reason ?: "eme")
        }
    }

    @JavascriptInterface
    fun onMediaCandidate(url: String?, mimeType: String?, title: String?) {
        if (url.isNullOrBlank()) return
        mainHandler.post {
            onCandidate(tabId, url, mimeType?.takeIf { it.isNotBlank() }, title?.takeIf { it.isNotBlank() })
        }
    }

    @JavascriptInterface
    fun onWatchMedia(watchUrl: String?, title: String?) {
        if (watchUrl.isNullOrBlank()) return
        mainHandler.post {
            onWatchMedia(tabId, watchUrl, title?.takeIf { it.isNotBlank() })
        }
    }
}

private val MEDIA_BRIDGE_JS = """
    (function() {
        if (window.__velocityMediaBridgeLoaded) return;
        window.__velocityMediaBridgeLoaded = true;
        window.__velocityMediaActive = false;

        try {
            var hiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden') || Object.getOwnPropertyDescriptor(document, 'hidden');
            var visDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState') || Object.getOwnPropertyDescriptor(document, 'visibilityState');
            if (hiddenDesc && hiddenDesc.get) {
                Object.defineProperty(document, 'hidden', {
                    configurable: true,
                    get: function() {
                        return window.__velocityMediaActive ? false : hiddenDesc.get.call(document);
                    }
                });
            }
            if (visDesc && visDesc.get) {
                Object.defineProperty(document, 'visibilityState', {
                    configurable: true,
                    get: function() {
                        return window.__velocityMediaActive ? 'visible' : visDesc.get.call(document);
                    }
                });
            }
            var blockVisibility = function(e) {
                if (window.__velocityMediaActive) {
                    e.stopImmediatePropagation();
                }
            };
            window.addEventListener('visibilitychange', blockVisibility, true);
            document.addEventListener('visibilitychange', blockVisibility, true);
            window.addEventListener('webkitvisibilitychange', blockVisibility, true);
            document.addEventListener('webkitvisibilitychange', blockVisibility, true);
        } catch (_) {}

        var _handlers = {};
        var _capturedMeta = null;
        var _activeEl = null;
        var _lastSentAt = 0;
        var _lastSignature = '';

        try {
            if (navigator.mediaSession) {
                var origSetActionHandler = navigator.mediaSession.setActionHandler.bind(navigator.mediaSession);
                navigator.mediaSession.setActionHandler = function(action, handler) {
                    if (handler) {
                        _handlers[action] = handler;
                    } else {
                        delete _handlers[action];
                    }
                    return origSetActionHandler(action, handler);
                };

                var msProto = Object.getPrototypeOf(navigator.mediaSession);
                var metaDesc = msProto ? Object.getOwnPropertyDescriptor(msProto, 'metadata') : null;
                if (metaDesc && metaDesc.get && metaDesc.set) {
                    Object.defineProperty(navigator.mediaSession, 'metadata', {
                        configurable: true,
                        get: function() {
                            return metaDesc.get.call(navigator.mediaSession);
                        },
                        set: function(val) {
                            _capturedMeta = val;
                            metaDesc.set.call(navigator.mediaSession, val);
                            setTimeout(function() { pushState(true); }, 50);
                        }
                    });
                }
            }
        } catch (_) {}

        function isAudibleMedia(el) {
            return el && !el.muted && (el.volume === undefined || el.volume > 0);
        }

        function findActiveMedia() {
            var els = document.querySelectorAll('video, audio');
            for (var i = 0; i < els.length; i++) {
                if (!els[i].paused && !els[i].ended && els[i].readyState > 0 && isAudibleMedia(els[i])) {
                    _activeEl = els[i];
                    return els[i];
                }
            }
            if (_activeEl && _activeEl.isConnected && isAudibleMedia(_activeEl)) return _activeEl;
            for (var j = 0; j < els.length; j++) {
                if ((els[j].currentSrc || els[j].src) && isAudibleMedia(els[j])) {
                    _activeEl = els[j];
                    return els[j];
                }
            }
            return null;
        }

        function resolveMetadata(el) {
            var meta = _capturedMeta || (navigator.mediaSession && navigator.mediaSession.metadata);
            var title = (meta && meta.title) ? meta.title : (document.title || location.hostname || 'Playing Media');
            var artist = (meta && meta.artist) ? meta.artist : (location.hostname || '').replace(/^www\./, '');
            var album = (meta && meta.album) ? meta.album : '';
            var artwork = '';
            if (meta && meta.artwork && meta.artwork.length > 0) {
                var lastArt = meta.artwork[meta.artwork.length - 1];
                var firstArt = meta.artwork[0];
                artwork = (lastArt && lastArt.src) || (firstArt && firstArt.src) || '';
            }
            if (!artwork && el && el.tagName === 'VIDEO' && el.poster) {
                artwork = el.poster;
            }
            if (!artwork) {
                var og = document.querySelector('meta[property="og:image"], meta[name="twitter:image"]');
                if (og && og.content) artwork = og.content;
            }
            return { title: title, artist: artist, album: album, artwork: artwork };
        }

        function pushState(force) {
            if (!window.VelocityMediaBridge) return;
            var el = findActiveMedia();
            if (!el) return;
            var isPlaying = !el.paused && !el.ended;
            if (!isPlaying && !window.__velocityMediaActive) return;

            var now = Date.now();
            var info = resolveMetadata(el);
            var posMs = isFinite(el.currentTime) ? el.currentTime * 1000 : 0;
            var durMs = (isFinite(el.duration) && el.duration > 0) ? el.duration * 1000 : -1;
            var rate = isFinite(el.playbackRate) && el.playbackRate > 0 ? el.playbackRate : 1;
            var sig = isPlaying + '|' + info.title + '|' + info.artist + '|' + info.artwork + '|' + Math.round(durMs / 1000);

            if (!force && sig === _lastSignature && (now - _lastSentAt) < 1000) return;
            _lastSentAt = now;
            _lastSignature = sig;

            window.VelocityMediaBridge.onMediaState(
                isPlaying,
                info.title,
                info.artist,
                info.album,
                info.artwork,
                posMs,
                durMs,
                rate
            );
        }

        function onMediaEvent(e) {
            var target = e && e.target;
            if (!target || (target.tagName !== 'VIDEO' && target.tagName !== 'AUDIO')) return;
            if (e.type === 'play' || e.type === 'playing') {
                if (!isAudibleMedia(target)) return;
                _activeEl = target;
                window.__velocityMediaActive = true;
                pushState(true);
            } else if (e.type === 'pause') {
                if (target === _activeEl) pushState(true);
            } else if (e.type === 'ended') {
                if (target === _activeEl && window.VelocityMediaBridge) {
                    window.VelocityMediaBridge.onMediaEnded();
                }
            } else if (e.type === 'loadedmetadata' || e.type === 'durationchange' || e.type === 'ratechange' || e.type === 'volumechange') {
                if (target === _activeEl || isAudibleMedia(target)) {
                    pushState(true);
                }
            } else if (e.type === 'timeupdate') {
                if (target === _activeEl) pushState(false);
            }
        }

        ['play', 'playing', 'pause', 'ended', 'loadedmetadata', 'durationchange', 'ratechange', 'volumechange', 'timeupdate'].forEach(function(evt) {
            document.addEventListener(evt, onMediaEvent, true);
        });

        setInterval(function() {
            if (window.__velocityMediaActive) {
                pushState(false);
            }
        }, 1500);

        window.__velocityMediaControl = function(cmd, arg) {
            var el = findActiveMedia();
            try {
                if (cmd === 'play') {
                    window.__velocityMediaActive = true;
                    if (_handlers['play']) {
                        _handlers['play']({ action: 'play' });
                    }
                    if (el && el.paused) {
                        var p = el.play();
                        if (p && p.catch) p.catch(function() {});
                    }
                    setTimeout(function() { pushState(true); }, 100);
                } else if (cmd === 'pause') {
                    if (_handlers['pause']) {
                        _handlers['pause']({ action: 'pause' });
                    }
                    if (el && !el.paused) {
                        el.pause();
                    }
                    setTimeout(function() { pushState(true); }, 100);
                } else if (cmd === 'seek') {
                    var sec = (arg || 0) / 1000.0;
                    if (_handlers['seekto']) {
                        _handlers['seekto']({ action: 'seekto', seekTime: sec });
                    } else if (el) {
                        el.currentTime = sec;
                    }
                    setTimeout(function() { pushState(true); }, 100);
                } else if (cmd === 'next') {
                    if (_handlers['nexttrack']) {
                        _handlers['nexttrack']({ action: 'nexttrack' });
                    } else {
                        var nextBtn = document.querySelector('.ytp-next-button, tp-yt-paper-icon-button.next-button, .next-button, [aria-label="Next"], [aria-label*="Next track"], [aria-label*="Next video"]');
                        if (nextBtn) {
                            nextBtn.click();
                        } else if (el && isFinite(el.currentTime)) {
                            el.currentTime = el.currentTime + 10;
                        }
                    }
                    setTimeout(function() { pushState(true); }, 250);
                } else if (cmd === 'prev') {
                    if (_handlers['previoustrack']) {
                        _handlers['previoustrack']({ action: 'previoustrack' });
                    } else if (el && isFinite(el.currentTime) && el.currentTime > 3) {
                        el.currentTime = 0;
                    } else {
                        var prevBtn = document.querySelector('.ytp-prev-button, tp-yt-paper-icon-button.previous-button, .previous-button, [aria-label="Previous"], [aria-label*="Previous track"], [aria-label*="Previous video"]');
                        if (prevBtn) {
                            prevBtn.click();
                        } else if (el && isFinite(el.currentTime)) {
                            el.currentTime = Math.max(0, el.currentTime - 10);
                        }
                    }
                    setTimeout(function() { pushState(true); }, 250);
                }
            } catch (_) {}
        };
    })();
""".trimIndent()

private const val DOM_GRAB_EXTRACTOR_JS = """
    (function() {
        try {
            var out = [];
            var seen = {};
            var nodes = document.querySelectorAll('a[href], video, audio, source, img, track, embed, [data-src], [data-url], [data-href]');
            for (var i = 0; i < nodes.length; i++) {
                var el = nodes[i];
                var cands = [
                    el.href,
                    el.currentSrc,
                    el.src,
                    el.getAttribute('href'),
                    el.getAttribute('src'),
                    el.getAttribute('data-src'),
                    el.getAttribute('data-url'),
                    el.getAttribute('data-href')
                ];
                for (var j = 0; j < cands.length; j++) {
                    var u = cands[j];
                    if (u && typeof u === 'string') {
                        try {
                            if (u.indexOf('http') !== 0) {
                                u = new URL(u, document.baseURI).href;
                            }
                        } catch (_) {}
                        if (u.indexOf('http') === 0 && !seen[u]) {
                            seen[u] = true;
                            out.push(u);
                        }
                    }
                }
            }
            return JSON.stringify(out);
        } catch (e) {
            return '[]';
        }
    })();
"""

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SmartBrowserScreen(
    onCaptureDownload: (BrowserDownloadCapture) -> Unit,
    modifier: Modifier = Modifier,
    mediaSnifferEnabled: Boolean = true,
    adBlockEnabled: Boolean = true,
    onToggleAdBlock: ((Boolean) -> Unit)? = null,
    blockAdultContent: Boolean = false,
    onToggleBlockAdultContent: ((Boolean) -> Unit)? = null,
    bottomAddressBar: Boolean = true,
    searchQueryUrlPrefix: String = "https://www.google.com/search?q=",
    forceDarkWeb: Boolean = false,
    onToggleForceDarkWeb: ((Boolean) -> Unit)? = null,
    isTabActive: Boolean = true,
    onBatchDownload: (List<BrowserDownloadCapture>) -> Unit = {},
    onResolvePageMedia: (suspend (url: String, cookies: String?) -> List<BrowserResolvedMediaFormat>)? = null,
    externalUrlToOpen: String? = null,
    onConsumeExternalUrl: () -> Unit = {},
    onExitBrowser: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val uBlockRepo = remember(context) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            UBlockFilterEntryPoint::class.java
        ).uBlockFilterRepository()
    }
    LaunchedEffect(uBlockRepo) {
        uBlockRepo.ensureInitialized()
        installServiceWorkerFilter(uBlockRepo)
    }
    val mediaHost = remember(context) { BrowserMediaSessionHost.getInstance(context) }
    val historyStore = remember(context) { BrowserHistoryStore(context) }
    var historyEntries by remember { mutableStateOf(historyStore.getEntries()) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var historyInitialShowBookmarks by remember { mutableStateOf(false) }

    val bookmarksStore = remember(context) { BrowserBookmarksStore(context) }
    var bookmarks by remember { mutableStateOf(bookmarksStore.getBookmarks()) }

    val shortcutsStore = remember(context) { BrowserShortcutsStore(context) }
    var shortcuts by remember { mutableStateOf(shortcutsStore.getShortcuts()) }
    var showAddShortcutDialog by remember { mutableStateOf(false) }

    val tabsStore = remember(context) { BrowserTabsStore(context) }
    val passwordStore = remember(context) { BrowserPasswordStore(context) }
    var showPasswordsPage by remember { mutableStateOf(false) }
    var pendingSaveCredential by remember { mutableStateOf<PendingPasswordPrompt?>(null) }
    var autofillSuggestionForTab by remember { mutableStateOf<Pair<String, SavedPasswordEntry>?>(null) }
    val tabDraftCredentials = remember { mutableMapOf<String, PendingPasswordPrompt>() }
    val tabLastUsernameByHost = remember { mutableMapOf<String, String>() }
    val initialTabSession = remember(tabsStore) { tabsStore.load() }
    val tabs = remember {
        mutableStateListOf<BrowserTab>().apply {
            val restored = initialTabSession?.tabs.orEmpty()
            if (restored.isNotEmpty()) {
                restored.forEach { add(BrowserTab(id = it.id, url = it.url, title = it.title, isIncognito = false)) }
            } else {
                add(BrowserTab())
            }
        }
    }
    var activeTabIndex by remember {
        mutableIntStateOf(
            if (initialTabSession != null && initialTabSession.tabs.isNotEmpty()) {
                initialTabSession.activeIndex.coerceIn(0, initialTabSession.tabs.lastIndex)
            } else {
                0
            }
        )
    }
    val currentTab = tabs.getOrElse(activeTabIndex) { tabs.first() }

    val tabWebViews = remember { mutableMapOf<String, BackgroundMediaWebView>() }
    val tabDetectedMedia = remember { mutableStateMapOf<String, List<SniffedMediaItem>>() }
    val tabResolvedFormats = remember { mutableStateMapOf<String, Pair<String, List<BrowserResolvedMediaFormat>>>() }
    val tabResolvingFormats = remember { mutableStateMapOf<String, Boolean>() }
    val tabDrmActive = remember { mutableStateMapOf<String, Boolean>() }
    val tabProgress = remember { mutableStateMapOf<String, Int>() }
    val tabCanGoBack = remember { mutableStateMapOf<String, Boolean>() }
    val tabCanGoForward = remember { mutableStateMapOf<String, Boolean>() }
    val tabLastStableUrl = remember { mutableStateMapOf<String, String?>() }
    val tabDesktopMode = remember { mutableStateMapOf<String, Boolean>() }
    val tabThumbnails = remember { mutableStateMapOf<String, Bitmap>() }
    val tabActiveWatchUrl = remember { mutableStateMapOf<String, String>() }
    val tabResolvingTargetUrl = remember { mutableStateMapOf<String, String>() }
    val tabMediaReferers = remember { mutableMapOf<String, MutableMap<String, String>>() }
    val tabLiveUrls = remember { mutableMapOf<String, AtomicReference<String?>>() }
    val inFlightManifestChecks = remember { mutableSetOf<String>() }

    var backHistoryPopupEntries by remember { mutableStateOf<List<BackHistoryEntry>>(emptyList()) }
    var backHistoryHoveredIdx by remember { mutableIntStateOf(-1) }
    val backHistoryItemBounds = remember { mutableStateMapOf<Int, Rect>() }
    var backButtonBoundsRoot by remember { mutableStateOf<Rect?>(null) }
    var rootBoxOriginInRoot by remember { mutableStateOf(Offset.Zero) }

    var showDetectedMediaSheet by remember { mutableStateOf(false) }
    var showGrabberSheet by remember { mutableStateOf(false) }
    var customVideoView by remember { mutableStateOf<View?>(null) }
    var customVideoCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var showTabSwitcher by remember { mutableStateOf(false) }
    var showBrowserMenu by remember { mutableStateOf(false) }
    var showClearDataDialog by remember { mutableStateOf(false) }
    var showFindInPage by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findActiveMatch by remember { mutableIntStateOf(0) }
    var findTotalMatches by remember { mutableIntStateOf(0) }
    val coroutineScope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var grabberItems by remember(currentTab.id) { mutableStateOf<List<GrabbedMediaItem>>(emptyList()) }
    var grabberProgress by remember(currentTab.id) { mutableStateOf(GrabCrawlProgress()) }
    var grabberDepth by remember(currentTab.id) { mutableIntStateOf(1) }
    var grabberTypeFilter by remember(currentTab.id) { mutableStateOf(GrabberMediaType.ALL) }
    var grabberSizeFilter by remember(currentTab.id) { mutableStateOf(GrabberSizeFilter.ANY) }
    var grabberFolderFilter by remember(currentTab.id) { mutableStateOf<String?>(null) }
    var grabberSortField by remember(currentTab.id) { mutableStateOf(GrabberSortField.NAME) }
    var grabberSortAscending by remember(currentTab.id) { mutableStateOf(true) }
    var grabberQuery by remember(currentTab.id) { mutableStateOf("") }
    var selectedGrabUrls by remember(currentTab.id) { mutableStateOf<Set<String>>(emptySet()) }
    var grabCrawlJob by remember { mutableStateOf<Job?>(null) }

    var urlFieldValue by remember(currentTab.id) {
        mutableStateOf(TextFieldValue(displayUrlForInput(currentTab.url)))
    }
    var pendingAddressSelectAll by remember { mutableStateOf(false) }
    var selectAllConsumedForSession by remember { mutableStateOf(false) }
    var suppressNextReleaseCollapse by remember { mutableStateOf(false) }
    var addressUserEdited by remember(currentTab.id) { mutableStateOf(false) }
    var addressBarFocused by remember { mutableStateOf(false) }
    val addressInteractionSource = remember(currentTab.id) { MutableInteractionSource() }
    var localAdBlockOverride by remember { mutableStateOf(adBlockEnabled) }
    LaunchedEffect(adBlockEnabled) {
        localAdBlockOverride = adBlockEnabled
    }
    val effectiveAdBlockEnabled = if (onToggleAdBlock != null) adBlockEnabled else localAdBlockOverride

    var localForceDarkOverride by remember { mutableStateOf(forceDarkWeb) }
    LaunchedEffect(forceDarkWeb) {
        localForceDarkOverride = forceDarkWeb
    }
    val effectiveForceDarkWeb = if (onToggleForceDarkWeb != null) forceDarkWeb else localForceDarkOverride

    val effectiveAdultBlockEnabled = blockAdultContent

    val urlInput = urlFieldValue.text
    val setUrlInputText: (String) -> Unit = { next ->
        addressUserEdited = false
        urlFieldValue = TextFieldValue(next, TextRange(next.length))
    }

    LaunchedEffect(pendingAddressSelectAll, addressBarFocused) {
        if (pendingAddressSelectAll && addressBarFocused && !addressUserEdited && !selectAllConsumedForSession) {
            delay(40L)
            if (addressBarFocused && !addressUserEdited && !selectAllConsumedForSession && urlFieldValue.text.isNotEmpty()) {
                urlFieldValue = urlFieldValue.copy(selection = TextRange(0, urlFieldValue.text.length))
            }
            delay(120L)
            if (addressBarFocused && !addressUserEdited && !selectAllConsumedForSession && urlFieldValue.text.isNotEmpty()) {
                urlFieldValue = urlFieldValue.copy(selection = TextRange(0, urlFieldValue.text.length))
            }
            pendingAddressSelectAll = false
            suppressNextReleaseCollapse = false
            selectAllConsumedForSession = true
        }
    }

    LaunchedEffect(addressInteractionSource, currentTab.id) {
        addressInteractionSource.interactions.collect { interaction ->
            if (interaction is PressInteraction.Press && addressBarFocused && !pendingAddressSelectAll) {
                // Any subsequent tap after the initial focus-gain tap places cursor at tapped spot
                selectAllConsumedForSession = true
                suppressNextReleaseCollapse = false
            }
        }
    }

    val pageProgress = tabProgress[currentTab.id] ?: 100
    val detectedMediaItems = tabDetectedMedia[currentTab.id].orEmpty()
    val canGoBack = tabCanGoBack[currentTab.id] ?: false
    val canGoForward = tabCanGoForward[currentTab.id] ?: false
    val desktopMode = tabDesktopMode[currentTab.id] ?: false
    val isHome = currentTab.url == HOME_URL
    val activeWebView = tabWebViews[currentTab.id]

    val focusManager = LocalFocusManager.current
    val currentMediaSnifferEnabled by rememberUpdatedState(mediaSnifferEnabled)
    val currentAdBlockEnabled by rememberUpdatedState(effectiveAdBlockEnabled)
    val currentAdultBlockEnabled by rememberUpdatedState(effectiveAdultBlockEnabled)
    val currentForceDarkWeb by rememberUpdatedState(effectiveForceDarkWeb)
    val currentSearchQueryPrefix by rememberUpdatedState(searchQueryUrlPrefix)
    val currentActiveTabId by rememberUpdatedState(currentTab.id)
    val currentOnCaptureDownload by rememberUpdatedState(onCaptureDownload)
    val currentSetUrlInputText by rememberUpdatedState(setUrlInputText)
    val buildSavePromptFor: (String, String, String, String) -> PendingPasswordPrompt? = { tabId, pageUrl, username, password ->
        val tab = tabs.firstOrNull { it.id == tabId }
        val hostLabel = BrowserPasswordStore.extractHost(pageUrl)
        if (tab?.isIncognito != true && hostLabel != null && password.isNotEmpty()) {
            val resolvedUser = username.trim().ifBlank {
                tabLastUsernameByHost["$tabId|$hostLabel"].orEmpty()
            }
            if (!passwordStore.isNeverSave(pageUrl) &&
                !passwordStore.hasExactCredential(pageUrl, resolvedUser, password)
            ) {
                val existingForUser = passwordStore.findForUrl(pageUrl).any {
                    it.username.equals(resolvedUser, ignoreCase = true)
                }
                PendingPasswordPrompt(
                    url = pageUrl,
                    host = hostLabel,
                    username = resolvedUser,
                    password = password,
                    isUpdate = existingForUser
                )
            } else {
                null
            }
        } else {
            null
        }
    }
    val currentOnCredentialsSubmitted by rememberUpdatedState<(String, String, String, String) -> Unit> { tabId, pageUrl, username, password ->
        tabDraftCredentials.remove(tabId)
        val prompt = buildSavePromptFor(tabId, pageUrl, username, password)
        if (prompt != null) {
            pendingSaveCredential = prompt
            autofillSuggestionForTab = null
        }
    }
    val currentOnCredentialsDraft by rememberUpdatedState<(String, String, String, String) -> Unit> { tabId, pageUrl, username, password ->
        val hostLabel = BrowserPasswordStore.extractHost(pageUrl)
        if (hostLabel != null && username.isNotBlank()) {
            tabLastUsernameByHost["$tabId|$hostLabel"] = username.trim()
        }
        val prompt = buildSavePromptFor(tabId, pageUrl, username, password)
        if (prompt != null) {
            tabDraftCredentials[tabId] = prompt
        } else {
            tabDraftCredentials.remove(tabId)
        }
    }
    val currentOnUsernameDraft by rememberUpdatedState<(String, String, String) -> Unit> { tabId, pageUrl, username ->
        val hostLabel = BrowserPasswordStore.extractHost(pageUrl)
        if (hostLabel != null && username.isNotBlank()) {
            tabLastUsernameByHost["$tabId|$hostLabel"] = username.trim()
        }
    }
    val currentPromoteDraftIfNavigated by rememberUpdatedState<(String, String?) -> Unit> { tabId, newUrl ->
        val draft = tabDraftCredentials[tabId]
        val newHost = BrowserPasswordStore.extractHost(newUrl)
        if (draft != null && newHost != null) {
            tabDraftCredentials.remove(tabId)
            if (BrowserPasswordStore.hostsMatch(draft.host, newHost)) {
                val refreshed = buildSavePromptFor(tabId, draft.url, draft.username, draft.password)
                if (refreshed != null && pendingSaveCredential == null) {
                    pendingSaveCredential = refreshed
                    autofillSuggestionForTab = null
                }
            }
        }
    }
    val currentOnLoginFormDetected by rememberUpdatedState<(String, String) -> Unit> { tabId, pageUrl ->
        val tab = tabs.firstOrNull { it.id == tabId }
        if (tab?.isIncognito != true && pendingSaveCredential == null) {
            val matches = passwordStore.findForUrl(pageUrl)
            autofillSuggestionForTab = if (matches.isNotEmpty()) {
                tabId to matches.first()
            } else if (autofillSuggestionForTab?.first == tabId) {
                null
            } else {
                autofillSuggestionForTab
            }
        }
    }

    LaunchedEffect(tabs.toList(), activeTabIndex) {
        val normalTabs = tabs.filterNot { it.isIncognito }
        val activeNormalId = tabs.getOrNull(activeTabIndex)?.takeIf { !it.isIncognito }?.id
        val normalIdx = normalTabs.indexOfFirst { it.id == activeNormalId }.coerceAtLeast(0)
        tabsStore.save(
            tabs = normalTabs.map { PersistedBrowserTab(id = it.id, url = it.url, title = it.title) },
            activeIndex = normalIdx
        )
    }

    LaunchedEffect(effectiveForceDarkWeb, tabWebViews.size) {
        tabWebViews.values.forEach { wv ->
            applyWebForceDark(wv, effectiveForceDarkWeb)
        }
    }

    LaunchedEffect(currentTab.id, showFindInPage) {
        if (!showFindInPage) {
            tabWebViews.values.forEach { runCatching { it.clearMatches() } }
            findActiveMatch = 0
            findTotalMatches = 0
        } else {
            val wv = tabWebViews[currentTab.id]
            wv?.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
                findTotalMatches = numberOfMatches
                findActiveMatch = if (numberOfMatches > 0) activeMatchOrdinal + 1 else 0
            }
            if (findQuery.isNotBlank()) {
                wv?.findAllAsync(findQuery)
            }
        }
    }

    LaunchedEffect(currentTab.id) {
        grabCrawlJob?.cancel()
        grabCrawlJob = null
    }

    LaunchedEffect(effectiveAdultBlockEnabled, currentTab.id, currentTab.url) {
        if (effectiveAdultBlockEnabled) {
            withContext(Dispatchers.IO) {
                uBlockRepo.ensureAdultLoadedBlocking()
            }
            val wv = tabWebViews[currentTab.id]
            if (currentTab.url != HOME_URL &&
                uBlockRepo.engine.isAdultUrl(currentTab.url) &&
                wv?.blockedAdultTargetUrl != currentTab.url
            ) {
                showAdultBlockedPage(wv, currentTab.url)
            }
        } else {
            tabWebViews[currentTab.id]?.blockedAdultTargetUrl = null
        }
    }

    LaunchedEffect(isTabActive) {
        if (!isTabActive) {
            addressBarFocused = false
            pendingAddressSelectAll = false
            showBrowserMenu = false
            focusManager.clearFocus(force = true)
            activeWebView?.clearFocus()
        }
    }

    LaunchedEffect(externalUrlToOpen) {
        val incoming = externalUrlToOpen?.trim()?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val normalized = normalizeUrl(incoming)
        if (!ExternalUrlHandler.isHttpOrHttpsUrl(normalized) && normalized != HOME_URL) {
            onConsumeExternalUrl()
            return@LaunchedEffect
        }
        val activeIdx = activeTabIndex.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
        if (tabs.getOrNull(activeIdx)?.url == HOME_URL && tabs.getOrNull(activeIdx)?.isIncognito != true) {
            tabs[activeIdx] = tabs[activeIdx].copy(url = normalized, title = normalized)
            setUrlInputText(displayUrlForInput(normalized))
            tabWebViews[tabs[activeIdx].id]?.loadUrl(normalized)
        } else {
            val newTab = BrowserTab(url = normalized, title = normalized, isIncognito = false)
            tabs.add(newTab)
            activeTabIndex = tabs.lastIndex
            setUrlInputText(displayUrlForInput(normalized))
        }
        onConsumeExternalUrl()
    }

    DisposableEffect(Unit) {
        onDispose {
            grabCrawlJob?.cancel()
            grabCrawlJob = null
            mediaHost.releaseAll()
            val hadIncognito = tabs.any { it.isIncognito }
            tabs.forEach { tab ->
                tabWebViews.remove(tab.id)?.let { wv ->
                    destroyTabWebView(wv, tab.isIncognito)
                }
            }
            tabWebViews.values.forEach { wv ->
                destroyTabWebView(wv, isIncognito = false)
            }
            tabWebViews.clear()
            if (hadIncognito) {
                cleanupIncognitoProfile()
            }
        }
    }

    val markTabDrmActive: (String) -> Unit = { tabId ->
        tabDrmActive[tabId] = true
        val existing = tabDetectedMedia[tabId].orEmpty()
        val filtered = existing.filter { it.kind == SniffedMediaKind.FILE }
        if (filtered.size != existing.size) {
            tabDetectedMedia[tabId] = filtered
        }
    }

    val handleMediaCandidate: (String, String, String?, String?, String?) -> Unit = { tabId, rawUrl, mimeType, title, reqReferer ->
        if (currentMediaSnifferEnabled) {
            if (!reqReferer.isNullOrBlank()) {
                val map = tabMediaReferers.getOrPut(tabId) { LinkedHashMap() }
                map[rawUrl] = reqReferer
            }
            val pageUrl = tabs.firstOrNull { it.id == tabId }?.url
            val pageHasDrm = tabDrmActive[tabId] == true
            val item = MediaSniffer.classifyCandidate(
                url = rawUrl,
                mimeType = mimeType,
                pageUrl = pageUrl,
                pageHasActiveDrm = pageHasDrm,
                suggestedTitle = title ?: tabs.firstOrNull { it.id == tabId }?.title
            )
            if (item != null) {
                val existing = tabDetectedMedia[tabId].orEmpty()
                if (existing.none { it.url == item.url }) {
                    val effectiveRef = reqReferer ?: pageUrl
                    if (MediaSniffer.isManifestUrl(item.url)) {
                        val checkKey = "$tabId|${item.url}"
                        if (inFlightManifestChecks.add(checkKey)) {
                            val isIncog = tabs.firstOrNull { it.id == tabId }?.isIncognito == true
                            val cookies = activeCookieManagerFor(isIncog).getCookie(item.url)
                            val ua = tabWebViews[tabId]?.settings?.userAgentString
                            coroutineScope.launch {
                                try {
                                    // Allow the page's video player to fetch and initialize first so
                                    // single-use tokenized stream URLs are never raced or invalidated.
                                    delay(1500L)
                                    val result = withContext(Dispatchers.IO) {
                                        MediaSniffer.inspectManifest(
                                            manifestUrl = item.url,
                                            cookies = cookies,
                                            userAgent = ua,
                                            referer = effectiveRef,
                                            pageUrl = pageUrl,
                                            suggestedTitle = title ?: tabs.firstOrNull { it.id == tabId }?.title
                                        )
                                    }
                                    val stillOnSamePage = tabs.firstOrNull { it.id == tabId }?.url == pageUrl
                                    if (stillOnSamePage) {
                                        if (result.isDrm) {
                                            markTabDrmActive(tabId)
                                        } else if (tabDrmActive[tabId] != true) {
                                            val toAdd = if (result.variants.isNotEmpty()) {
                                                val refMap = tabMediaReferers.getOrPut(tabId) { LinkedHashMap() }
                                                result.variants.forEach { v ->
                                                    if (!effectiveRef.isNullOrBlank()) {
                                                        refMap[v.url] = effectiveRef
                                                    }
                                                }
                                                result.variants
                                            } else {
                                                listOf(item)
                                            }
                                            val current = tabDetectedMedia[tabId].orEmpty()
                                            val existingUrls = current.mapTo(HashSet()) { it.url }
                                            val fresh = toAdd.filter { it.url !in existingUrls }
                                            if (fresh.isNotEmpty()) {
                                                tabDetectedMedia[tabId] = (fresh + current).take(30)
                                            }
                                        }
                                    }
                                } finally {
                                    inFlightManifestChecks.remove(checkKey)
                                }
                            }
                        }
                    } else {
                        tabDetectedMedia[tabId] = (listOf(item) + existing).take(30)
                    }
                }
            }
        }
    }

    val navigateTo: (String) -> Unit = { raw ->
        focusManager.clearFocus()
        val normalized = normalizeUrl(raw, currentSearchQueryPrefix)
        val magnetOrTorrent = resolveMagnetOrTorrentUrl(normalized)
        if (magnetOrTorrent != null) {
            val activeView = tabWebViews[currentTab.id]
            onCaptureDownload(
                BrowserDownloadCapture(
                    url = magnetOrTorrent,
                    fileName = extractMagnetOrTorrentName(magnetOrTorrent),
                    cookies = activeCookieManagerFor(currentTab.isIncognito).getCookie(magnetOrTorrent),
                    userAgent = activeView?.settings?.userAgentString,
                    referer = activeView?.url
                )
            )
            setUrlInputText(displayUrlForInput(currentTab.url))
        } else if (ExternalUrlHandler.isExternalScheme(normalized)) {
            ExternalUrlHandler.handle(context, tabWebViews[currentTab.id], normalized)
            setUrlInputText(displayUrlForInput(currentTab.url))
        } else {
            setUrlInputText(displayUrlForInput(normalized))
            val idx = tabs.indexOfFirst { it.id == currentTab.id }
            if (idx in tabs.indices) {
                tabs[idx] = tabs[idx].copy(
                    url = normalized,
                    title = if (normalized == HOME_URL) "New Tab" else tabs[idx].title
                )
            }
            tabLiveUrls.getOrPut(currentTab.id) { AtomicReference(null) }.set(
                normalized.takeIf { it != HOME_URL }
            )
            tabDetectedMedia[currentTab.id] = emptyList()
            tabResolvedFormats.remove(currentTab.id)
            tabResolvingFormats.remove(currentTab.id)
            tabResolvingTargetUrl.remove(currentTab.id)
            tabActiveWatchUrl.remove(currentTab.id)
            tabDrmActive[currentTab.id] = false
            tabMediaReferers.remove(currentTab.id)
            grabCrawlJob?.cancel()
            grabberItems = emptyList()
            grabberProgress = GrabCrawlProgress()
            selectedGrabUrls = emptySet()
            grabberFolderFilter = null
            if (normalized == HOME_URL) {
                tabThumbnails.remove(currentTab.id)
                tabWebViews[currentTab.id]?.blockedAdultTargetUrl = null
                mediaHost.onTabPageNavigating(currentTab.id)
            } else {
                val targetWebView = tabWebViews[currentTab.id]
                if (targetWebView != null) {
                    if (currentAdultBlockEnabled && uBlockRepo.engine.isAdultUrl(normalized)) {
                        showAdultBlockedPage(targetWebView, normalized)
                    } else {
                        targetWebView.blockedAdultTargetUrl = null
                        targetWebView.loadUrl(normalized)
                    }
                }
            }
        }
    }

    BackHandler(enabled = isTabActive && (customVideoView != null || showClearDataDialog || showFindInPage || showBrowserMenu || showTabSwitcher || showGrabberSheet || showDetectedMediaSheet || showHistorySheet || canGoBack)) {
        when {
            customVideoView != null -> {
                customVideoCallback?.onCustomViewHidden()
                customVideoView = null
                customVideoCallback = null
            }
            showClearDataDialog -> showClearDataDialog = false
            showFindInPage -> {
                showFindInPage = false
                findQuery = ""
                activeWebView?.clearMatches()
            }
            showBrowserMenu -> showBrowserMenu = false
            showTabSwitcher -> showTabSwitcher = false
            showGrabberSheet -> showGrabberSheet = false
            showDetectedMediaSheet -> showDetectedMediaSheet = false
            showHistorySheet -> showHistorySheet = false
            else -> activeWebView?.goBack()
        }
    }

    val startGrabberCrawl: (Int) -> Unit = { depth ->
        val pageUrl = activeWebView?.url?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: currentTab.url
        if (pageUrl.startsWith("http://", ignoreCase = true) || pageUrl.startsWith("https://", ignoreCase = true)) {
            grabCrawlJob?.cancel()
            val wv = activeWebView
            val ua = wv?.settings?.userAgentString
            val isIncog = currentTab.isIncognito
            val cookies = activeCookieManagerFor(isIncog).getCookie(pageUrl)
            val seed = detectedMediaItems.mapNotNull { sniffed ->
                val grabType = when (sniffed.kind) {
                    SniffedMediaKind.VIDEO -> GrabberMediaType.VIDEO
                    SniffedMediaKind.AUDIO -> GrabberMediaType.AUDIO
                    SniffedMediaKind.STREAM -> GrabberMediaType.STREAM
                    SniffedMediaKind.FILE -> GrabberMediaType.FILE
                }
                GrabbedMediaItem(
                    url = sniffed.url,
                    fileName = sniffed.fileName,
                    type = grabType,
                    mimeType = sniffed.mimeType,
                    sizeBytes = null,
                    folderPath = SiteGrabber.computeRelativeFolder(pageUrl, sniffed.url),
                    sourcePageUrl = pageUrl
                )
            }
            val targetTabId = currentTab.id
            grabCrawlJob = coroutineScope.launch {
                val domUrls = if (wv != null) {
                    extractDomUrlsFromWebView(wv)
                } else {
                    emptyList()
                }
                runCatching {
                    SiteGrabber.crawlSite(
                        startUrl = pageUrl,
                        seedItems = seed,
                        domUrls = domUrls,
                        maxDepth = depth,
                        cookies = cookies,
                        userAgent = ua,
                        cookieProvider = { targetUrl -> activeCookieManagerFor(isIncog).getCookie(targetUrl) },
                        onUpdate = { updated, progress ->
                            mainHandler.post {
                                if (currentActiveTabId == targetTabId) {
                                    grabberItems = updated
                                    grabberProgress = progress
                                }
                            }
                        }
                    )
                }.onFailure {
                    mainHandler.post {
                        if (currentActiveTabId == targetTabId) {
                            grabberProgress = grabberProgress.copy(isRunning = false)
                        }
                    }
                }
            }
        }
    }

    val openNewTab: (Boolean) -> Unit = { incognito ->
        val newTab = BrowserTab(
            title = if (incognito) "Incognito" else "New Tab",
            isIncognito = incognito
        )
        tabs.add(newTab)
        activeTabIndex = tabs.lastIndex
        setUrlInputText(displayUrlForInput(newTab.url))
        showTabSwitcher = false
    }

    val closeTabAt: (Int) -> Unit = { index ->
        if (index in tabs.indices) {
            val removed = tabs.removeAt(index)
            if (removed.id == currentTab.id) {
                grabCrawlJob?.cancel()
                grabCrawlJob = null
            }
            mediaHost.unregisterWebView(removed.id)
            tabWebViews.remove(removed.id)?.let { wv ->
                destroyTabWebView(wv, removed.isIncognito)
            }
            tabDetectedMedia.remove(removed.id)
            tabResolvedFormats.remove(removed.id)
            tabResolvingFormats.remove(removed.id)
            tabResolvingTargetUrl.remove(removed.id)
            tabActiveWatchUrl.remove(removed.id)
            tabDrmActive.remove(removed.id)
            tabMediaReferers.remove(removed.id)
            tabProgress.remove(removed.id)
            tabCanGoBack.remove(removed.id)
            tabCanGoForward.remove(removed.id)
            tabLastStableUrl.remove(removed.id)
            tabDesktopMode.remove(removed.id)
            tabThumbnails.remove(removed.id)
            if (removed.isIncognito && tabs.none { it.isIncognito }) {
                cleanupIncognitoProfile()
            }
            if (tabs.isEmpty()) {
                val fresh = BrowserTab()
                tabs.add(fresh)
                activeTabIndex = 0
                setUrlInputText(displayUrlForInput(fresh.url))
            } else {
                activeTabIndex = activeTabIndex.coerceAtMost(tabs.lastIndex)
                val next = tabs[activeTabIndex]
                setUrlInputText(displayUrlForInput(next.url))
            }
        }
    }

    val closeSpaceTabs: (Boolean) -> Unit = { incognitoSpace ->
        val targets = tabs.filter { it.isIncognito == incognitoSpace }
        if (targets.any { it.id == currentTab.id }) {
            grabCrawlJob?.cancel()
            grabCrawlJob = null
        }
        targets.forEach { tab ->
            mediaHost.unregisterWebView(tab.id)
            tabWebViews.remove(tab.id)?.let { wv ->
                destroyTabWebView(wv, tab.isIncognito)
            }
            tabDetectedMedia.remove(tab.id)
            tabResolvedFormats.remove(tab.id)
            tabResolvingFormats.remove(tab.id)
            tabResolvingTargetUrl.remove(tab.id)
            tabActiveWatchUrl.remove(tab.id)
            tabDrmActive.remove(tab.id)
            tabMediaReferers.remove(tab.id)
            tabProgress.remove(tab.id)
            tabCanGoBack.remove(tab.id)
            tabCanGoForward.remove(tab.id)
            tabLastStableUrl.remove(tab.id)
            tabDesktopMode.remove(tab.id)
            tabThumbnails.remove(tab.id)
        }
        tabs.removeAll { it.isIncognito == incognitoSpace }
        if (incognitoSpace) {
            cleanupIncognitoProfile()
        }
        if (tabs.isEmpty()) {
            val fresh = BrowserTab(isIncognito = false)
            tabs.add(fresh)
            activeTabIndex = 0
            setUrlInputText(displayUrlForInput(fresh.url))
        } else {
            activeTabIndex = activeTabIndex.coerceAtMost(tabs.lastIndex)
            val next = tabs[activeTabIndex]
            setUrlInputText(displayUrlForInput(next.url))
        }
    }

    val effectiveSocialUrl = if (isHome || currentTab.url.startsWith(BLOCKED_PAGE_BASE_URL)) {
        null
    } else {
        canonicalYouTubeWatchUrl(currentTab.url)
            ?: tabActiveWatchUrl[currentTab.id]
            ?: currentTab.url.takeIf { hasResolvableSocialMediaUrl(it) }
    }
    val allowSocialResolve = onResolvePageMedia != null
    val isSocialPage = allowSocialResolve && !isHome && effectiveSocialUrl != null
    val resolvedSocialEntry = tabResolvedFormats[currentTab.id]
    val resolvedSocialFormats = remember(resolvedSocialEntry, effectiveSocialUrl, isSocialPage) {
        if (isSocialPage &&
            effectiveSocialUrl != null &&
            resolvedSocialEntry != null &&
            (resolvedSocialEntry.first == effectiveSocialUrl ||
                (canonicalYouTubeWatchUrl(resolvedSocialEntry.first) != null &&
                    canonicalYouTubeWatchUrl(resolvedSocialEntry.first) == canonicalYouTubeWatchUrl(effectiveSocialUrl)))
        ) {
            resolvedSocialEntry.second
        } else {
            emptyList()
        }
    }
    val isResolvingSocialFormats = isSocialPage && tabResolvingFormats[currentTab.id] == true
    val canGrabMedia = mediaSnifferEnabled && !isHome && (detectedMediaItems.isNotEmpty() || resolvedSocialFormats.isNotEmpty() || isSocialPage)
    val totalSnifferCount = if (mediaSnifferEnabled && !isHome) {
        detectedMediaItems.size + resolvedSocialFormats.size
    } else {
        0
    }

    val ensureSocialMediaResolved: (String, String, Boolean) -> Unit = { tabId, rawPageUrl, isIncog ->
        val resolver = onResolvePageMedia
        val targetUrl = canonicalYouTubeWatchUrl(rawPageUrl) ?: rawPageUrl
        if (resolver != null &&
            hasResolvableSocialMediaUrl(targetUrl) &&
            tabResolvedFormats[tabId]?.first != targetUrl &&
            tabResolvingTargetUrl[tabId] != targetUrl
        ) {
            tabResolvingTargetUrl[tabId] = targetUrl
            tabResolvingFormats[tabId] = true
            val cookies = activeCookieManagerFor(isIncog).getCookie(rawPageUrl)
                ?: activeCookieManagerFor(isIncog).getCookie(targetUrl)
            coroutineScope.launch {
                val list = runCatching { resolver(targetUrl, cookies) }.getOrDefault(emptyList())
                if (tabResolvingTargetUrl[tabId] == targetUrl) {
                    tabResolvedFormats[tabId] = targetUrl to list
                    tabResolvingFormats[tabId] = false
                }
            }
        }
    }

    val currentMarkTabDrmActive by rememberUpdatedState(markTabDrmActive)
    val currentHandleMediaCandidate by rememberUpdatedState(handleMediaCandidate)
    val currentEnsureSocialMediaResolved by rememberUpdatedState(ensureSocialMediaResolved)

    LaunchedEffect(currentTab.id, currentTab.url, effectiveSocialUrl, isSocialPage, mediaSnifferEnabled, showDetectedMediaSheet) {
        if (mediaSnifferEnabled && isSocialPage && !isHome && effectiveSocialUrl != null) {
            ensureSocialMediaResolved(currentTab.id, effectiveSocialUrl, currentTab.isIncognito)
        }
    }

    @Composable
    fun BrowserAddressAndProgressBar() {
        if (!isHome && bottomAddressBar && pageProgress in 1..99) {
            LinearProgressIndicator(
                progress = { pageProgress / 100f },
                color = ObsidianColors.ElectricMint,
                trackColor = ObsidianColors.SubtleSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }
        // Android-style Address Bar (always shown, including homepage, with swipe-to-switch tabs)
        run {
            val haptic = LocalHapticFeedback.current
            var addrDragAccum by remember { mutableStateOf(0f) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianColors.ElevatedCard)
                    .pointerInput(tabs.size, activeTabIndex, addressBarFocused) {
                        if (addressBarFocused || tabs.size <= 1) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { addrDragAccum = 0f },
                            onHorizontalDrag = { _, dragAmount -> addrDragAccum += dragAmount },
                            onDragEnd = {
                                if (abs(addrDragAccum) > 72f && tabs.size > 1) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    tabWebViews[currentTab.id]?.let { curWv ->
                                        captureWebViewThumbnail(curWv)?.let { bmp ->
                                            tabThumbnails[currentTab.id] = bmp
                                        }
                                    }
                                    val delta = if (addrDragAccum < 0f) 1 else -1
                                    val nextIdx = (activeTabIndex + delta + tabs.size) % tabs.size
                                    activeTabIndex = nextIdx
                                    setUrlInputText(displayUrlForInput(tabs[nextIdx].url))
                                }
                                addrDragAccum = 0f
                            },
                            onDragCancel = { addrDragAccum = 0f }
                        )
                    }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(BrowserPillShape)
                        .onGloballyPositioned { backButtonBoundsRoot = it.boundsInRoot() }
                        .pointerInput(currentTab.id, canGoBack) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val historyList = activeWebView?.let { wv ->
                                    val copyList = wv.copyBackForwardList()
                                    val curIdx = copyList.currentIndex
                                    buildList {
                                        for (stepOffset in 1..curIdx.coerceAtMost(10)) {
                                            val item = copyList.getItemAtIndex(curIdx - stepOffset)
                                            val itemUrl = item?.url?.takeIf {
                                                it.isNotBlank() &&
                                                    it != "about:blank" &&
                                                    !it.startsWith(BLOCKED_PAGE_BASE_URL)
                                            } ?: continue
                                            val itemTitle = item.title?.takeIf { it.isNotBlank() }
                                                ?: runCatching { URI(itemUrl).host?.removePrefix("www.") }.getOrNull()
                                                ?: itemUrl
                                            add(BackHistoryEntry(title = itemTitle, url = itemUrl, steps = -stepOffset))
                                        }
                                    }
                                }.orEmpty()

                                val longPressMs = viewConfiguration.longPressTimeoutMillis.coerceAtMost(380L)
                                val touchSlop = viewConfiguration.touchSlop
                                var releasedEarly = false
                                var cancelledByMove = false
                                val waitResult = withTimeoutOrNull(longPressMs) {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            releasedEarly = true
                                            change.consume()
                                            break
                                        }
                                        if ((change.position - down.position).getDistance() > touchSlop) {
                                            cancelledByMove = true
                                            break
                                        }
                                    }
                                }
                                if (releasedEarly) {
                                    if (activeWebView?.canGoBack() == true) {
                                        activeWebView.goBack()
                                    }
                                    return@awaitEachGesture
                                }
                                if (waitResult == null && !cancelledByMove && historyList.isNotEmpty()) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    backHistoryItemBounds.clear()
                                    backHistoryHoveredIdx = -1
                                    backHistoryPopupEntries = historyList
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            val rootOrigin = backButtonBoundsRoot?.topLeft ?: Offset.Zero
                                            val fingerRoot = rootOrigin + change.position
                                            val hitIdx = backHistoryItemBounds.entries
                                                .firstOrNull { (_, rect) -> rect.contains(fingerRoot) }
                                                ?.key ?: -1
                                            backHistoryHoveredIdx = hitIdx
                                            change.consume()
                                            if (!change.pressed) {
                                                if (hitIdx in historyList.indices) {
                                                    val chosen = historyList[hitIdx]
                                                    if (activeWebView?.canGoBackOrForward(chosen.steps) == true) {
                                                        activeWebView.goBackOrForward(chosen.steps)
                                                    }
                                                }
                                                break
                                            }
                                        }
                                    } finally {
                                        backHistoryPopupEntries = emptyList()
                                        backHistoryHoveredIdx = -1
                                        backHistoryItemBounds.clear()
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back (hold for history)",
                        tint = if (canGoBack) ObsidianColors.OffWhite else ObsidianColors.SubtleText,
                        modifier = Modifier.size(19.dp)
                    )
                }

                IconButton(
                    onClick = { if (activeWebView?.canGoForward() == true) activeWebView.goForward() },
                    enabled = canGoForward,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "Forward",
                        tint = if (canGoForward) ObsidianColors.OffWhite else ObsidianColors.SubtleText,
                        modifier = Modifier.size(19.dp)
                    )
                }

                // Search/URL input with select-all on tap + integrated Reload / Stop
                val incognitoAccent = Color(0xFFC084FC)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(BrowserFieldShape)
                        .background(ObsidianColors.Background, BrowserFieldShape)
                        .border(
                            1.dp,
                            if (currentTab.isIncognito) incognitoAccent.copy(alpha = 0.65f) else ObsidianColors.HairlineBorder,
                            BrowserFieldShape
                        )
                        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (currentTab.isIncognito) {
                        Icon(
                            imageVector = Icons.Default.VisibilityOff,
                            contentDescription = "Incognito",
                            tint = incognitoAccent,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (urlInput.isEmpty()) {
                            Text(
                                text = if (currentTab.isIncognito) "Search incognito or enter URL" else "Search or enter URL",
                                style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = urlFieldValue,
                            onValueChange = { next ->
                                val textChanged = next.text != urlFieldValue.text
                                if (textChanged) {
                                    addressUserEdited = true
                                    pendingAddressSelectAll = false
                                    suppressNextReleaseCollapse = false
                                    selectAllConsumedForSession = true
                                    urlFieldValue = next
                                } else if (!addressUserEdited &&
                                    addressBarFocused &&
                                    !selectAllConsumedForSession &&
                                    (pendingAddressSelectAll || suppressNextReleaseCollapse) &&
                                    urlFieldValue.text.isNotEmpty() &&
                                    next.selection.collapsed
                                ) {
                                    // Preserve select-all on initial focus-gaining tap only
                                    urlFieldValue = next.copy(selection = TextRange(0, next.text.length))
                                    pendingAddressSelectAll = false
                                    suppressNextReleaseCollapse = false
                                    selectAllConsumedForSession = true
                                } else {
                                    if (next.selection.collapsed && addressBarFocused) {
                                        selectAllConsumedForSession = true
                                        suppressNextReleaseCollapse = false
                                        pendingAddressSelectAll = false
                                    }
                                    urlFieldValue = next
                                }
                            },
                            interactionSource = addressInteractionSource,
                            singleLine = true,
                            textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                            cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    addressBarFocused = false
                                    pendingAddressSelectAll = false
                                    suppressNextReleaseCollapse = false
                                    selectAllConsumedForSession = false
                                    addressUserEdited = false
                                    navigateTo(urlFieldValue.text)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { focusState ->
                                    val wasFocused = addressBarFocused
                                    addressBarFocused = focusState.isFocused
                                    if (!wasFocused && focusState.isFocused) {
                                        addressUserEdited = false
                                        if (urlFieldValue.text.isNotEmpty()) {
                                            selectAllConsumedForSession = false
                                            suppressNextReleaseCollapse = true
                                            urlFieldValue = urlFieldValue.copy(
                                                selection = TextRange(0, urlFieldValue.text.length)
                                            )
                                            pendingAddressSelectAll = true
                                        } else {
                                            selectAllConsumedForSession = true
                                            suppressNextReleaseCollapse = false
                                            pendingAddressSelectAll = false
                                        }
                                    } else if (!focusState.isFocused) {
                                        pendingAddressSelectAll = false
                                        suppressNextReleaseCollapse = false
                                        selectAllConsumedForSession = false
                                        addressUserEdited = false
                                    }
                                }
                        )
                    }

                    val isLoading = !isHome && pageProgress in 1..99
                    IconButton(
                        onClick = {
                            when {
                                isLoading -> {
                                    activeWebView?.stopLoading()
                                    tabProgress[currentTab.id] = 100
                                }
                                isHome && urlInput.isNotBlank() -> {
                                    setUrlInputText("")
                                }
                                isHome -> {
                                    if (urlFieldValue.text.isNotBlank()) navigateTo(urlFieldValue.text)
                                }
                                else -> activeWebView?.reload()
                            }
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                isLoading -> Icons.Default.Close
                                isHome && urlInput.isNotBlank() -> Icons.Default.Close
                                isHome -> Icons.Default.Search
                                else -> Icons.Default.Refresh
                            },
                            contentDescription = when {
                                isLoading -> "Stop"
                                isHome && urlInput.isNotBlank() -> "Clear"
                                isHome -> "Search"
                                else -> "Reload"
                            },
                            tint = if (isHome && urlInput.isBlank()) ObsidianColors.ElectricMint else ObsidianColors.OffWhite,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                // Android-style Tab Switcher button [ N ]
                TabCountButton(
                    count = tabs.size,
                    onClick = {
                        focusManager.clearFocus()
                        showBrowserMenu = false
                        if (!isHome) {
                            activeWebView?.let { wv ->
                                captureWebViewThumbnail(wv)?.let { bmp ->
                                    tabThumbnails[currentTab.id] = bmp
                                }
                            }
                        }
                        showTabSwitcher = true
                    }
                )

                // Triple-dot trigger for Full-Width Grouped Menu
                Box {
                    IconButton(
                        onClick = {
                            focusManager.clearFocus()
                            showBrowserMenu = !showBrowserMenu
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Browser menu",
                            tint = if (showBrowserMenu) ObsidianColors.ElectricMint else ObsidianColors.OffWhite,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (totalSnifferCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 4.dp, end = 4.dp)
                                .size(7.dp)
                                .clip(BrowserPillShape)
                                .background(ObsidianColors.ElectricMint, BrowserPillShape)
                        )
                    }
                }
            }
        }
        if (!isHome && !bottomAddressBar && pageProgress in 1..99) {
            LinearProgressIndicator(
                progress = { pageProgress / 100f },
                color = ObsidianColors.ElectricMint,
                trackColor = ObsidianColors.SubtleSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .imePadding()
            .onGloballyPositioned { rootBoxOriginInRoot = it.boundsInRoot().topLeft }
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            if (!bottomAddressBar) {
                BrowserAddressAndProgressBar()
            }

        val contentBlurModifier = if (showBrowserMenu && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.blur(14.dp)
        } else {
            Modifier
        }

        Box(modifier = Modifier.weight(1f)) {
            Box(modifier = Modifier.fillMaxSize().then(contentBlurModifier)) {
                AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { container ->
                    val tabId = currentTab.id
                    val livePageUrlRef = tabLiveUrls.getOrPut(tabId) { AtomicReference(null) }
                    val wv = tabWebViews.getOrPut(tabId) {
                        createTabWebView(
                            context = container.context,
                            tabId = tabId,
                            mediaHost = mediaHost,
                            mainHandler = mainHandler,
                            uBlockRepo = uBlockRepo,
                            getLivePageUrl = { livePageUrlRef.get() },
                            isAdBlockEnabled = { currentAdBlockEnabled },
                            isAdultBlockEnabled = { currentAdultBlockEnabled },
                            isMediaSnifferEnabled = { currentMediaSnifferEnabled },
                            isDesktopMode = { tabDesktopMode[tabId] ?: false },
                            isIncognito = { tabs.firstOrNull { it.id == tabId }?.isIncognito == true },
                            isForceDarkWeb = { currentForceDarkWeb },
                            getLastStablePageUrl = { tabLastStableUrl[tabId] },
                            onProgress = { progress -> tabProgress[tabId] = progress },
                            onTitle = { title ->
                                val idx = tabs.indexOfFirst { it.id == tabId }
                                if (idx in tabs.indices) {
                                    tabs[idx] = tabs[idx].copy(title = title)
                                }
                            },
                            onPageStarted = { url ->
                                livePageUrlRef.set(url)
                                currentPromoteDraftIfNavigated(tabId, url)
                                if (autofillSuggestionForTab?.first == tabId) {
                                    autofillSuggestionForTab = null
                                }
                                tabCanGoBack[tabId] = tabWebViews[tabId]?.canGoBack() == true
                                tabCanGoForward[tabId] = tabWebViews[tabId]?.canGoForward() == true
                                tabDetectedMedia[tabId] = emptyList()
                                val prevWatchCanonical = canonicalYouTubeWatchUrl(url)
                                val prevHost = tabs.firstOrNull { it.id == tabId }?.url?.let {
                                    runCatching { URI(it).host?.lowercase(Locale.US) }.getOrNull()
                                }
                                val newHost = runCatching { URI(url).host?.lowercase(Locale.US) }.getOrNull()
                                if (prevWatchCanonical != null) {
                                    tabActiveWatchUrl[tabId] = prevWatchCanonical
                                    tabResolvedFormats.remove(tabId)
                                    tabResolvingTargetUrl.remove(tabId)
                                    tabResolvingFormats.remove(tabId)
                                } else if (prevHost != newHost) {
                                    tabActiveWatchUrl.remove(tabId)
                                    tabResolvedFormats.remove(tabId)
                                    tabResolvingTargetUrl.remove(tabId)
                                    tabResolvingFormats.remove(tabId)
                                }
                                tabDrmActive[tabId] = false
                                tabMediaReferers.remove(tabId)
                                mediaHost.onTabPageNavigating(tabId)
                                val idx = tabs.indexOfFirst { it.id == tabId }
                                if (idx in tabs.indices) {
                                    val prevUrl = tabs[idx].url
                                    if (prevUrl != HOME_URL && prevUrl != "about:blank" && prevUrl != url) {
                                        tabLastStableUrl[tabId] = prevUrl
                                    }
                                    tabs[idx] = tabs[idx].copy(url = url)
                                }
                                if (tabId == currentActiveTabId) {
                                    currentSetUrlInputText(displayUrlForInput(url))
                                }
                            },
                            onPageFinished = { view, url ->
                                val isBlockedInterstitial = !url.isNullOrBlank() &&
                                    (url.startsWith(BLOCKED_PAGE_BASE_URL) || url.startsWith("data:"))
                                if (!url.isNullOrBlank() && url != "about:blank" && url != HOME_URL && !isBlockedInterstitial) {
                                    livePageUrlRef.set(url)
                                }
                                tabCanGoBack[tabId] = view?.canGoBack() == true
                                tabCanGoForward[tabId] = view?.canGoForward() == true
                                tabProgress[tabId] = 100
                                val isIncognitoTab = tabs.firstOrNull { it.id == tabId }?.isIncognito == true
                                if (!url.isNullOrBlank() && url != "about:blank" && url != HOME_URL && !isBlockedInterstitial) {
                                    tabLastStableUrl[tabId] = url
                                    if (!isIncognitoTab) {
                                        val pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: url
                                        historyStore.addEntry(url, pageTitle)
                                        historyEntries = historyStore.getEntries()
                                    }
                                    val watchTarget = canonicalYouTubeWatchUrl(url) ?: tabActiveWatchUrl[tabId] ?: url
                                    if (currentMediaSnifferEnabled && hasResolvableSocialMediaUrl(watchTarget)) {
                                        currentEnsureSocialMediaResolved(tabId, watchTarget, isIncognitoTab)
                                    }
                                    view?.let { v ->
                                        captureWebViewThumbnail(v)?.let { bmp ->
                                            tabThumbnails[tabId] = bmp
                                        }
                                    }
                                }
                                view?.evaluateJavascript(buildViewportMetaJs(tabDesktopMode[tabId] == true), null)
                                view?.evaluateJavascript(MEDIA_BRIDGE_JS, null)
                                if (currentMediaSnifferEnabled) {
                                    view?.evaluateJavascript(MEDIA_SNIFFER_JS, null)
                                }
                                if (currentAdBlockEnabled || currentAdultBlockEnabled) {
                                    injectUBlockCosmeticAndScripts(view, url, uBlockRepo)
                                }
                                if (!isIncognitoTab && !isBlockedInterstitial && !url.isNullOrBlank() && url != HOME_URL && url != "about:blank") {
                                    view?.evaluateJavascript(PASSWORD_BRIDGE_JS, null)
                                }
                            },
                            onCredentialsSubmitted = { pageUrl, username, password ->
                                currentOnCredentialsSubmitted(tabId, pageUrl, username, password)
                            },
                            onCredentialsDraft = { pageUrl, username, password ->
                                currentOnCredentialsDraft(tabId, pageUrl, username, password)
                            },
                            onUsernameDraft = { pageUrl, username ->
                                currentOnUsernameDraft(tabId, pageUrl, username)
                            },
                            onLoginFormDetected = { pageUrl ->
                                currentOnLoginFormDetected(tabId, pageUrl)
                            },
                            onHistoryUpdated = { view, updatedUrl ->
                                tabCanGoBack[tabId] = view?.canGoBack() == true
                                tabCanGoForward[tabId] = view?.canGoForward() == true
                                val candidateUrl = view?.url?.takeIf { it.isNotBlank() && it != "about:blank" }
                                    ?: updatedUrl?.takeIf { it.isNotBlank() && it != "about:blank" }
                                val currentUrl = candidateUrl?.takeUnless {
                                    it.startsWith(BLOCKED_PAGE_BASE_URL) || it.startsWith("data:")
                                }
                                if (currentUrl != null && currentUrl != HOME_URL) {
                                    livePageUrlRef.set(currentUrl)
                                    val idx = tabs.indexOfFirst { it.id == tabId }
                                    if (idx in tabs.indices && tabs[idx].url != currentUrl) {
                                        val prevUrl = tabs[idx].url
                                        val prevHost = runCatching { URI(prevUrl).host?.lowercase(Locale.US) }.getOrNull()
                                        val newHost = runCatching { URI(currentUrl).host?.lowercase(Locale.US) }.getOrNull()
                                        val nextCanonicalWatch = canonicalYouTubeWatchUrl(currentUrl)
                                        tabs[idx] = tabs[idx].copy(url = currentUrl)
                                        tabDetectedMedia[tabId] = emptyList()
                                        if (nextCanonicalWatch != null) {
                                            tabActiveWatchUrl[tabId] = nextCanonicalWatch
                                            tabResolvedFormats.remove(tabId)
                                            tabResolvingTargetUrl.remove(tabId)
                                            tabResolvingFormats.remove(tabId)
                                            if (currentMediaSnifferEnabled) {
                                                val isIncog = tabs[idx].isIncognito
                                                currentEnsureSocialMediaResolved(tabId, nextCanonicalWatch, isIncog)
                                            }
                                        } else if (prevHost != newHost) {
                                            tabActiveWatchUrl.remove(tabId)
                                            tabResolvedFormats.remove(tabId)
                                            tabResolvingTargetUrl.remove(tabId)
                                            tabResolvingFormats.remove(tabId)
                                        }
                                        tabDrmActive[tabId] = false
                                        tabMediaReferers.remove(tabId)
                                        tabLastStableUrl[tabId] = currentUrl
                                        if (tabId == currentActiveTabId) {
                                            currentSetUrlInputText(displayUrlForInput(currentUrl))
                                        }
                                    }
                                }
                            },
                            onWatchMedia = { watchUrl, _ ->
                                val canonicalWatch = canonicalYouTubeWatchUrl(watchUrl) ?: watchUrl
                                tabActiveWatchUrl[tabId] = canonicalWatch
                                val isIncog = tabs.firstOrNull { it.id == tabId }?.isIncognito == true
                                if (currentMediaSnifferEnabled) {
                                    currentEnsureSocialMediaResolved(tabId, canonicalWatch, isIncog)
                                }
                            },
                            onDrmDetected = { _ ->
                                currentMarkTabDrmActive(tabId)
                            },
                            onMediaCandidate = { mediaUrl, mimeType, title, reqReferer ->
                                mainHandler.post {
                                    currentHandleMediaCandidate(tabId, mediaUrl, mimeType, title, reqReferer)
                                }
                            },
                            onCaptureDownload = { capture ->
                                currentOnCaptureDownload(capture)
                            },
                            onShowCustomVideoView = { view, callback ->
                                customVideoView = view
                                customVideoCallback = callback
                            },
                            onHideCustomVideoView = {
                                customVideoView = null
                                customVideoCallback = null
                            },
                            onRenderProcessCrashed = { crashedView ->
                                tabWebViews.remove(tabId)
                                mediaHost.unregisterWebView(tabId)
                                (crashedView.parent as? ViewGroup)?.removeView(crashedView)
                                runCatching { crashedView.destroy() }
                                val reloadUrl = tabs.firstOrNull { it.id == tabId }?.url
                                if (tabId == currentActiveTabId && !reloadUrl.isNullOrBlank() && reloadUrl != HOME_URL) {
                                    Toast.makeText(
                                        context,
                                        "Web renderer recovered from crash",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        ).also { created ->
                            mediaHost.registerWebView(tabId, created)
                            if (currentTab.url != HOME_URL) {
                                if (currentAdultBlockEnabled && uBlockRepo.engine.isAdultUrl(currentTab.url)) {
                                    showAdultBlockedPage(created, currentTab.url)
                                } else {
                                    created.loadUrl(currentTab.url)
                                }
                            }
                        }
                    }

                    if (wv.parent == null) {
                        container.addView(
                            wv,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                    val renderKey = "${tabId}:${isHome}:${container.childCount}"
                    if (container.tag != renderKey) {
                        container.tag = renderKey
                        var childToBringToFront: View? = null
                        for (i in 0 until container.childCount) {
                            val child = container.getChildAt(i)
                            val keepPlayingHidden = child is BackgroundMediaWebView && child.keepAliveInBackground
                            if (child === wv && !isHome) {
                                if (child.visibility != View.VISIBLE) child.visibility = View.VISIBLE
                                if (child.alpha != 1f) child.alpha = 1f
                                if (child.translationX != 0f) child.translationX = 0f
                                if (container.getChildAt(container.childCount - 1) !== child) {
                                    childToBringToFront = child
                                }
                            } else if (keepPlayingHidden) {
                                if (child.visibility != View.VISIBLE) child.visibility = View.VISIBLE
                                if (child.alpha != 0.01f) child.alpha = 0.01f
                                if (child.translationX != 0f) child.translationX = 0f
                            } else {
                                if (child.visibility != View.GONE) child.visibility = View.GONE
                            }
                        }
                        childToBringToFront?.bringToFront()
                    }
                }
            )

            // Address bar autocomplete dropdown overlay
            val addressSuggestions = remember(
                urlInput,
                historyEntries,
                shortcuts,
                addressBarFocused
            ) {
                if (addressBarFocused && urlInput.isNotBlank()) {
                    buildAddressSuggestions(urlInput, historyEntries, shortcuts)
                } else {
                    emptyList()
                }
            }
            if (addressSuggestions.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .align(if (bottomAddressBar) Alignment.BottomCenter else Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = if (bottomAddressBar) 6.dp else 0.dp)
                        .zIndex(3f)
                        .clip(BrowserFieldShape)
                        .background(ObsidianColors.ElevatedCard, BrowserFieldShape)
                        .border(1.dp, ObsidianColors.HairlineBorder, BrowserFieldShape)
                ) {
                    addressSuggestions.forEachIndexed { idx, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    addressBarFocused = false
                                    navigateTo(item.url)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (item.isHistory) Icons.Default.History else Icons.Default.Public,
                                contentDescription = null,
                                tint = if (item.isHistory) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.url,
                                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (idx < addressSuggestions.lastIndex) {
                            HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)
                        }
                    }
                }
            }

            // Minimalist Obsidian NeoPOP Landing Page when on velocity://home
            if (isHome) {
                VelocityHomeLanding(
                    isIncognito = currentTab.isIncognito,
                    shortcuts = shortcuts,
                    onShortcutClick = { shortcutUrl -> navigateTo(shortcutUrl) },
                    onDeleteShortcut = { id ->
                        shortcutsStore.deleteShortcut(id)
                        shortcuts = shortcutsStore.getShortcuts()
                    },
                    onAddShortcutClick = { showAddShortcutDialog = true },
                    onExitBrowser = onExitBrowser
                )
            }
            } // end blurred content Box

            // Password Manager: Save Login prompt or Autofill suggestion bar (outside blur)
            val savePrompt = pendingSaveCredential
            val activeAutofill = autofillSuggestionForTab?.takeIf {
                it.first == currentTab.id && !currentTab.isIncognito && !isHome && savePrompt == null
            }?.second
            if (savePrompt != null) {
                val promptShape = RoundedCornerShape(10.dp)
                Column(
                    modifier = Modifier
                        .align(if (bottomAddressBar) Alignment.BottomCenter else Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .zIndex(4f)
                        .clip(promptShape)
                        .background(ObsidianColors.ElevatedCard, promptShape)
                        .border(1.5.dp, ObsidianColors.ElectricMint.copy(alpha = 0.7f), promptShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            tint = ObsidianColors.ElectricMint,
                            modifier = Modifier.size(17.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (savePrompt.isUpdate) "UPDATE PASSWORD • ${savePrompt.host}" else "SAVE PASSWORD • ${savePrompt.host}",
                                style = NeoPopTypography.LabelUppercase.copy(
                                    fontSize = 10.sp,
                                    color = ObsidianColors.PureWhite
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = savePrompt.username.ifBlank { "Saved login for ${savePrompt.host}" },
                                style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.OffWhite),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { pendingSaveCredential = null },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss",
                                tint = ObsidianColors.MutedText,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(ObsidianColors.SubtleSurface)
                                .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(7.dp))
                                .clickable {
                                    passwordStore.markNeverSave(savePrompt.url)
                                    pendingSaveCredential = null
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "NEVER",
                                style = NeoPopTypography.LabelUppercase.copy(
                                    fontSize = 9.5.sp,
                                    color = ObsidianColors.MutedText
                                )
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(ObsidianColors.ElectricMint)
                                .clickable {
                                    val savedEntry = passwordStore.upsert(
                                        url = savePrompt.url,
                                        username = savePrompt.username,
                                        password = savePrompt.password
                                    )
                                    pendingSaveCredential = null
                                    Toast.makeText(
                                        context,
                                        if (savedEntry == null) {
                                            "Could not save password"
                                        } else if (savePrompt.isUpdate) {
                                            "Password updated"
                                        } else {
                                            "Password saved"
                                        },
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (savePrompt.isUpdate) "UPDATE" else "SAVE",
                                style = NeoPopTypography.LabelUppercase.copy(
                                    fontSize = 9.5.sp,
                                    color = ObsidianColors.Background
                                )
                            )
                        }
                    }
                }
            } else if (activeAutofill != null) {
                val pillShape = RoundedCornerShape(10.dp)
                Row(
                    modifier = Modifier
                        .align(if (bottomAddressBar) Alignment.BottomCenter else Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .zIndex(4f)
                        .clip(pillShape)
                        .background(ObsidianColors.ElevatedCard, pillShape)
                        .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.55f), pillShape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = null,
                        tint = ObsidianColors.ElectricMint,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeAutofill.username.ifBlank { activeAutofill.host },
                            style = NeoPopTypography.MetricSmall.copy(
                                fontSize = 11.sp,
                                color = ObsidianColors.PureWhite
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = activeAutofill.host,
                            style = NeoPopTypography.MetricSmall.copy(
                                fontSize = 9.5.sp,
                                color = ObsidianColors.MutedText
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(ObsidianColors.SubtleSurface)
                            .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(7.dp))
                            .clickable { showPasswordsPage = true }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "SAVED",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 9.sp,
                                color = ObsidianColors.OffWhite
                            )
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(ObsidianColors.ElectricMint)
                            .clickable {
                                activeWebView?.evaluateJavascript(
                                    BrowserPasswordStore.buildAutofillCredentialsJs(
                                        username = activeAutofill.username,
                                        password = activeAutofill.password
                                    ),
                                    null
                                )
                                autofillSuggestionForTab = null
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "AUTOFILL",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 9.sp,
                                color = ObsidianColors.Background
                            )
                        )
                    }
                    IconButton(
                        onClick = { autofillSuggestionForTab = null },
                        modifier = Modifier.size(22.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss",
                            tint = ObsidianColors.MutedText,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            if (showFindInPage && !isHome) {
                BrowserFindInPageBar(
                    query = findQuery,
                    activeMatch = findActiveMatch,
                    totalMatches = findTotalMatches,
                    modifier = Modifier
                        .align(if (bottomAddressBar) Alignment.BottomCenter else Alignment.TopCenter)
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .zIndex(4f),
                    onQueryChange = { next ->
                        findQuery = next
                        if (next.isBlank()) {
                            findActiveMatch = 0
                            findTotalMatches = 0
                            activeWebView?.clearMatches()
                        } else {
                            activeWebView?.findAllAsync(next)
                        }
                    },
                    onPrevious = { activeWebView?.findNext(false) },
                    onNext = { activeWebView?.findNext(true) },
                    onClose = {
                        showFindInPage = false
                        findQuery = ""
                        activeWebView?.clearMatches()
                    }
                )
            }

            if (showAddShortcutDialog) {
                AddShortcutDialog(
                    onDismiss = { showAddShortcutDialog = false },
                    onConfirm = { title, url ->
                        shortcutsStore.addShortcut(title, url)
                        shortcuts = shortcutsStore.getShortcuts()
                        showAddShortcutDialog = false
                    }
                )
            }

            // CRED NeoPOP Detected Media Sheet (non-DRM only)
            androidx.compose.animation.AnimatedVisibility(
                visible = showDetectedMediaSheet,
                enter = slideInVertically(tween(150)) { it / 3 } + fadeIn(tween(150)),
                exit = slideOutVertically(tween(120)) { it / 3 } + fadeOut(tween(120)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ObsidianColors.Scrim)
                        .clickable { showDetectedMediaSheet = false }
                ) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.65f)
                            .clip(BrowserBottomSheetShape)
                            .background(ObsidianColors.ElevatedCard, BrowserBottomSheetShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, BrowserBottomSheetShape)
                            .clickable(enabled = false) {}
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "DETECTED MEDIA",
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        color = ObsidianColors.ElectricMint
                                    )
                                )
                                Text(
                                    text = "$totalSnifferCount",
                                    style = NeoPopTypography.MetricSmall.copy(
                                        color = ObsidianColors.MutedText
                                    )
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "GRABBER",
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        color = ObsidianColors.CellularCyan
                                    ),
                                    modifier = Modifier
                                        .clip(BrowserPillShape)
                                        .background(ObsidianColors.SubtleSurface, BrowserPillShape)
                                        .border(1.dp, ObsidianColors.CellularCyan.copy(alpha = 0.6f), BrowserPillShape)
                                        .clickable {
                                            showDetectedMediaSheet = false
                                            showGrabberSheet = true
                                            startGrabberCrawl(grabberDepth)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                                if (detectedMediaItems.isNotEmpty()) {
                                    Text(
                                        text = "CLEAR",
                                        style = NeoPopTypography.LabelUppercase.copy(
                                            color = ObsidianColors.CoralRed
                                        ),
                                        modifier = Modifier
                                            .clip(BrowserPillShape)
                                            .background(ObsidianColors.SubtleSurface, BrowserPillShape)
                                            .border(1.dp, ObsidianColors.HairlineBorder, BrowserPillShape)
                                            .clickable {
                                                tabDetectedMedia[currentTab.id] = emptyList()
                                            }
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close detected media",
                                    tint = ObsidianColors.OffWhite,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(BrowserPillShape)
                                        .clickable { showDetectedMediaSheet = false }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (isSocialPage && isResolvingSocialFormats && resolvedSocialFormats.isEmpty()) {
                                item(key = "__social_loading__") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(BrowserSurfaceShape)
                                            .background(ObsidianColors.SubtleSurface, BrowserSurfaceShape)
                                            .border(1.dp, ObsidianColors.HairlineBorder, BrowserSurfaceShape)
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = ObsidianColors.ElectricMint,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "DETECTING DOWNLOADABLE FORMATS...",
                                            style = NeoPopTypography.LabelUppercase.copy(
                                                color = ObsidianColors.ElectricMint
                                            )
                                        )
                                    }
                                }
                            }

                            if (resolvedSocialFormats.isNotEmpty()) {
                                val liveUrl = activeWebView?.url?.takeIf {
                                    it.isNotBlank() && it != "about:blank"
                                } ?: currentTab.url
                                items(resolvedSocialFormats, key = { "fmt_${it.id}_${it.pageUrl}" }) { fmt ->
                                    val badgeColor = if (fmt.isAudioOnly) ObsidianColors.NeoGold else ObsidianColors.ElectricMint
                                    val sizeLabel = if (fmt.estimatedBytes > 0L) {
                                        " • ${Formatters.formatBytes(fmt.estimatedBytes)}"
                                    } else {
                                        ""
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(BrowserSurfaceShape)
                                            .background(ObsidianColors.SubtleSurface, BrowserSurfaceShape)
                                            .border(1.dp, ObsidianColors.HairlineBorder, BrowserSurfaceShape)
                                            .clickable {
                                                val targetUrl = fmt.pageUrl.ifBlank { liveUrl }
                                                val cookies = activeCookieManagerFor(currentTab.isIncognito).getCookie(targetUrl)
                                                val ua = activeWebView?.settings?.userAgentString
                                                onCaptureDownload(
                                                    BrowserDownloadCapture(
                                                        url = targetUrl,
                                                        fileName = "${fmt.title}.${fmt.ext}",
                                                        cookies = cookies,
                                                        userAgent = ua,
                                                        referer = targetUrl,
                                                        preselectedFormatId = fmt.id
                                                    )
                                                )
                                                showDetectedMediaSheet = false
                                            }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = fmt.label.uppercase(),
                                                    style = NeoPopTypography.LabelUppercase.copy(
                                                        color = ObsidianColors.Background
                                                    ),
                                                    modifier = Modifier
                                                        .clip(BrowserPillShape)
                                                        .background(badgeColor, BrowserPillShape)
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                                Text(
                                                    text = "${fmt.ext.uppercase()}$sizeLabel",
                                                    style = NeoPopTypography.MetricSmall.copy(
                                                        color = ObsidianColors.MutedText
                                                    ),
                                                    maxLines = 1
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = fmt.title,
                                                style = NeoPopTypography.MetricSmall.copy(
                                                    color = ObsidianColors.PureWhite
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Icon(
                                            imageVector = Icons.Default.Download,
                                            contentDescription = "Download ${fmt.label}",
                                            tint = badgeColor,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }

                            if (detectedMediaItems.isEmpty() && resolvedSocialFormats.isEmpty() && !isResolvingSocialFormats) {
                                item(key = "__empty__") {
                                    Text(
                                        text = "No downloadable non-DRM media detected on this page.",
                                        style = NeoPopTypography.MetricSmall.copy(
                                            color = ObsidianColors.MutedText
                                        ),
                                        modifier = Modifier.padding(vertical = 24.dp)
                                    )
                                }
                            }

                            items(detectedMediaItems, key = { it.url }) { mediaItem ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(BrowserSurfaceShape)
                                        .background(ObsidianColors.SubtleSurface, BrowserSurfaceShape)
                                        .border(1.dp, ObsidianColors.HairlineBorder, BrowserSurfaceShape)
                                        .clickable {
                                            val cookies = activeCookieManagerFor(currentTab.isIncognito).getCookie(mediaItem.url)
                                            val ua = activeWebView?.settings?.userAgentString
                                            val referer = tabMediaReferers[currentTab.id]?.get(mediaItem.url)
                                                ?: activeWebView?.url
                                                ?: mediaItem.sourcePageUrl
                                            onCaptureDownload(
                                                BrowserDownloadCapture(
                                                    url = mediaItem.url,
                                                    fileName = mediaItem.fileName,
                                                    cookies = cookies,
                                                    userAgent = ua,
                                                    referer = referer
                                                )
                                            )
                                            showDetectedMediaSheet = false
                                        }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = mediaItem.kind.badge,
                                                style = NeoPopTypography.LabelUppercase.copy(
                                                    color = ObsidianColors.Background
                                                ),
                                                modifier = Modifier
                                                    .clip(BrowserPillShape)
                                                    .background(ObsidianColors.ElectricMint, BrowserPillShape)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                            if (!mediaItem.resolution.isNullOrBlank()) {
                                                Text(
                                                    text = mediaItem.resolution.uppercase(),
                                                    style = NeoPopTypography.LabelUppercase.copy(
                                                        color = ObsidianColors.Background
                                                    ),
                                                    modifier = Modifier
                                                        .clip(BrowserPillShape)
                                                        .background(ObsidianColors.NeoGold, BrowserPillShape)
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = mediaItem.fileName,
                                                style = NeoPopTypography.MetricSmall.copy(
                                                    color = ObsidianColors.PureWhite
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        val hostText = runCatching {
                                            URI(mediaItem.url).host?.removePrefix("www.")
                                        }.getOrNull()?.takeIf { it.isNotBlank() }
                                        val extOrMime = mediaItem.mimeType?.substringAfter('/')?.uppercase()
                                            ?: mediaItem.url.substringBefore('?').substringBefore('#')
                                                .substringAfterLast('.', "").uppercase().takeIf { it.length in 2..5 }
                                        val subtitle = listOfNotNull(
                                            mediaItem.resolution?.uppercase(),
                                            extOrMime,
                                            hostText
                                        ).distinct().joinToString(" • ").ifBlank { mediaItem.url }
                                        Text(
                                            text = subtitle,
                                            style = NeoPopTypography.MetricSmall.copy(
                                                color = ObsidianColors.MutedText
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = "Download ${mediaItem.fileName}",
                                        tint = ObsidianColors.ElectricMint,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // CRED NeoPOP Website Media Grabber & Batch Downloader Sheet
            androidx.compose.animation.AnimatedVisibility(
                visible = showGrabberSheet,
                enter = slideInVertically(tween(160)) { it / 4 } + fadeIn(tween(150)),
                exit = slideOutVertically(tween(120)) { it / 4 } + fadeOut(tween(120)),
                modifier = Modifier.fillMaxSize()
            ) {
                SiteGrabberSheet(
                    pageUrl = activeWebView?.url ?: currentTab.url,
                    items = grabberItems,
                    progress = grabberProgress,
                    crawlDepth = grabberDepth,
                    typeFilter = grabberTypeFilter,
                    sizeFilter = grabberSizeFilter,
                    folderFilter = grabberFolderFilter,
                    sortField = grabberSortField,
                    sortAscending = grabberSortAscending,
                    searchQuery = grabberQuery,
                    selectedUrls = selectedGrabUrls,
                    onDepthChange = { grabberDepth = it },
                    onRescan = { startGrabberCrawl(grabberDepth) },
                    onStopCrawl = {
                        grabCrawlJob?.cancel()
                        grabberProgress = grabberProgress.copy(isRunning = false)
                    },
                    onTypeFilterChange = { grabberTypeFilter = it },
                    onSizeFilterChange = { grabberSizeFilter = it },
                    onFolderFilterChange = { grabberFolderFilter = it },
                    onSortChange = { field ->
                        if (grabberSortField == field) {
                            grabberSortAscending = !grabberSortAscending
                        } else {
                            grabberSortField = field
                            grabberSortAscending = field != GrabberSortField.SIZE
                        }
                    },
                    onQueryChange = { grabberQuery = it },
                    onToggleSelect = { url ->
                        selectedGrabUrls = if (url in selectedGrabUrls) {
                            selectedGrabUrls - url
                        } else {
                            selectedGrabUrls + url
                        }
                    },
                    onToggleFolderSelect = { folderItems ->
                        val folderUrls = folderItems.map { it.url }.toSet()
                        val allSelected = folderUrls.isNotEmpty() && folderUrls.all { it in selectedGrabUrls }
                        selectedGrabUrls = if (allSelected) {
                            selectedGrabUrls - folderUrls
                        } else {
                            selectedGrabUrls + folderUrls
                        }
                    },
                    onSelectAll = { visibleItems ->
                        selectedGrabUrls = selectedGrabUrls + visibleItems.map { it.url }
                    },
                    onClearSelection = { selectedGrabUrls = emptySet() },
                    onBatchDownload = { chosenItems ->
                        val ua = activeWebView?.settings?.userAgentString
                        val pageHost = runCatching {
                            java.net.URI(activeWebView?.url ?: currentTab.url).host
                        }.getOrNull()?.takeIf { it.isNotBlank() }
                        val captures = chosenItems.map { item ->
                            val targetDir = when {
                                item.folderPath.isNotBlank() -> item.folderPath
                                chosenItems.any { it.folderPath.isNotBlank() } && pageHost != null -> pageHost
                                else -> null
                            }
                            BrowserDownloadCapture(
                                url = item.url,
                                fileName = item.fileName,
                                cookies = activeCookieManagerFor(currentTab.isIncognito).getCookie(item.url),
                                userAgent = ua,
                                referer = item.sourcePageUrl ?: activeWebView?.url ?: currentTab.url,
                                relativeDir = targetDir
                            )
                        }
                        onBatchDownload(captures)
                        selectedGrabUrls = emptySet()
                        showGrabberSheet = false
                    },
                    onClose = { showGrabberSheet = false }
                )
            }

            // Full-width flush, organized grid Browser Menu (top identity card preserved)
            if (showBrowserMenu) {
                val livePageUrl = if (isHome) {
                    HOME_URL
                } else {
                    activeWebView?.url?.takeIf {
                        it.isNotBlank() && it != "about:blank"
                    } ?: currentTab.url
                }
                val livePageTitle = if (isHome) {
                    "Velocity Home"
                } else {
                    activeWebView?.title?.takeIf { it.isNotBlank() } ?: currentTab.title
                }
                val isBookmarked = remember(livePageUrl, bookmarks, isHome) {
                    !isHome && bookmarksStore.isBookmarked(livePageUrl)
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(5f)
                        .background(ObsidianColors.Background.copy(alpha = 0.56f))
                        .clickable { showBrowserMenu = false }
                ) {
                    val incognitoAccent = Color(0xFFC084FC)
                    Column(
                        modifier = Modifier
                            .align(if (bottomAddressBar) Alignment.BottomCenter else Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(ObsidianColors.ElevatedCard.copy(alpha = 0.97f))
                            .clickable(enabled = false) {}
                    ) {
                        if (bottomAddressBar) {
                            HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)
                        }
                        val capsuleShape = RoundedCornerShape(10.dp)
                        val hostLabel = if (isHome) {
                            if (currentTab.isIncognito) "Private Session" else "Speed Dial"
                        } else {
                            BrowserFaviconCache.hostForUrl(livePageUrl) ?: livePageUrl
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // 1. Page Identity Strip (unchanged top bar layout)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(capsuleShape)
                                    .background(ObsidianColors.SubtleSurface, capsuleShape)
                                    .border(1.dp, ObsidianColors.HairlineBorder, capsuleShape)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                WebsiteFavicon(
                                    url = if (isHome) "" else livePageUrl,
                                    fallbackTint = if (currentTab.isIncognito) incognitoAccent else ObsidianColors.ElectricMint,
                                    size = 20.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = livePageTitle.ifBlank { hostLabel },
                                        style = NeoPopTypography.TitleMedium.copy(
                                            fontSize = 12.sp,
                                            color = ObsidianColors.PureWhite
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = hostLabel,
                                        style = NeoPopTypography.MetricSmall.copy(
                                            fontSize = 9.5.sp,
                                            color = ObsidianColors.MutedText
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    enabled = !isHome,
                                    onClick = {
                                        showBrowserMenu = false
                                        val added = bookmarksStore.toggleBookmark(livePageUrl, livePageTitle)
                                        bookmarks = bookmarksStore.getBookmarks()
                                        Toast.makeText(
                                            context,
                                            if (added) "Bookmarked" else "Removed bookmark",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                        contentDescription = if (isBookmarked) "Remove bookmark" else "Bookmark",
                                        tint = when {
                                            isHome -> ObsidianColors.SubtleText
                                            isBookmarked -> ObsidianColors.NeoGold
                                            else -> ObsidianColors.OffWhite
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    enabled = !isHome,
                                    onClick = {
                                        showBrowserMenu = false
                                        copyPageLink(context, livePageUrl)
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Copy URL",
                                        tint = if (isHome) ObsidianColors.SubtleText else ObsidianColors.OffWhite,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    enabled = !isHome,
                                    onClick = {
                                        showBrowserMenu = false
                                        sharePageLink(context, livePageUrl, livePageTitle)
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = "Share link",
                                        tint = if (isHome) ObsidianColors.SubtleText else ObsidianColors.OffWhite,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        showBrowserMenu = false
                                        navigateTo(HOME_URL)
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Home,
                                        contentDescription = "Home",
                                        tint = ObsidianColors.ElectricMint,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }

                            // 2. Symmetrical 4-Column Row 1: Tabs & Library
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                BrowserMenuGridTile(
                                    icon = Icons.Default.Add,
                                    label = "New Tab",
                                    accent = ObsidianColors.ElectricMint,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        openNewTab(false)
                                    }
                                )
                                BrowserMenuGridTile(
                                    icon = Icons.Default.VisibilityOff,
                                    label = "Private",
                                    accent = incognitoAccent,
                                    active = currentTab.isIncognito,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        openNewTab(true)
                                    }
                                )
                                BrowserMenuGridTile(
                                    icon = Icons.Default.History,
                                    label = "History",
                                    accent = ObsidianColors.OffWhite,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        historyEntries = historyStore.getEntries()
                                        bookmarks = bookmarksStore.getBookmarks()
                                        historyInitialShowBookmarks = false
                                        showHistorySheet = true
                                    }
                                )
                                BrowserMenuGridTile(
                                    icon = Icons.Default.Bookmarks,
                                    label = "Bookmarks",
                                    accent = ObsidianColors.NeoGold,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        historyEntries = historyStore.getEntries()
                                        bookmarks = bookmarksStore.getBookmarks()
                                        historyInitialShowBookmarks = true
                                        showHistorySheet = true
                                    }
                                )
                            }

                            // 3. Symmetrical 4-Column Row 2: Capture, Tools & Passwords
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                BrowserMenuGridTile(
                                    icon = Icons.Default.Sensors,
                                    label = "Sniffer",
                                    accent = ObsidianColors.ElectricMint,
                                    enabled = canGrabMedia,
                                    badgeCount = totalSnifferCount,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        showDetectedMediaSheet = true
                                    }
                                )
                                BrowserMenuGridTile(
                                    icon = Icons.Default.TravelExplore,
                                    label = "Grabber",
                                    accent = ObsidianColors.CellularCyan,
                                    enabled = !isHome,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        focusManager.clearFocus()
                                        showGrabberSheet = true
                                        if (grabberItems.isEmpty() && !grabberProgress.isRunning) {
                                            startGrabberCrawl(grabberDepth)
                                        }
                                    }
                                )
                                BrowserMenuGridTile(
                                    icon = Icons.Default.PictureAsPdf,
                                    label = "Save PDF",
                                    accent = ObsidianColors.NeoGold,
                                    enabled = !isHome,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        savePageAsPdf(context, activeWebView, livePageTitle)
                                    }
                                )
                                BrowserMenuGridTile(
                                    icon = Icons.Default.Key,
                                    label = "Passwords",
                                    accent = ObsidianColors.ElectricMint,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        showPasswordsPage = true
                                    }
                                )
                            }

                            // 4. Symmetrical 4-Column Row 3: Page & Shield Toggles
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                BrowserMenuGridTile(
                                    icon = Icons.Default.FindInPage,
                                    label = "Find",
                                    accent = ObsidianColors.CellularCyan,
                                    active = showFindInPage,
                                    enabled = !isHome,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        showFindInPage = true
                                    }
                                )
                                BrowserMenuGridTile(
                                    icon = Icons.Default.DesktopWindows,
                                    label = "Desktop",
                                    accent = ObsidianColors.ElectricMint,
                                    active = desktopMode,
                                    enabled = !isHome,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        val nextDesktop = !desktopMode
                                        tabDesktopMode[currentTab.id] = nextDesktop
                                        activeWebView?.let { wv ->
                                            wv.settings.userAgentString = if (nextDesktop) CHROME_DESKTOP_UA else CHROME_MOBILE_UA
                                            wv.settings.setSupportZoom(true)
                                            wv.settings.builtInZoomControls = true
                                            wv.settings.displayZoomControls = false
                                            wv.settings.useWideViewPort = true
                                            wv.settings.loadWithOverviewMode = true
                                            wv.setInitialScale(0)
                                            wv.evaluateJavascript(buildChromeUaShimJs(nextDesktop), null)
                                            wv.evaluateJavascript(buildViewportMetaJs(nextDesktop), null)
                                            wv.reload()
                                        }
                                    }
                                )
                                BrowserMenuGridTile(
                                    icon = Icons.Default.Shield,
                                    label = "uBlock",
                                    accent = ObsidianColors.ElectricMint,
                                    active = effectiveAdBlockEnabled,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        val next = !effectiveAdBlockEnabled
                                        localAdBlockOverride = next
                                        onToggleAdBlock?.invoke(next)
                                        activeWebView?.settings?.javaScriptCanOpenWindowsAutomatically = !next
                                        activeWebView?.reload()
                                    }
                                )
                                BrowserMenuGridTile(
                                    icon = Icons.Default.DarkMode,
                                    label = "Dark",
                                    accent = ObsidianColors.CellularCyan,
                                    active = effectiveForceDarkWeb,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showBrowserMenu = false
                                        val next = !effectiveForceDarkWeb
                                        localForceDarkOverride = next
                                        onToggleForceDarkWeb?.invoke(next)
                                    }
                                )
                            }

                            // 5. Balanced Utility Footer (Clear Data • Shortcut • Downloads • Settings)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(ObsidianColors.CoralRed.copy(alpha = 0.11f))
                                        .border(
                                            1.dp,
                                            ObsidianColors.CoralRed.copy(alpha = 0.35f),
                                            RoundedCornerShape(9.dp)
                                        )
                                        .clickable {
                                            showBrowserMenu = false
                                            showClearDataDialog = true
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteSweep,
                                        contentDescription = "Clear Data",
                                        tint = ObsidianColors.CoralRed,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "Clear Data",
                                        style = NeoPopTypography.MetricSmall.copy(
                                            fontSize = 10.sp,
                                            color = ObsidianColors.CoralRed
                                        )
                                    )
                                }

                                if (!isHome) {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(ObsidianColors.SubtleSurface)
                                            .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(9.dp))
                                            .clickable {
                                                showBrowserMenu = false
                                                val titleForShortcut = livePageTitle
                                                    .ifBlank { BrowserFaviconCache.hostForUrl(livePageUrl) ?: livePageUrl }
                                                    .take(24)
                                                shortcutsStore.addShortcut(titleForShortcut, livePageUrl)
                                                shortcuts = shortcutsStore.getShortcuts()
                                                Toast.makeText(context, "Added to shortcuts", Toast.LENGTH_SHORT).show()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AddLink,
                                            contentDescription = "Add Shortcut",
                                            tint = ObsidianColors.ElectricMint,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Pin",
                                            style = NeoPopTypography.MetricSmall.copy(
                                                fontSize = 10.sp,
                                                color = ObsidianColors.OffWhite
                                            )
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.weight(1f))

                                if (onExitBrowser != null) {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(ObsidianColors.ElectricMint.copy(alpha = 0.12f))
                                            .border(
                                                1.dp,
                                                ObsidianColors.ElectricMint.copy(alpha = 0.35f),
                                                RoundedCornerShape(9.dp)
                                            )
                                            .clickable {
                                                showBrowserMenu = false
                                                onExitBrowser()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Download,
                                            contentDescription = "Downloads",
                                            tint = ObsidianColors.ElectricMint,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Downloads",
                                            style = NeoPopTypography.MetricSmall.copy(
                                                fontSize = 10.sp,
                                                color = ObsidianColors.ElectricMint
                                            )
                                        )
                                    }
                                }

                                if (onOpenSettings != null) {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(ObsidianColors.SubtleSurface)
                                            .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(9.dp))
                                            .clickable {
                                                showBrowserMenu = false
                                                onOpenSettings()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Settings,
                                            contentDescription = "Settings",
                                            tint = ObsidianColors.OffWhite,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (!bottomAddressBar) {
                            HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)
                        }
                    }
                }
            }

            // Popup Searchable History & Bookmarks (swipe-down to dismiss, swipe-left item to remove)
            androidx.compose.animation.AnimatedVisibility(
                visible = showHistorySheet,
                enter = slideInVertically(tween(160)) { it / 4 } + fadeIn(tween(140)),
                exit = slideOutVertically(tween(120)) { it / 4 } + fadeOut(tween(120)),
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(6f)
            ) {
                BrowserHistoryOverlay(
                    entries = historyEntries,
                    bookmarks = bookmarks,
                    initialShowBookmarks = historyInitialShowBookmarks,
                    onNavigate = { url ->
                        navigateTo(url)
                        showHistorySheet = false
                    },
                    onDeleteSingle = { id ->
                        historyStore.deleteEntry(id)
                        historyEntries = historyStore.getEntries()
                    },
                    onDeleteBatch = { ids ->
                        historyStore.deleteEntries(ids)
                        historyEntries = historyStore.getEntries()
                    },
                    onDeleteBookmark = { id ->
                        bookmarksStore.deleteBookmark(id)
                        bookmarks = bookmarksStore.getBookmarks()
                    },
                    onClearRange = { sinceEpochMs, alsoClearSiteData ->
                        if (sinceEpochMs <= 0L) {
                            historyStore.clearAll()
                        } else {
                            historyStore.clearSince(sinceEpochMs)
                        }
                        if (alsoClearSiteData) {
                            runCatching {
                                CookieManager.getInstance().removeAllCookies(null)
                                CookieManager.getInstance().flush()
                                android.webkit.WebStorage.getInstance().deleteAllData()
                            }
                        }
                        historyEntries = historyStore.getEntries()
                    },
                    onClose = { showHistorySheet = false }
                )
            }
        }
        if (bottomAddressBar) {
            BrowserAddressAndProgressBar()
        }
        }

        // Popup Tab Switcher with Separate Normal & Private Spaces + Swipe Gestures
        androidx.compose.animation.AnimatedVisibility(
            visible = showTabSwitcher,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .fillMaxSize()
                .zIndex(7f)
        ) {
            AndroidTabSwitcherOverlay(
                tabs = tabs,
                activeTabIndex = activeTabIndex,
                tabThumbnails = tabThumbnails,
                onSelectTabById = { tabId ->
                    val idx = tabs.indexOfFirst { it.id == tabId }
                    if (idx in tabs.indices) {
                        activeTabIndex = idx
                        setUrlInputText(displayUrlForInput(tabs[idx].url))
                        showTabSwitcher = false
                    }
                },
                onCloseTabById = { tabId ->
                    val idx = tabs.indexOfFirst { it.id == tabId }
                    if (idx in tabs.indices) {
                        closeTabAt(idx)
                    }
                },
                onNewTab = { openNewTab(false) },
                onNewIncognitoTab = { openNewTab(true) },
                onCloseSpace = closeSpaceTabs,
                onDismiss = { showTabSwitcher = false }
            )
        }

        if (backHistoryPopupEntries.isNotEmpty()) {
            val anchorX = ((backButtonBoundsRoot?.left ?: 0f) - rootBoxOriginInRoot.x)
                .coerceAtLeast(8f)
                .roundToInt()
            val displayIndices = if (bottomAddressBar) {
                backHistoryPopupEntries.indices.reversed().toList()
            } else {
                backHistoryPopupEntries.indices.toList()
            }
            Column(
                modifier = Modifier
                    .align(if (bottomAddressBar) Alignment.BottomStart else Alignment.TopStart)
                    .padding(
                        top = if (!bottomAddressBar) 56.dp else 0.dp,
                        bottom = if (bottomAddressBar) 56.dp else 0.dp,
                        end = 12.dp
                    )
                    .offset { IntOffset(anchorX, 0) }
                    .width(248.dp)
                    .zIndex(8.5f)
                    .clip(BrowserSurfaceShape)
                    .background(ObsidianColors.ElevatedCard, BrowserSurfaceShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, BrowserSurfaceShape)
            ) {
                displayIndices.forEachIndexed { listPos, entryIdx ->
                    val entry = backHistoryPopupEntries[entryIdx]
                    val hovered = backHistoryHoveredIdx == entryIdx
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (hovered) ObsidianColors.ElectricMint.copy(alpha = 0.22f) else Color.Transparent)
                            .onGloballyPositioned { coords ->
                                backHistoryItemBounds[entryIdx] = coords.boundsInRoot()
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        WebsiteFavicon(
                            url = entry.url,
                            fallbackTint = if (hovered) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                            size = 14.dp
                        )
                        Text(
                            text = entry.title,
                            style = NeoPopTypography.MetricSmall.copy(
                                color = if (hovered) ObsidianColors.PureWhite else ObsidianColors.OffWhite
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (listPos < displayIndices.lastIndex) {
                        HorizontalDivider(color = ObsidianColors.HairlineBorder.copy(alpha = 0.5f), thickness = 0.5.dp)
                    }
                }
            }
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = showPasswordsPage,
            enter = fadeIn(tween(150)) + androidx.compose.animation.slideInHorizontally(tween(180)) { it / 10 },
            exit = fadeOut(tween(130)) + androidx.compose.animation.slideOutHorizontally(tween(150)) { it / 10 },
            modifier = Modifier
                .fillMaxSize()
                .zIndex(8.5f)
        ) {
            PasswordsScreen(
                onBack = { showPasswordsPage = false },
                pageUrlForHighlight = if (isHome) null else currentTab.url,
                onFillCredential = { entry ->
                    activeWebView?.evaluateJavascript(
                        BrowserPasswordStore.buildAutofillCredentialsJs(
                            username = entry.username,
                            password = entry.password
                        ),
                        null
                    )
                    autofillSuggestionForTab = null
                }
            )
        }

        if (showClearDataDialog) {
            ClearBrowsingDataDialog(
                onDismiss = { showClearDataDialog = false },
                onConfirm = { clearHistory, clearCookies, clearCache ->
                    showClearDataDialog = false
                    BrowserClearDataHelper.clear(
                        context = context,
                        clearHistory = clearHistory,
                        clearCookiesAndSiteData = clearCookies,
                        clearCache = clearCache,
                        activeWebViews = tabWebViews.values
                    )
                    if (clearHistory) {
                        historyEntries = historyStore.getEntries()
                    }
                    Toast.makeText(context, "Browsing data cleared", Toast.LENGTH_SHORT).show()
                }
            )
        }

        val activeCustomVideo = customVideoView
        if (activeCustomVideo != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .zIndex(9f)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = {
                        (activeCustomVideo.parent as? ViewGroup)?.removeView(activeCustomVideo)
                        activeCustomVideo
                    }
                )
            }
        }
    }
}

@Composable
private fun SwipeDismissPopupSheet(
    onDismiss: () -> Unit,
    heightFraction: Float = 0.72f,
    horizontalPaddingDp: Int = 12,
    bottomPaddingDp: Int = 14,
    content: @Composable ColumnScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val dragOffsetY = remember { Animatable(0f) }
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 96.dp.toPx() }
    val popupShape = RoundedCornerShape(16.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianColors.Scrim)
            .clickable(onClick = onDismiss)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = horizontalPaddingDp.dp, vertical = bottomPaddingDp.dp)
                .fillMaxHeight(heightFraction)
                .offset { IntOffset(0, dragOffsetY.value.roundToInt()) }
                .clip(popupShape)
                .background(ObsidianColors.ElevatedCard, popupShape)
                .border(1.dp, ObsidianColors.HairlineBorder, popupShape)
                .clickable(enabled = false) {}
        ) {
            // Swipe-down drag handle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, dragAmount ->
                                val next = (dragOffsetY.value + dragAmount).coerceAtLeast(0f)
                                scope.launch { dragOffsetY.snapTo(next) }
                            },
                            onDragEnd = {
                                scope.launch {
                                    if (dragOffsetY.value > dismissThresholdPx) {
                                        onDismiss()
                                    } else {
                                        dragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    dragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                                }
                            }
                        )
                    }
                    .padding(top = 10.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp)
                        .clip(BrowserPillShape)
                        .background(ObsidianColors.StrongBorder, BrowserPillShape)
                )
            }

            content()
        }
    }
}

private data class PendingPasswordPrompt(
    val url: String,
    val host: String,
    val username: String,
    val password: String,
    val isUpdate: Boolean
)

@Composable
private fun BrowserMenuGridTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    badgeCount: Int = 0,
    onClick: () -> Unit
) {
    val tileShape = RoundedCornerShape(10.dp)
    val highlighted = active || badgeCount > 0
    Box(
        modifier = modifier
            .clip(tileShape)
            .background(
                when {
                    !enabled -> ObsidianColors.SubtleSurface.copy(alpha = 0.55f)
                    highlighted -> accent.copy(alpha = 0.14f)
                    else -> ObsidianColors.SubtleSurface
                },
                tileShape
            )
            .border(
                1.dp,
                when {
                    !enabled -> ObsidianColors.HairlineBorder.copy(alpha = 0.5f)
                    highlighted -> accent.copy(alpha = 0.55f)
                    else -> ObsidianColors.HairlineBorder
                },
                tileShape
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (enabled) accent else ObsidianColors.SubtleText,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = NeoPopTypography.MetricSmall.copy(
                    fontSize = 9.5.sp,
                    color = when {
                        !enabled -> ObsidianColors.SubtleText
                        highlighted -> accent
                        else -> ObsidianColors.OffWhite
                    }
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 4.dp)
                    .clip(BrowserPillShape)
                    .background(accent, BrowserPillShape)
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(
                    text = if (badgeCount > 99) "99+" else "$badgeCount",
                    style = NeoPopTypography.MetricSmall.copy(
                        fontSize = 8.sp,
                        lineHeight = 9.sp,
                        color = ObsidianColors.Background
                    )
                )
            }
        }
    }
}

@Composable
private fun TabCountButton(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val label = if (count > 99) "99+" else count.toString()
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(BrowserPillShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(5.dp))
                .border(1.5.dp, ObsidianColors.OffWhite, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = NeoPopTypography.MetricSmall.copy(
                    color = ObsidianColors.OffWhite
                ),
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun AndroidTabSwitcherOverlay(
    tabs: List<BrowserTab>,
    activeTabIndex: Int,
    tabThumbnails: Map<String, Bitmap>,
    onSelectTabById: (String) -> Unit,
    onCloseTabById: (String) -> Unit,
    onNewTab: () -> Unit,
    onNewIncognitoTab: () -> Unit,
    onCloseSpace: (incognitoSpace: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val incognitoAccent = Color(0xFFC084FC)
    val activeTab = tabs.getOrNull(activeTabIndex)
    val pagerState = rememberPagerState(
        initialPage = if (activeTab?.isIncognito == true) 1 else 0,
        pageCount = { 2 }
    )
    val scope = rememberCoroutineScope()
    val normalTabs = remember(tabs.toList()) { tabs.filter { !it.isIncognito } }
    val privateTabs = remember(tabs.toList()) { tabs.filter { it.isIncognito } }
    val onPrivatePage = pagerState.currentPage == 1

    SwipeDismissPopupSheet(
        onDismiss = onDismiss,
        heightFraction = 0.72f,
        horizontalPaddingDp = 12,
        bottomPaddingDp = 14
    ) {
        // Segmented Standard vs Private Space Tabs (swipe card to dismiss)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(BrowserPillShape)
                        .background(
                            if (!onPrivatePage) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                            BrowserPillShape
                        )
                        .clickable { scope.launch { pagerState.animateScrollToPage(0) } }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Public,
                        contentDescription = null,
                        tint = if (!onPrivatePage) ObsidianColors.Background else ObsidianColors.OffWhite,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "TABS (${normalTabs.size})",
                        style = NeoPopTypography.LabelUppercase.copy(
                            fontSize = 10.sp,
                            color = if (!onPrivatePage) ObsidianColors.Background else ObsidianColors.OffWhite
                        )
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(BrowserPillShape)
                        .background(
                            if (onPrivatePage) incognitoAccent else ObsidianColors.SubtleSurface,
                            BrowserPillShape
                        )
                        .clickable { scope.launch { pagerState.animateScrollToPage(1) } }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = null,
                        tint = if (onPrivatePage) ObsidianColors.Background else incognitoAccent,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "PRIVATE (${privateTabs.size})",
                        style = NeoPopTypography.LabelUppercase.copy(
                            fontSize = 10.sp,
                            color = if (onPrivatePage) ObsidianColors.Background else incognitoAccent
                        )
                    )
                }
            }
        }

        HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) { page ->
            val spaceIsPrivate = page == 1
            val spaceTabs = if (spaceIsPrivate) privateTabs else normalTabs
            if (spaceTabs.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (spaceIsPrivate) Icons.Default.VisibilityOff else Icons.Default.Public,
                        contentDescription = null,
                        tint = if (spaceIsPrivate) incognitoAccent else ObsidianColors.MutedText,
                        modifier = Modifier.size(30.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (spaceIsPrivate) "PRIVATE SPACE IS EMPTY" else "NO TABS OPEN",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .clip(BrowserPillShape)
                            .background(ObsidianColors.SubtleSurface, BrowserPillShape)
                            .border(
                                1.dp,
                                if (spaceIsPrivate) incognitoAccent else ObsidianColors.ElectricMint,
                                BrowserPillShape
                            )
                            .clickable { if (spaceIsPrivate) onNewIncognitoTab() else onNewTab() }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = if (spaceIsPrivate) incognitoAccent else ObsidianColors.ElectricMint,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (spaceIsPrivate) "NEW PRIVATE TAB" else "NEW TAB",
                            style = NeoPopTypography.LabelUppercase.copy(
                                color = if (spaceIsPrivate) incognitoAccent else ObsidianColors.ElectricMint
                            )
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(spaceTabs, key = { it.id }) { tab ->
                        val isSelected = tab.id == activeTab?.id
                        val accentColor = if (tab.isIncognito) incognitoAccent else ObsidianColors.ElectricMint
                        val headerTitle = remember(tab.title, tab.url) {
                            tab.title.takeIf { it.isNotBlank() && it != HOME_URL }
                                ?: if (tab.url == HOME_URL) {
                                    "New Tab"
                                } else {
                                    runCatching { URI(tab.url).host?.removePrefix("www.") }.getOrNull() ?: "Tab"
                                }
                        }
                        val previewBitmap = tabThumbnails[tab.id]
                        val haptic = LocalHapticFeedback.current
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                if (value != SwipeToDismissBoxValue.Settled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onCloseTabById(tab.id)
                                    true
                                } else {
                                    false
                                }
                            },
                            positionalThreshold = { totalDistance -> totalDistance * 0.35f }
                        )
                        SwipeToDismissBox(
                            state = dismissState,
                            enableDismissFromStartToEnd = true,
                            enableDismissFromEndToStart = true,
                            backgroundContent = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(176.dp)
                                        .clip(BrowserSurfaceShape)
                                        .background(ObsidianColors.CoralRed.copy(alpha = 0.22f), BrowserSurfaceShape)
                                        .border(1.dp, ObsidianColors.CoralRed.copy(alpha = 0.55f), BrowserSurfaceShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteSweep,
                                        contentDescription = "Dismiss tab",
                                        tint = ObsidianColors.CoralRed,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(176.dp)
                                    .clip(BrowserSurfaceShape)
                                    .background(ObsidianColors.Background, BrowserSurfaceShape)
                                    .border(
                                        width = if (isSelected) 2.dp else 1.dp,
                                        color = if (isSelected) accentColor else ObsidianColors.HairlineBorder,
                                        shape = BrowserSurfaceShape
                                    )
                                    .clickable { onSelectTabById(tab.id) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(if (isSelected) ObsidianColors.SubtleSurface else ObsidianColors.ElevatedCard)
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    when {
                                        tab.isIncognito -> Icon(
                                            imageVector = Icons.Default.VisibilityOff,
                                            contentDescription = null,
                                            tint = incognitoAccent,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        tab.url == HOME_URL -> Icon(
                                            imageVector = Icons.Default.Home,
                                            contentDescription = null,
                                            tint = if (isSelected) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        else -> WebsiteFavicon(
                                            url = tab.url,
                                            fallbackTint = if (isSelected) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                                            size = 14.dp
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = headerTitle,
                                        style = NeoPopTypography.MetricSmall.copy(
                                            color = if (isSelected) ObsidianColors.PureWhite else ObsidianColors.OffWhite
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)
                            Box(
                                modifier = Modifier.fillMaxSize()
                            ) {
                                if (tab.url != HOME_URL && previewBitmap != null) {
                                    Image(
                                        bitmap = previewBitmap.asImageBitmap(),
                                        contentDescription = headerTitle,
                                        contentScale = ContentScale.Crop,
                                        alignment = Alignment.TopCenter,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(ObsidianColors.Background)
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(0.7f)
                                                .height(10.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(ObsidianColors.ElevatedCard)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(22.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(ObsidianColors.SubtleSurface)
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(24.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(ObsidianColors.ElevatedCard)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(24.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(ObsidianColors.ElevatedCard)
                                            )
                                        }
                                    }
                                }
                                if (isSelected) {
                                    Text(
                                        text = "ACTIVE",
                                        style = NeoPopTypography.LabelUppercase.copy(
                                            fontSize = 8.sp,
                                            color = ObsidianColors.Background
                                        ),
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(6.dp)
                                            .clip(BrowserPillShape)
                                            .background(accentColor, BrowserPillShape)
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        }
                    }
                }
            }
        }

        // Bottom bar with tabs: + New Tab & Close All moved down beside the tabs
        val spaceList = if (onPrivatePage) privateTabs else normalTabs
        HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .clip(BrowserPillShape)
                    .background(ObsidianColors.SubtleSurface, BrowserPillShape)
                    .border(
                        1.dp,
                        if (onPrivatePage) incognitoAccent.copy(alpha = 0.6f) else ObsidianColors.ElectricMint.copy(alpha = 0.6f),
                        BrowserPillShape
                    )
                    .clickable { if (onPrivatePage) onNewIncognitoTab() else onNewTab() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = if (onPrivatePage) incognitoAccent else ObsidianColors.ElectricMint,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (onPrivatePage) "NEW PRIVATE" else "NEW TAB",
                    style = NeoPopTypography.LabelUppercase.copy(
                        fontSize = 9.5.sp,
                        color = if (onPrivatePage) incognitoAccent else ObsidianColors.ElectricMint
                    )
                )
            }

            if (spaceList.isNotEmpty() && (onPrivatePage || spaceList.size > 1)) {
                Text(
                    text = "CLOSE ALL",
                    style = NeoPopTypography.LabelUppercase.copy(
                        fontSize = 9.5.sp,
                        color = ObsidianColors.CoralRed
                    ),
                    modifier = Modifier
                        .clip(BrowserPillShape)
                        .background(ObsidianColors.CoralRed.copy(alpha = 0.12f), BrowserPillShape)
                        .border(1.dp, ObsidianColors.CoralRed.copy(alpha = 0.45f), BrowserPillShape)
                        .clickable { onCloseSpace(onPrivatePage) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

internal data class HistoryDateGroup(
    val label: String,
    val entries: List<BrowserHistoryEntry>
)

internal fun groupHistoryByDate(entries: List<BrowserHistoryEntry>): List<HistoryDateGroup> {
    if (entries.isEmpty()) return emptyList()
    val calNow = Calendar.getInstance()
    val todayStart = (calNow.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val yesterdayStart = todayStart - 86_400_000L
    val currentYear = calNow.get(Calendar.YEAR)
    val sameYearFormatter = SimpleDateFormat("EEE, MMM dd", Locale.getDefault())
    val olderFormatter = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
    val calEntry = Calendar.getInstance()

    val grouped = LinkedHashMap<String, MutableList<BrowserHistoryEntry>>()
    entries.sortedByDescending { it.visitedAt }.forEach { entry ->
        val label = when {
            entry.visitedAt >= todayStart -> "TODAY"
            entry.visitedAt >= yesterdayStart -> "YESTERDAY"
            else -> {
                calEntry.timeInMillis = entry.visitedAt
                if (calEntry.get(Calendar.YEAR) == currentYear) {
                    sameYearFormatter.format(Date(entry.visitedAt)).uppercase(Locale.US)
                } else {
                    olderFormatter.format(Date(entry.visitedAt)).uppercase(Locale.US)
                }
            }
        }
        grouped.getOrPut(label) { mutableListOf() }.add(entry)
    }
    return grouped.map { (label, list) -> HistoryDateGroup(label, list) }
}

@Composable
private fun BrowserHistoryOverlay(
    entries: List<BrowserHistoryEntry>,
    bookmarks: List<BrowserBookmark>,
    initialShowBookmarks: Boolean,
    onNavigate: (String) -> Unit,
    onDeleteSingle: (String) -> Unit,
    onDeleteBatch: (Set<String>) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onClearRange: (sinceEpochMs: Long, alsoClearSiteData: Boolean) -> Unit,
    onClose: () -> Unit
) {
    var showingBookmarks by remember(initialShowBookmarks) { mutableStateOf(initialShowBookmarks) }
    var searchQuery by remember { mutableStateOf("") }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showClearDialog by remember { mutableStateOf(false) }
    var sortNewestFirst by remember { mutableStateOf(true) }

    val filteredGroups = remember(entries, searchQuery, sortNewestFirst) {
        val q = searchQuery.trim()
        val matching = if (q.isEmpty()) {
            entries
        } else {
            entries.filter {
                it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true)
            }
        }
        val groups = groupHistoryByDate(matching)
        if (sortNewestFirst) {
            groups
        } else {
            groups.reversed().map { it.copy(entries = it.entries.reversed()) }
        }
    }
    val filteredBookmarks = remember(bookmarks, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            bookmarks
        } else {
            bookmarks.filter {
                it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true)
            }
        }
    }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    SwipeDismissPopupSheet(
        onDismiss = onClose,
        heightFraction = 0.78f,
        horizontalPaddingDp = 12,
        bottomPaddingDp = 14
    ) {
        // Header Bar with History | Bookmarks space pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = ObsidianColors.OffWhite,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (selectionMode) {
                    Text(
                        text = "${selectedIds.size} SELECTED",
                        style = NeoPopTypography.TitleMedium.copy(color = ObsidianColors.PureWhite)
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .clip(BrowserPillShape)
                            .background(
                                if (!showingBookmarks) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                                BrowserPillShape
                            )
                            .clickable { showingBookmarks = false }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "HISTORY",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 10.sp,
                                color = if (!showingBookmarks) ObsidianColors.Background else ObsidianColors.OffWhite
                            )
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(BrowserPillShape)
                            .background(
                                if (showingBookmarks) ObsidianColors.NeoGold else ObsidianColors.SubtleSurface,
                                BrowserPillShape
                            )
                            .clickable {
                                showingBookmarks = true
                                selectionMode = false
                                selectedIds = emptySet()
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "BOOKMARKS (${bookmarks.size})",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 10.sp,
                                color = if (showingBookmarks) ObsidianColors.Background else ObsidianColors.OffWhite
                            )
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (showingBookmarks) {
                    Unit
                } else if (selectionMode) {
                    if (selectedIds.isNotEmpty()) {
                        Text(
                            text = "REMOVE (${selectedIds.size})",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 10.sp,
                                color = ObsidianColors.Background
                            ),
                            modifier = Modifier
                                .clip(BrowserPillShape)
                                .background(ObsidianColors.CoralRed, BrowserPillShape)
                                .clickable {
                                    onDeleteBatch(selectedIds)
                                    selectedIds = emptySet()
                                    selectionMode = false
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Text(
                        text = "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(fontSize = 10.sp, color = ObsidianColors.OffWhite),
                        modifier = Modifier
                            .clip(BrowserPillShape)
                            .background(ObsidianColors.SubtleSurface, BrowserPillShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, BrowserPillShape)
                            .clickable {
                                selectionMode = false
                                selectedIds = emptySet()
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                } else {
                    if (entries.isNotEmpty()) {
                        IconButton(
                            onClick = { sortNewestFirst = !sortNewestFirst },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = if (sortNewestFirst) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
                                contentDescription = if (sortNewestFirst) "Newest first" else "Oldest first",
                                tint = ObsidianColors.ElectricMint,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        IconButton(
                            onClick = { selectionMode = true },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = "Select history items",
                                tint = ObsidianColors.OffWhite,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { showClearDialog = true },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Clear history",
                            tint = ObsidianColors.CoralRed,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Compact Search Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clip(BrowserFieldShape)
                .background(ObsidianColors.Background, BrowserFieldShape)
                .border(1.dp, ObsidianColors.HairlineBorder, BrowserFieldShape)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = ObsidianColors.MutedText,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (searchQuery.isEmpty()) {
                    Text(
                        text = if (showingBookmarks) "Search bookmarks..." else "Search history...",
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText)
                    )
                }
                BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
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

        if (showingBookmarks) {
            if (filteredBookmarks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank()) "NO MATCHING BOOKMARKS" else "NO BOOKMARKS YET",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 14.dp)
                ) {
                    items(filteredBookmarks, key = { it.id }) { bm ->
                        val host = remember(bm.url) { BrowserFaviconCache.hostForUrl(bm.url).orEmpty() }
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                if (value == SwipeToDismissBoxValue.EndToStart) {
                                    onDeleteBookmark(bm.id)
                                    true
                                } else {
                                    false
                                }
                            }
                        )
                        SwipeToDismissBox(
                            state = dismissState,
                            enableDismissFromStartToEnd = false,
                            enableDismissFromEndToStart = true,
                            backgroundContent = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(ObsidianColors.CoralRed.copy(alpha = 0.18f))
                                        .padding(end = 18.dp),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove bookmark",
                                        tint = ObsidianColors.CoralRed,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ObsidianColors.ElevatedCard)
                                    .clickable { onNavigate(bm.url) }
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                WebsiteFavicon(
                                    url = bm.url,
                                    fallbackTint = ObsidianColors.NeoGold,
                                    size = 20.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bm.title,
                                        style = NeoPopTypography.TitleMedium.copy(fontSize = 13.5.sp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = host.ifBlank { bm.url },
                                        style = NeoPopTypography.MetricSmall.copy(
                                            fontSize = 11.sp,
                                            color = ObsidianColors.MutedText
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                IconButton(
                                    onClick = { onDeleteBookmark(bm.id) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove bookmark",
                                        tint = ObsidianColors.MutedText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else if (filteredGroups.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (searchQuery.isNotBlank()) "NO MATCHING HISTORY" else "NO BROWSING HISTORY YET",
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(bottom = 14.dp)
            ) {
                filteredGroups.forEachIndexed { groupIdx, group ->
                    if (groupIdx > 0) {
                        item(key = "div_${group.label}") {
                            HorizontalDivider(
                                color = ObsidianColors.HairlineBorder,
                                thickness = 1.dp,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )
                        }
                    }
                    item(key = "hdr_${group.label}") {
                        Text(
                            text = "${group.label} (${group.entries.size})",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 10.sp,
                                color = ObsidianColors.ElectricMint
                            ),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                    items(group.entries, key = { it.id }) { entry ->
                        val checked = entry.id in selectedIds
                        val host = remember(entry.url) {
                            BrowserFaviconCache.hostForUrl(entry.url).orEmpty()
                        }
                        val rowContent: @Composable () -> Unit = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (checked) ObsidianColors.ElectricMint.copy(alpha = 0.12f)
                                        else ObsidianColors.ElevatedCard
                                    )
                                    .clickable {
                                        if (selectionMode) {
                                            selectedIds = if (checked) selectedIds - entry.id else selectedIds + entry.id
                                        } else {
                                            onNavigate(entry.url)
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (selectionMode) {
                                    Icon(
                                        imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (checked) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                                        modifier = Modifier.size(20.dp)
                                    )
                                } else {
                                    WebsiteFavicon(
                                        url = entry.url,
                                        fallbackTint = ObsidianColors.CellularCyan,
                                        size = 20.dp
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.title,
                                        style = NeoPopTypography.TitleMedium.copy(fontSize = 13.5.sp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (host.isNotBlank()) "$host • ${timeFmt.format(Date(entry.visitedAt))}" else entry.url,
                                        style = NeoPopTypography.MetricSmall.copy(
                                            fontSize = 11.sp,
                                            color = ObsidianColors.MutedText
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (!selectionMode) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    IconButton(
                                        onClick = { onDeleteSingle(entry.id) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove history entry",
                                            tint = ObsidianColors.MutedText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (selectionMode) {
                            rowContent()
                        } else {
                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    if (value == SwipeToDismissBoxValue.EndToStart) {
                                        onDeleteSingle(entry.id)
                                        true
                                    } else {
                                        false
                                    }
                                }
                            )
                            SwipeToDismissBox(
                                state = dismissState,
                                enableDismissFromStartToEnd = false,
                                enableDismissFromEndToStart = true,
                                backgroundContent = {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(ObsidianColors.CoralRed.copy(alpha = 0.18f))
                                            .padding(end = 18.dp),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove",
                                            tint = ObsidianColors.CoralRed,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            ) {
                                rowContent()
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        var clearSiteData by remember { mutableStateOf(false) }
        androidx.compose.ui.window.Dialog(onDismissRequest = { showClearDialog = false }) {
            val dialogShape = RoundedCornerShape(12.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(dialogShape)
                    .background(ObsidianColors.ElevatedCard, dialogShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = null,
                        tint = ObsidianColors.CoralRed,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "CLEAR BROWSING DATA",
                        style = NeoPopTypography.TitleMedium.copy(color = ObsidianColors.PureWhite)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(BrowserFieldShape)
                        .background(ObsidianColors.SubtleSurface, BrowserFieldShape)
                        .clickable { clearSiteData = !clearSiteData }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = clearSiteData,
                        onCheckedChange = { clearSiteData = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = ObsidianColors.ElectricMint,
                            uncheckedColor = ObsidianColors.MutedText,
                            checkmarkColor = ObsidianColors.Background
                        )
                    )
                    Text(
                        text = "Also clear cookies & site storage",
                        style = NeoPopTypography.BodyMedium.copy(fontSize = 12.sp, color = ObsidianColors.OffWhite)
                    )
                }

                val now = System.currentTimeMillis()
                val calToday = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis

                listOf(
                    "LAST HOUR" to (now - 3_600_000L),
                    "TODAY" to calToday,
                    "ALL TIME" to 0L
                ).forEach { (label, cutoff) ->
                    NeoPopButton(
                        onClick = {
                            onClearRange(cutoff, clearSiteData)
                            showClearDialog = false
                        },
                        faceColor = if (cutoff == 0L) ObsidianColors.CoralRed else ObsidianColors.SubtleSurface,
                        edgeColor = ObsidianColors.HairlineBorder,
                        bottomEdgeColor = ObsidianColors.Background,
                        height = 40.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = label,
                            style = NeoPopTypography.LabelUppercase.copy(
                                color = if (cutoff == 0L) ObsidianColors.PureWhite else ObsidianColors.OffWhite
                            )
                        )
                    }
                }

                Text(
                    text = "CANCEL",
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showClearDialog = false }
                        .padding(vertical = 6.dp)
                )
            }
        }
    }
}
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun VelocityHomeLanding(
    isIncognito: Boolean,
    shortcuts: List<BrowserShortcut>,
    onShortcutClick: (String) -> Unit,
    onDeleteShortcut: (String) -> Unit,
    onAddShortcutClick: () -> Unit,
    onExitBrowser: (() -> Unit)? = null
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    var isEditingShortcuts by remember { mutableStateOf(false) }
    val incognitoAccent = Color(0xFFC084FC)

    val topSpacer by animateDpAsState(
        targetValue = if (imeVisible) 48.dp else 110.dp,
        label = "landing_ime_shift"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .clickable(
                enabled = isEditingShortcuts,
                indication = null,
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            ) { isEditingShortcuts = false }
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            Spacer(modifier = Modifier.height(topSpacer))

            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = "VELOCITY",
                    style = NeoPopTypography.HeadlineLarge.copy(
                        color = ObsidianColors.PureWhite
                    )
                )
                if (isIncognito) {
                    Spacer(modifier = Modifier.width(3.dp))
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = "Private Mode",
                        tint = incognitoAccent,
                        modifier = Modifier
                            .offset(y = (-2).dp)
                            .size(16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val tileShape = RoundedCornerShape(14.dp)
                shortcuts.forEach { shortcut ->
                    Box(
                        modifier = Modifier.width(64.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .combinedClickable(
                                    onClick = {
                                        if (isEditingShortcuts) {
                                            isEditingShortcuts = false
                                        } else {
                                            onShortcutClick(shortcut.url)
                                        }
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        isEditingShortcuts = !isEditingShortcuts
                                    }
                                )
                                .padding(vertical = 4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(tileShape)
                                    .background(ObsidianColors.ElevatedCard, tileShape)
                                    .border(1.dp, ObsidianColors.HairlineBorder, tileShape),
                                contentAlignment = Alignment.Center
                            ) {
                                WebsiteFavicon(
                                    url = shortcut.url,
                                    fallbackTint = if (isIncognito) incognitoAccent else ObsidianColors.ElectricMint,
                                    size = 26.dp
                                )
                            }
                            Text(
                                text = shortcut.title,
                                style = NeoPopTypography.MetricSmall.copy(
                                    fontSize = 10.sp,
                                    color = ObsidianColors.OffWhite
                                ),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (isEditingShortcuts) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = (-2).dp, y = (-2).dp)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(ObsidianColors.CoralRed, CircleShape)
                                    .border(1.dp, ObsidianColors.Background, CircleShape)
                                    .clickable { onDeleteShortcut(shortcut.id) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Remove,
                                    contentDescription = "Remove shortcut",
                                    tint = ObsidianColors.PureWhite,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .width(64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            if (isEditingShortcuts) {
                                isEditingShortcuts = false
                            } else {
                                onAddShortcutClick()
                            }
                        }
                        .padding(vertical = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(tileShape)
                            .background(ObsidianColors.ElevatedCard, tileShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, tileShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isEditingShortcuts) Icons.Default.Check else Icons.Default.Add,
                            contentDescription = if (isEditingShortcuts) "Done editing shortcuts" else "Add shortcut",
                            tint = if (isIncognito) incognitoAccent else ObsidianColors.ElectricMint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Text(
                        text = if (isEditingShortcuts) "Done" else "Add",
                        style = NeoPopTypography.MetricSmall.copy(
                            fontSize = 10.sp,
                            color = ObsidianColors.MutedText
                        ),
                        textAlign = TextAlign.Center,
                        maxLines = 1
                    )
                }
            }
        }

        if (onExitBrowser != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .zIndex(2f)
                    .padding(12.dp)
                    .clip(BrowserPillShape)
                    .background(ObsidianColors.ElevatedCard, BrowserPillShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, BrowserPillShape)
                    .clickable(onClick = onExitBrowser)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Downloads",
                    tint = ObsidianColors.ElectricMint,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "DOWNLOADS",
                    style = NeoPopTypography.LabelUppercase.copy(
                        color = ObsidianColors.OffWhite
                    )
                )
            }
        }
    }
}

@Composable
private fun AddShortcutDialog(
    onDismiss: () -> Unit,
    onConfirm: (title: String, url: String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(BrowserSurfaceShape)
                .background(ObsidianColors.ElevatedCard, BrowserSurfaceShape)
                .border(1.dp, ObsidianColors.HairlineBorder, BrowserSurfaceShape)
                .padding(18.dp)
        ) {
            Text(
                text = "ADD SHORTCUT",
                style = NeoPopTypography.LabelUppercase.copy(
                    color = ObsidianColors.ElectricMint
                )
            )
            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "TITLE",
                style = NeoPopTypography.LabelUppercase.copy(
                    color = ObsidianColors.MutedText
                )
            )
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(BrowserFieldShape)
                    .background(ObsidianColors.Background, BrowserFieldShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, BrowserFieldShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (title.isEmpty()) {
                    Text(
                        text = "e.g. GitHub",
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText)
                    )
                }
                BasicTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                    cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "URL",
                style = NeoPopTypography.LabelUppercase.copy(
                    color = ObsidianColors.MutedText
                )
            )
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(BrowserFieldShape)
                    .background(ObsidianColors.Background, BrowserFieldShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, BrowserFieldShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (url.isEmpty()) {
                    Text(
                        text = "https://github.com",
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText)
                    )
                }
                BasicTextField(
                    value = url,
                    onValueChange = { url = it },
                    singleLine = true,
                    textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                    cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NeoPopButton(
                    onClick = onDismiss,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 42.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = ObsidianColors.OffWhite
                        )
                    )
                }
                NeoPopButton(
                    onClick = { onConfirm(title, url) },
                    enabled = url.isNotBlank(),
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 42.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "ADD",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = ObsidianColors.Background
                        )
                    )
                }
            }
        }
    }
}

@Volatile
private var serviceWorkerFilterInstalled = false

private fun installServiceWorkerFilter(uBlockRepo: UBlockFilterRepository) {
    if (serviceWorkerFilterInstalled) return
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) ||
        !WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)
    ) {
        return
    }
    serviceWorkerFilterInstalled = true
    runCatching {
        val controller = ServiceWorkerControllerCompat.getInstance()
        controller.setServiceWorkerClient(object : ServiceWorkerClientCompat() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                val reqUrl = request.url?.toString() ?: return null
                val adultOn = uBlockRepo.latestAdultBlockEnabled
                if (adultOn) {
                    uBlockRepo.ensureAdultLoadedBlocking()
                } else {
                    uBlockRepo.ensureInitializedBlocking()
                }
                val inferred = UBlockFilterRepository.inferResourceType(request, reqUrl)
                val decision = uBlockRepo.engine.evaluateRequest(
                    requestUrl = reqUrl,
                    pageUrl = request.requestHeaders?.get("Referer"),
                    resourceType = inferred.type,
                    adBlockEnabled = uBlockRepo.latestAdBlockEnabled,
                    adultBlockEnabled = adultOn,
                    isAmbiguousSubresource = inferred.isAmbiguousSubresource
                )
                if (decision.kind == FilterDecisionKind.BLOCK_ADULT) {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                if (decision.kind == FilterDecisionKind.BLOCK_AD) {
                    val redirect = decision.redirectKind
                    val reqOrigin = request.requestHeaders?.entries
                        ?.firstOrNull { it.key.equals("Origin", ignoreCase = true) }?.value
                    val statusCode = if (redirect == FilterRedirectKind.NONE) 403 else 200
                    val reasonPhrase = if (redirect == FilterRedirectKind.NONE) "Blocked" else "OK"
                    return WebResourceResponse(
                        redirect.mimeType,
                        "utf-8",
                        statusCode,
                        reasonPhrase,
                        buildBlockedCorsHeaders(reqOrigin),
                        ByteArrayInputStream(redirect.bodyBytes)
                    )
                }
                return null
            }
        })
    }
}

private fun buildBlockedCorsHeaders(origin: String?): Map<String, String> {
    val cleanOrigin = origin?.takeIf { it.isNotBlank() && it != "null" }
    return if (cleanOrigin != null) {
        mapOf(
            "Access-Control-Allow-Origin" to cleanOrigin,
            "Access-Control-Allow-Credentials" to "true",
            "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
            "Access-Control-Allow-Headers" to "*",
            "Cache-Control" to "no-store"
        )
    } else {
        mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
            "Access-Control-Allow-Headers" to "*",
            "Cache-Control" to "no-store"
        )
    }
}

    private fun injectUBlockCosmeticAndScripts(
    view: WebView?,
    pageUrl: String?,
    uBlockRepo: UBlockFilterRepository
) {
    if (view == null) return
    view.evaluateJavascript(AD_SKIPPER_JS, null)
    val bridge = UBlockJsBridge(uBlockRepo)
    val jsonCfg = JSONObject.quote(bridge.getDocumentStartConfig(pageUrl ?: view.url))
    val fallbackJs = """
        (function() {
            if (typeof window.__velocityRunUbo === 'function') {
                window.__velocityRunUbo($jsonCfg);
            }
        })();
    """.trimIndent()
    view.evaluateJavascript(UBlockScriptletRuntime.DOCUMENT_START_JS + "\n" + fallbackJs, null)
}

@SuppressLint("SetJavaScriptEnabled")
private fun createTabWebView(
    context: Context,
    tabId: String,
    mediaHost: BrowserMediaSessionHost,
    mainHandler: Handler,
    uBlockRepo: UBlockFilterRepository,
    getLivePageUrl: () -> String?,
    isAdBlockEnabled: () -> Boolean,
    isAdultBlockEnabled: () -> Boolean,
    isMediaSnifferEnabled: () -> Boolean,
    isDesktopMode: () -> Boolean,
    isIncognito: () -> Boolean,
    isForceDarkWeb: () -> Boolean,
    getLastStablePageUrl: () -> String?,
    onProgress: (Int) -> Unit,
    onTitle: (String) -> Unit,
    onPageStarted: (String) -> Unit,
    onPageFinished: (WebView?, String?) -> Unit,
    onHistoryUpdated: (WebView?, String?) -> Unit,
    onDrmDetected: (String) -> Unit,
    onMediaCandidate: (url: String, mimeType: String?, title: String?, reqReferer: String?) -> Unit,
    onWatchMedia: (watchUrl: String, title: String?) -> Unit = { _, _ -> },
    onCaptureDownload: (BrowserDownloadCapture) -> Unit,
    onShowCustomVideoView: (View, WebChromeClient.CustomViewCallback) -> Unit = { _, _ -> },
    onHideCustomVideoView: () -> Unit = {},
    onRenderProcessCrashed: (WebView) -> Unit = {},
    onCredentialsSubmitted: (pageUrl: String, username: String, password: String) -> Unit = { _, _, _ -> },
    onCredentialsDraft: (pageUrl: String, username: String, password: String) -> Unit = { _, _, _ -> },
    onUsernameDraft: (pageUrl: String, username: String) -> Unit = { _, _ -> },
    onLoginFormDetected: (pageUrl: String) -> Unit = {}
): BackgroundMediaWebView {
    val uBlockEngine = uBlockRepo.engine
    val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    if (isDebuggable) {
        runCatching { WebView.setWebContentsDebuggingEnabled(true) }
    }
    return BackgroundMediaWebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        val incognitoActive = isIncognito()
        if (incognitoActive && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching {
                WebViewCompat.setProfile(this, INCOGNITO_PROFILE_NAME)
            }
        }
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = !incognitoActive
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.saveFormData = !incognitoActive
        if (incognitoActive) {
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
        }
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.userAgentString = if (isDesktopMode()) CHROME_DESKTOP_UA else CHROME_MOBILE_UA
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        setInitialScale(0)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.javaScriptCanOpenWindowsAutomatically = !isAdBlockEnabled()
        applyWebForceDark(this, isForceDarkWeb())
        val profileCookieManager = activeCookieManagerFor(incognitoActive)
        profileCookieManager.setAcceptCookie(true)
        profileCookieManager.setAcceptThirdPartyCookies(this, true)
        addJavascriptInterface(
            BrowserMediaSessionHost.JsBridge(tabId, mediaHost),
            "VelocityMediaBridge"
        )
        addJavascriptInterface(
            MediaSnifferJsBridge(
                tabId = tabId,
                mainHandler = mainHandler,
                onDrm = { _, reason -> onDrmDetected(reason) },
                onCandidate = { _, url, mime, title -> onMediaCandidate(url, mime, title, null) },
                onWatchMedia = { _, watchUrl, title -> onWatchMedia(watchUrl, title) }
            ),
            "VelocityMediaSnifferBridge"
        )
        addJavascriptInterface(
            UBlockJsBridge(uBlockRepo) { detectedUrl ->
                mainHandler.post {
                    if (isAdultBlockEnabled() && blockedAdultTargetUrl != detectedUrl) {
                        showAdultBlockedPage(this@apply, detectedUrl)
                    }
                }
            },
            "VelocityUBlockBridge"
        )
        addJavascriptInterface(
            VelocityPasswordJsBridge(
                isDebuggable = isDebuggable,
                handleCredentialsSubmitted = { pageUrl, username, password ->
                    mainHandler.post {
                        if (!isIncognito()) {
                            onCredentialsSubmitted(pageUrl, username, password)
                        }
                    }
                },
                handleCredentialsDraft = { pageUrl, username, password ->
                    mainHandler.post {
                        if (!isIncognito()) {
                            onCredentialsDraft(pageUrl, username, password)
                        }
                    }
                },
                handleUsernameDraft = { pageUrl, username ->
                    mainHandler.post {
                        if (!isIncognito()) {
                            onUsernameDraft(pageUrl, username)
                        }
                    }
                },
                handleLoginFormDetected = { pageUrl, _, _ ->
                    mainHandler.post {
                        if (!isIncognito()) {
                            onLoginFormDetected(pageUrl)
                        }
                    }
                }
            ),
            "VelocityPasswordBridge"
        )
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    this,
                    UBlockScriptletRuntime.DOCUMENT_START_JS,
                    setOf("*")
                )
            }
            if (!incognitoActive) {
                runCatching {
                    WebViewCompat.addDocumentStartJavaScript(
                        this,
                        PASSWORD_BRIDGE_JS,
                        setOf("*")
                    )
                }
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onProgress(newProgress)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    onTitle(title)
                }
            }

            override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                if (!isIncognito() && icon != null) {
                    val pageUrl = view?.url
                    val appCtx = view?.context ?: context
                    BrowserFaviconCache.saveWebViewBitmap(appCtx, pageUrl, icon)
                }
            }

            override fun getDefaultVideoPoster(): Bitmap {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view != null && callback != null) {
                    onShowCustomVideoView(view, callback)
                } else {
                    super.onShowCustomView(view, callback)
                }
            }

            override fun onHideCustomView() {
                onHideCustomVideoView()
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val protectedMedia = request.resources
                    .filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                    .toTypedArray()
                if (protectedMedia.isNotEmpty()) {
                    onDrmDetected("protected_media_permission")
                    request.grant(protectedMedia)
                } else {
                    request.deny()
                }
            }
        }

        webViewClient = object : WebViewClient() {
            private var lastInjectedUrl: String? = null

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                if (view != null) {
                    onRenderProcessCrashed(view)
                }
                return true
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val targetUrl = request?.url?.toString()?.trim() ?: return false
                if (targetUrl.startsWith(BLOCKED_PAGE_BASE_URL) || targetUrl.startsWith("data:")) {
                    return false
                }
                val adultOn = isAdultBlockEnabled()
                if (request.isForMainFrame && adultOn && uBlockEngine.isAdultUrl(targetUrl)) {
                    if ((view as? BackgroundMediaWebView)?.blockedAdultTargetUrl != targetUrl) {
                        showAdultBlockedPage(view, targetUrl)
                    }
                    return true
                }
                if (request.isForMainFrame && isAdBlockEnabled()) {
                    val currentPageUrl = view?.url ?: getLastStablePageUrl()
                    if (uBlockEngine.shouldBlockPopupNavigation(targetUrl, currentPageUrl)) {
                        return true
                    }
                }
                val resolvedMagnetOrTorrent = resolveMagnetOrTorrentUrl(targetUrl)
                if (resolvedMagnetOrTorrent != null) {
                    val cookies = activeCookieManagerFor(isIncognito()).getCookie(resolvedMagnetOrTorrent)
                    val ua = view?.settings?.userAgentString
                    val referer = view?.url ?: getLastStablePageUrl()
                    val guessedName = extractMagnetOrTorrentName(resolvedMagnetOrTorrent)
                    onCaptureDownload(
                        BrowserDownloadCapture(
                            url = resolvedMagnetOrTorrent,
                            fileName = guessedName,
                            cookies = cookies,
                            userAgent = ua,
                            referer = referer
                        )
                    )
                    return true
                }
                if (ExternalUrlHandler.handle(context, view, targetUrl)) {
                    return true
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) {
                    if (url.startsWith(BLOCKED_PAGE_BASE_URL) || url.startsWith("data:")) {
                        onProgress(100)
                        return
                    }
                    if (isAdultBlockEnabled()) {
                        if (uBlockEngine.isAdultUrl(url)) {
                            if ((view as? BackgroundMediaWebView)?.blockedAdultTargetUrl != url) {
                                showAdultBlockedPage(view, url)
                            } else {
                                view?.stopLoading()
                            }
                            return
                        }
                    }
                    (view as? BackgroundMediaWebView)?.blockedAdultTargetUrl = null
                    lastInjectedUrl = url
                    onPageStarted(url)
                }
                val desktop = isDesktopMode()
                view?.evaluateJavascript(buildChromeUaShimJs(desktop), null)
                view?.evaluateJavascript(buildViewportMetaJs(desktop), null)
                view?.evaluateJavascript(MEDIA_BRIDGE_JS, null)
                if (isMediaSnifferEnabled()) {
                    view?.evaluateJavascript(MEDIA_SNIFFER_JS, null)
                }
                if (isAdBlockEnabled() || isAdultBlockEnabled()) {
                    injectUBlockCosmeticAndScripts(view, url, uBlockRepo)
                }
                if (!isIncognito() && !url.isNullOrBlank() && url != HOME_URL && url != "about:blank") {
                    view?.evaluateJavascript(PASSWORD_BRIDGE_JS, null)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                onPageFinished(view, url)
            }

            override fun doUpdateVisitedHistory(
                view: WebView?,
                url: String?,
                isReload: Boolean
            ) {
                if (!url.isNullOrBlank() && (url.startsWith(BLOCKED_PAGE_BASE_URL) || url.startsWith("data:"))) {
                    return
                }
                onHistoryUpdated(view, url)
                if (url != null && url == lastInjectedUrl) return
                lastInjectedUrl = url
                val desktop = isDesktopMode()
                view?.evaluateJavascript(buildChromeUaShimJs(desktop), null)
                view?.evaluateJavascript(buildViewportMetaJs(desktop), null)
                view?.evaluateJavascript(MEDIA_BRIDGE_JS, null)
                if (isMediaSnifferEnabled()) {
                    view?.evaluateJavascript(MEDIA_SNIFFER_JS, null)
                }
                if (isAdBlockEnabled() || isAdultBlockEnabled()) {
                    injectUBlockCosmeticAndScripts(view, url, uBlockRepo)
                }
                if (!isIncognito() && !url.isNullOrBlank() && url != HOME_URL && url != "about:blank") {
                    view?.evaluateJavascript(PASSWORD_BRIDGE_JS, null)
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString() ?: return null
                val lowerFull = reqUrl.lowercase()

                val adultOn = isAdultBlockEnabled()
                if (adultOn) {
                    uBlockRepo.ensureAdultLoadedBlocking()
                } else {
                    uBlockRepo.ensureInitializedBlocking()
                }
                val pageUrl = getLivePageUrl() ?: request.requestHeaders?.get("Referer")
                val inferred = UBlockFilterRepository.inferResourceType(request, reqUrl)
                val filterDecision = uBlockEngine.evaluateRequest(
                    requestUrl = reqUrl,
                    pageUrl = pageUrl,
                    resourceType = inferred.type,
                    adBlockEnabled = isAdBlockEnabled(),
                    adultBlockEnabled = adultOn,
                    isAmbiguousSubresource = inferred.isAmbiguousSubresource
                )
                if (filterDecision.kind == FilterDecisionKind.BLOCK_ADULT) {
                    return if (request.isForMainFrame) {
                        WebResourceResponse(
                            "text/html",
                            "utf-8",
                            403,
                            "Blocked",
                            mapOf("Cache-Control" to "no-store"),
                            ByteArrayInputStream(UBlockFilterRepository.buildAdultBlockedHtml(reqUrl).toByteArray())
                        )
                    } else {
                        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                }
                if (filterDecision.kind == FilterDecisionKind.BLOCK_AD) {
                    val redirect = filterDecision.redirectKind
                    val reqOrigin = request.requestHeaders?.entries
                        ?.firstOrNull { it.key.equals("Origin", ignoreCase = true) }?.value
                    val statusCode = if (redirect == FilterRedirectKind.NONE) 403 else 200
                    val reasonPhrase = if (redirect == FilterRedirectKind.NONE) "Blocked" else "OK"
                    return WebResourceResponse(
                        redirect.mimeType,
                        "utf-8",
                        statusCode,
                        reasonPhrase,
                        buildBlockedCorsHeaders(reqOrigin),
                        ByteArrayInputStream(redirect.bodyBytes)
                    )
                }

                if (isMediaSnifferEnabled()) {
                    val isClientBlobOrData = lowerFull.startsWith("blob:") || lowerFull.startsWith("data:")
                    if (!isClientBlobOrData && MediaSniffer.isDrmUrl(reqUrl)) {
                        mainHandler.post { onDrmDetected("drm_request") }
                    } else if (!isClientBlobOrData) {
                        val reqHeaders = request.requestHeaders ?: emptyMap()
                        val secFetchDest = reqHeaders.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }?.value?.lowercase()
                        val accept = reqHeaders.entries.firstOrNull { it.key.equals("Accept", ignoreCase = true) }?.value?.lowercase().orEmpty()
                        val reqReferer = reqHeaders.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value?.takeIf { it.isNotBlank() }
                        val hasRange = reqHeaders.keys.any { it.equals("Range", ignoreCase = true) }
                        val cleanPath = lowerFull.substringBefore("?").substringBefore("#")
                        val isLikelyStaticAsset = cleanPath.endsWith(".js") ||
                            cleanPath.endsWith(".mjs") ||
                            cleanPath.endsWith(".css") ||
                            cleanPath.endsWith(".png") ||
                            cleanPath.endsWith(".jpg") ||
                            cleanPath.endsWith(".jpeg") ||
                            cleanPath.endsWith(".gif") ||
                            cleanPath.endsWith(".webp") ||
                            cleanPath.endsWith(".svg") ||
                            cleanPath.endsWith(".ico") ||
                            cleanPath.endsWith(".woff") ||
                            cleanPath.endsWith(".woff2") ||
                            cleanPath.endsWith(".ttf") ||
                            cleanPath.endsWith(".otf") ||
                            cleanPath.endsWith(".ts") ||
                            cleanPath.endsWith(".m4s") ||
                            cleanPath.endsWith(".vtt") ||
                            cleanPath.endsWith(".srt") ||
                            cleanPath.endsWith(".json") ||
                            cleanPath.endsWith(".xml") ||
                            cleanPath.endsWith(".wasm") ||
                            cleanPath.endsWith(".map")
                        val mimeHint = when {
                            secFetchDest == "video" || accept.contains("video/") -> "video/mp4"
                            secFetchDest == "audio" || accept.contains("audio/") -> "audio/mpeg"
                            hasRange && !isLikelyStaticAsset -> "video/mp4"
                            else -> null
                        }
                        if (mimeHint != null ||
                            (!isLikelyStaticAsset && MediaSniffer.classifyCandidate(reqUrl, null, pageUrl, false, null) != null)
                        ) {
                            onMediaCandidate(reqUrl, mimeHint, null, reqReferer)
                        }
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }
        }

        setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val lowerUrl = url.trim().lowercase(Locale.US)
            if (lowerUrl.startsWith("blob:") || lowerUrl.startsWith("data:")) {
                return@setDownloadListener
            }
            if (MediaSniffer.isDrmUrl(url)) {
                onDrmDetected("drm_download_listener")
                return@setDownloadListener
            }
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val cookies = activeCookieManagerFor(isIncognito()).getCookie(url)
            val referer = this.url?.takeIf { it != url } ?: getLastStablePageUrl() ?: this.url
            onCaptureDownload(
                BrowserDownloadCapture(
                    url = url,
                    fileName = fileName,
                    cookies = cookies,
                    userAgent = userAgent,
                    referer = referer
                )
            )
        }
    }
}

private fun destroyTabWebView(wv: BackgroundMediaWebView, isIncognito: Boolean) {
    wv.keepAliveInBackground = false
    runCatching { wv.stopLoading() }
    runCatching { wv.onPause() }
    runCatching { wv.removeJavascriptInterface("VelocityMediaBridge") }
    runCatching { wv.removeJavascriptInterface("VelocityMediaSnifferBridge") }
    runCatching { wv.removeJavascriptInterface("VelocityPasswordBridge") }
    (wv.parent as? ViewGroup)?.removeView(wv)
    if (isIncognito) {
        runCatching { wv.clearHistory() }
        runCatching { wv.clearCache(true) }
        runCatching { wv.clearFormData() }
    }
    runCatching { wv.destroy() }
}

private fun resolveMagnetOrTorrentUrl(rawUrl: String): String? {
    val trimmed = rawUrl.trim()
    if (trimmed.startsWith("magnet:", ignoreCase = true)) {
        return trimmed
    }
    val cleanPath = trimmed.lowercase().substringBefore("?").substringBefore("#")
    if (cleanPath.endsWith(".torrent")) {
        return trimmed
    }
    if (trimmed.startsWith("intent://", ignoreCase = true)) {
        val parsed = runCatching { Intent.parseUri(trimmed, Intent.URI_INTENT_SCHEME) }.getOrNull()
        val data = parsed?.dataString?.trim()
        if (!data.isNullOrBlank() && data.startsWith("magnet:", ignoreCase = true)) {
            return data
        }
        val fallback = parsed?.getStringExtra("browser_fallback_url")?.trim()
        if (!fallback.isNullOrBlank() && fallback.startsWith("magnet:", ignoreCase = true)) {
            return fallback
        }
    }
    return null
}

internal fun extractMagnetOrTorrentName(url: String): String? {
    if (url.startsWith("magnet:", ignoreCase = true)) {
        val match = Regex("""(?:[?&])dn=([^&]+)""", RegexOption.IGNORE_CASE).find(url)
        val encoded = match?.groupValues?.getOrNull(1) ?: return null
        val decoded = runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }
            .getOrDefault(encoded)
        return decoded
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
            .trim()
            .takeIf { it.isNotBlank() && it != "." && it != ".." }
    }
    return URLUtil.guessFileName(url, null, "application/x-bittorrent")
}

internal fun buildAddressSuggestions(
    query: String,
    history: List<BrowserHistoryEntry>,
    shortcuts: List<BrowserShortcut>
): List<AutocompleteItem> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()

    val seenUrls = LinkedHashSet<String>()
    val results = mutableListOf<AutocompleteItem>()

    for (shortcut in shortcuts) {
        if (results.size >= 5) break
        if ((shortcut.title.contains(q, ignoreCase = true) || shortcut.url.contains(q, ignoreCase = true)) &&
            seenUrls.add(shortcut.url)
        ) {
            results.add(AutocompleteItem(title = shortcut.title, url = shortcut.url, isHistory = true))
        }
    }

    for (entry in history) {
        if (results.size >= 5) break
        if ((entry.title.contains(q, ignoreCase = true) || entry.url.contains(q, ignoreCase = true)) &&
            seenUrls.add(entry.url)
        ) {
            results.add(AutocompleteItem(title = entry.title, url = entry.url, isHistory = true))
        }
    }

    if (!q.contains(" ") && results.size < 5) {
        val cleanPrefix = q.lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
        if (cleanPrefix.isNotEmpty()) {
            val hostCandidates = LinkedHashSet<String>()
            history.forEach { entry ->
                try {
                    val host = URI(entry.url).host?.lowercase()?.removePrefix("www.")
                    if (!host.isNullOrBlank()) hostCandidates.add(host)
                } catch (_: Exception) {
                }
            }
            hostCandidates.addAll(COMMON_DOMAINS)

            for (domain in hostCandidates) {
                if (results.size >= 5) break
                if (domain.startsWith(cleanPrefix)) {
                    val fullUrl = "https://$domain"
                    if (seenUrls.add(fullUrl)) {
                        results.add(AutocompleteItem(title = domain, url = fullUrl, isHistory = false))
                    }
                }
            }
        }
    }

    return results
}

private suspend fun fetchGoogleSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
    var conn: HttpURLConnection? = null
    try {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val endpoint = URL("https://suggestqueries.google.com/complete/search?client=firefox&q=$encoded")
        conn = (endpoint.openConnection() as HttpURLConnection).apply {
            connectTimeout = 2000
            readTimeout = 2000
            requestMethod = "GET"
        }
        if (conn.responseCode != HttpURLConnection.HTTP_OK) return@withContext emptyList()
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val root = JSONArray(body)
        val arr = root.optJSONArray(1) ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length().coerceAtMost(5)) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) add(item)
            }
        }
    } catch (_: Exception) {
        emptyList()
    } finally {
        conn?.disconnect()
    }
}

private fun displayUrlForInput(url: String): String {
    return if (url == HOME_URL) "" else url
}

internal fun isSocialOrMediaSite(url: String): Boolean {
    val host = try {
        URI(url).host?.lowercase().orEmpty()
    } catch (_: Exception) {
        ""
    }
    if (host.isEmpty()) return false
    return SOCIAL_MEDIA_HOSTS.any { host == it || host.endsWith(".$it") }
}

private val EXPLICIT_BROWSER_URI_REGEX = Regex(
    """^(?:[a-zA-Z][a-zA-Z0-9+.-]*://|magnet:|mailto:|tel:|sms:|geo:|about:|data:|javascript:)""",
    RegexOption.IGNORE_CASE
)

private val LOCALHOST_OR_IPV4_PORT_REGEX = Regex(
    """^(?:localhost|127\.0\.0\.1)(?::\d{1,5})?(?:/.*)?$""",
    RegexOption.IGNORE_CASE
)

internal fun normalizeUrl(
    raw: String,
    searchQueryUrlPrefix: String = "https://www.google.com/search?q="
): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return HOME_URL
    return when {
        trimmed.equals(HOME_URL, ignoreCase = true) -> HOME_URL
        EXPLICIT_BROWSER_URI_REGEX.containsMatchIn(trimmed) -> trimmed
        LOCALHOST_OR_IPV4_PORT_REGEX.matches(trimmed) -> "http://$trimmed"
        trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
        else -> "$searchQueryUrlPrefix${URLEncoder.encode(trimmed, "UTF-8")}"
    }
}

private fun applyWebForceDark(webView: WebView, enabled: Boolean) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
        runCatching { WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, enabled) }
    } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
        runCatching {
            @Suppress("DEPRECATION")
            WebSettingsCompat.setForceDark(
                webView.settings,
                if (enabled) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
            )
        }
    }
}

private fun findBrowserActivity(context: Context): Activity? {
    var current: Context? = context
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private fun savePageAsPdf(context: Context, webView: WebView?, title: String) {
    if (webView == null) return
    val hostContext = findBrowserActivity(context) ?: context
    val printManager = hostContext.getSystemService(Context.PRINT_SERVICE) as? PrintManager
    if (printManager == null) {
        Toast.makeText(context, "Print service unavailable", Toast.LENGTH_SHORT).show()
        return
    }
    val jobName = title.trim().ifBlank { "VelocityPage" }.take(60)
    runCatching {
        val adapter = webView.createPrintDocumentAdapter(jobName)
        printManager.print(jobName, adapter, PrintAttributes.Builder().build())
    }.onFailure {
        Toast.makeText(context, "Unable to export PDF", Toast.LENGTH_SHORT).show()
    }
}

private fun sharePageLink(context: Context, url: String, title: String) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, url)
    }
    runCatching {
        context.startActivity(Intent.createChooser(shareIntent, "Share link"))
    }
}

private fun copyPageLink(context: Context, url: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("URL", url))
    Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
}

@Composable
private fun BrowserFindInPageBar(
    query: String,
    activeMatch: Int,
    totalMatches: Int,
    modifier: Modifier = Modifier,
    onQueryChange: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(BrowserFieldShape)
            .background(ObsidianColors.ElevatedCard, BrowserFieldShape)
            .border(1.dp, ObsidianColors.CellularCyan.copy(alpha = 0.65f), BrowserFieldShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = ObsidianColors.CellularCyan,
            modifier = Modifier.size(16.dp)
        )
        Box(modifier = Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = "Find in page...",
                    style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText)
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                cursorBrush = SolidColor(ObsidianColors.CellularCyan),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (query.isNotEmpty()) {
            Text(
                text = if (totalMatches > 0) "$activeMatch/$totalMatches" else "0/0",
                style = NeoPopTypography.MetricSmall.copy(
                    color = if (totalMatches > 0) ObsidianColors.ElectricMint else ObsidianColors.MutedText
                )
            )
        }
        IconButton(onClick = onPrevious, enabled = totalMatches > 0, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowUp,
                contentDescription = "Previous match",
                tint = if (totalMatches > 0) ObsidianColors.OffWhite else ObsidianColors.SubtleText,
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(onClick = onNext, enabled = totalMatches > 0, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = "Next match",
                tint = if (totalMatches > 0) ObsidianColors.OffWhite else ObsidianColors.SubtleText,
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close find in page",
                tint = ObsidianColors.OffWhite,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private suspend fun extractDomUrlsFromWebView(webView: WebView): List<String> =
    suspendCancellableCoroutine { cont ->
        webView.evaluateJavascript(DOM_GRAB_EXTRACTOR_JS) { rawJson ->
            val list = runCatching {
                val cleaned = rawJson?.trim().orEmpty()
                if (cleaned.isEmpty() || cleaned == "null") {
                    emptyList()
                } else {
                    val jsonString = if (cleaned.startsWith("\"") && cleaned.endsWith("\"")) {
                        org.json.JSONTokener(cleaned).nextValue() as? String ?: "[]"
                    } else {
                        cleaned
                    }
                    val arr = JSONArray(jsonString)
                    buildList {
                        for (i in 0 until arr.length()) {
                            arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                        }
                    }
                }
            }.getOrDefault(emptyList())
            if (cont.isActive) cont.resume(list)
        }
    }

@Composable
private fun SiteGrabberSheet(
    pageUrl: String,
    items: List<GrabbedMediaItem>,
    progress: GrabCrawlProgress,
    crawlDepth: Int,
    typeFilter: GrabberMediaType,
    sizeFilter: GrabberSizeFilter,
    folderFilter: String?,
    sortField: GrabberSortField,
    sortAscending: Boolean,
    searchQuery: String,
    selectedUrls: Set<String>,
    onDepthChange: (Int) -> Unit,
    onRescan: () -> Unit,
    onStopCrawl: () -> Unit,
    onTypeFilterChange: (GrabberMediaType) -> Unit,
    onSizeFilterChange: (GrabberSizeFilter) -> Unit,
    onFolderFilterChange: (String?) -> Unit,
    onSortChange: (GrabberSortField) -> Unit,
    onQueryChange: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onToggleFolderSelect: (List<GrabbedMediaItem>) -> Unit,
    onSelectAll: (List<GrabbedMediaItem>) -> Unit,
    onClearSelection: () -> Unit,
    onBatchDownload: (List<GrabbedMediaItem>) -> Unit,
    onClose: () -> Unit
) {
    val visibleItems = remember(
        items,
        typeFilter,
        sizeFilter,
        folderFilter,
        searchQuery,
        sortField,
        sortAscending
    ) {
        SiteGrabber.filterAndSortItems(
            items = items,
            typeFilter = typeFilter,
            sizeFilter = sizeFilter,
            folderFilter = folderFilter,
            searchQuery = searchQuery,
            sortField = sortField,
            ascending = sortAscending
        )
    }

    val folders = remember(items) {
        items.groupBy { it.folderPath }
            .entries
            .filter { it.key.isNotBlank() }
            .sortedBy { it.key.lowercase() }
    }

    val chosenItems = remember(items, selectedUrls) {
        items.filter { it.url in selectedUrls }
    }
    val chosenKnownSize = remember(chosenItems) {
        chosenItems.mapNotNull { it.sizeBytes }.sum()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianColors.Scrim)
            .clickable(onClick = onClose)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .clip(BrowserBottomSheetShape)
                .background(ObsidianColors.ElevatedCard, BrowserBottomSheetShape)
                .border(1.dp, ObsidianColors.HairlineBorder, BrowserBottomSheetShape)
                .clickable(enabled = false) {}
                .padding(16.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.TravelExplore,
                        contentDescription = null,
                        tint = ObsidianColors.CellularCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "WEBSITE GRABBER",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.CellularCyan)
                    )
                    Text(
                        text = "${visibleItems.size}/${items.size}",
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (progress.isRunning) {
                        Text(
                            text = "STOP",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.CoralRed),
                            modifier = Modifier
                                .clip(BrowserPillShape)
                                .background(ObsidianColors.SubtleSurface, BrowserPillShape)
                                .border(1.dp, ObsidianColors.CoralRed.copy(alpha = 0.7f), BrowserPillShape)
                                .clickable(onClick = onStopCrawl)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    } else {
                        Text(
                            text = "CRAWL",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint),
                            modifier = Modifier
                                .clip(BrowserPillShape)
                                .background(ObsidianColors.SubtleSurface, BrowserPillShape)
                                .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.7f), BrowserPillShape)
                                .clickable(onClick = onRescan)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close grabber",
                        tint = ObsidianColors.OffWhite,
                        modifier = Modifier
                            .size(20.dp)
                            .clip(BrowserPillShape)
                            .clickable(onClick = onClose)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Host + Crawl Depth selector + Live Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (progress.isRunning) {
                        "Crawling... ${progress.pagesScanned} pages • ${progress.itemsFound} files"
                    } else {
                        "Scanned ${progress.pagesScanned} pages • ${folders.size} folders"
                    },
                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0 to "PAGE", 1 to "1 LVL", 2 to "2 LVL").forEach { (d, label) ->
                        val active = crawlDepth == d
                        Box(
                            modifier = Modifier
                                .clip(BrowserPillShape)
                                .background(
                                    if (active) ObsidianColors.CellularCyan else ObsidianColors.SubtleSurface,
                                    BrowserPillShape
                                )
                                .border(
                                    1.dp,
                                    if (active) ObsidianColors.CellularCyan else ObsidianColors.HairlineBorder,
                                    BrowserPillShape
                                )
                                .clickable {
                                    onDepthChange(d)
                                    onRescan()
                                }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = label,
                                style = NeoPopTypography.LabelUppercase.copy(
                                    color = if (active) ObsidianColors.Background else ObsidianColors.OffWhite
                                )
                            )
                        }
                    }
                }
            }

            if (progress.isRunning) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    color = ObsidianColors.CellularCyan,
                    trackColor = ObsidianColors.SubtleSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Search input
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(BrowserFieldShape)
                    .background(ObsidianColors.Background, BrowserFieldShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, BrowserFieldShape)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = ObsidianColors.MutedText,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Filter filename or folder...",
                            style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText)
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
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
                            .size(16.dp)
                            .clickable { onQueryChange("") }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Filter by Type
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GrabberMediaType.entries.forEach { t ->
                    val selected = typeFilter == t
                    val count = if (t == GrabberMediaType.ALL) items.size else items.count { it.type == t }
                    Box(
                        modifier = Modifier
                            .clip(BrowserPillShape)
                            .background(
                                if (selected) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                                BrowserPillShape
                            )
                            .border(
                                1.dp,
                                if (selected) ObsidianColors.ElectricMint else ObsidianColors.HairlineBorder,
                                BrowserPillShape
                            )
                            .clickable { onTypeFilterChange(t) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${t.label} ($count)",
                            style = NeoPopTypography.MetricSmall.copy(
                                color = if (selected) ObsidianColors.Background else ObsidianColors.OffWhite
                            )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Filter by Size + Sort chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GrabberSizeFilter.entries.forEach { sf ->
                    val selected = sizeFilter == sf
                    Box(
                        modifier = Modifier
                            .clip(BrowserPillShape)
                            .background(
                                if (selected) ObsidianColors.NeoGold else ObsidianColors.SubtleSurface,
                                BrowserPillShape
                            )
                            .border(
                                1.dp,
                                if (selected) ObsidianColors.NeoGold else ObsidianColors.HairlineBorder,
                                BrowserPillShape
                            )
                            .clickable { onSizeFilterChange(sf) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = sf.label,
                            style = NeoPopTypography.MetricSmall.copy(
                                color = if (selected) ObsidianColors.Background else ObsidianColors.OffWhite
                            )
                        )
                    }
                }

                Text(
                    text = "|",
                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.HairlineBorder)
                )

                GrabberSortField.entries.forEach { sf ->
                    val active = sortField == sf
                    Row(
                        modifier = Modifier
                            .clip(BrowserPillShape)
                            .background(
                                if (active) ObsidianColors.CellularCyan.copy(alpha = 0.2f) else ObsidianColors.SubtleSurface,
                                BrowserPillShape
                            )
                            .border(
                                1.dp,
                                if (active) ObsidianColors.CellularCyan else ObsidianColors.HairlineBorder,
                                BrowserPillShape
                            )
                            .clickable { onSortChange(sf) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = sf.label,
                            style = NeoPopTypography.MetricSmall.copy(
                                color = if (active) ObsidianColors.CellularCyan else ObsidianColors.OffWhite
                            )
                        )
                        if (active) {
                            Icon(
                                imageVector = if (sortAscending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                                contentDescription = null,
                                tint = ObsidianColors.CellularCyan,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }

            // Discovered Folders row (filter or select whole folder for batch download)
            if (folders.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val allFolderActive = folderFilter == null
                    Box(
                        modifier = Modifier
                            .clip(BrowserPillShape)
                            .background(
                                if (allFolderActive) ObsidianColors.OffWhite else ObsidianColors.SubtleSurface,
                                BrowserPillShape
                            )
                            .border(1.dp, ObsidianColors.HairlineBorder, BrowserPillShape)
                            .clickable { onFolderFilterChange(null) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "ALL FOLDERS",
                            style = NeoPopTypography.MetricSmall.copy(
                                color = if (allFolderActive) ObsidianColors.Background else ObsidianColors.OffWhite
                            )
                        )
                    }
                    folders.forEach { (folder, folderItems) ->
                        val active = folderFilter == folder
                        val allInFolderSelected = folderItems.isNotEmpty() && folderItems.all { it.url in selectedUrls }
                        Row(
                            modifier = Modifier
                                .clip(BrowserPillShape)
                                .background(
                                    if (active) ObsidianColors.NeoGold.copy(alpha = 0.2f) else ObsidianColors.SubtleSurface,
                                    BrowserPillShape
                                )
                                .border(
                                    1.dp,
                                    if (active || allInFolderSelected) ObsidianColors.NeoGold else ObsidianColors.HairlineBorder,
                                    BrowserPillShape
                                )
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = null,
                                tint = ObsidianColors.NeoGold,
                                modifier = Modifier
                                    .size(13.dp)
                                    .clickable { onToggleFolderSelect(folderItems) }
                            )
                            Text(
                                text = "$folder (${folderItems.size})",
                                style = NeoPopTypography.MetricSmall.copy(
                                    color = if (active) ObsidianColors.NeoGold else ObsidianColors.OffWhite
                                ),
                                modifier = Modifier.clickable {
                                    onFolderFilterChange(if (active) null else folder)
                                }
                            )
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Toggle folder selection",
                                tint = if (allInFolderSelected) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                                modifier = Modifier
                                    .size(13.dp)
                                    .clickable { onToggleFolderSelect(folderItems) }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Quick Selection Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "SELECT VISIBLE (${visibleItems.size})",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint),
                        modifier = Modifier
                            .clip(BrowserPillShape)
                            .background(ObsidianColors.SubtleSurface, BrowserPillShape)
                            .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.5f), BrowserPillShape)
                            .clickable(enabled = visibleItems.isNotEmpty()) { onSelectAll(visibleItems) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    if (selectedUrls.isNotEmpty()) {
                        Text(
                            text = "CLEAR (${selectedUrls.size})",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.CoralRed),
                            modifier = Modifier
                                .clip(BrowserPillShape)
                                .background(ObsidianColors.SubtleSurface, BrowserPillShape)
                                .border(1.dp, ObsidianColors.HairlineBorder, BrowserPillShape)
                                .clickable(onClick = onClearSelection)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                if (chosenKnownSize > 0L) {
                    Text(
                        text = Formatters.formatBytes(chosenKnownSize),
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.ElectricMint)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Grabbed Items List
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (visibleItems.isEmpty() && !progress.isRunning) {
                    item(key = "__grab_empty__") {
                        Text(
                            text = "No matching non-DRM media found on $pageUrl",
                            style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText),
                            modifier = Modifier.padding(vertical = 20.dp)
                        )
                    }
                }

                items(visibleItems, key = { it.url }) { item ->
                    val checked = item.url in selectedUrls
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(BrowserSurfaceShape)
                            .background(
                                if (checked) ObsidianColors.ElectricMint.copy(alpha = 0.1f) else ObsidianColors.SubtleSurface,
                                BrowserSurfaceShape
                            )
                            .border(
                                1.dp,
                                if (checked) ObsidianColors.ElectricMint else ObsidianColors.HairlineBorder,
                                BrowserSurfaceShape
                            )
                            .clickable { onToggleSelect(item.url) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onToggleSelect(item.url) },
                            colors = CheckboxDefaults.colors(
                                checkedColor = ObsidianColors.ElectricMint,
                                uncheckedColor = ObsidianColors.MutedText,
                                checkmarkColor = ObsidianColors.Background
                            )
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = item.type.label,
                                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background),
                                    modifier = Modifier
                                        .clip(BrowserPillShape)
                                        .background(ObsidianColors.CellularCyan, BrowserPillShape)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                                Text(
                                    text = item.fileName,
                                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.PureWhite),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = item.sizeBytes?.let { Formatters.formatBytes(it) } ?: "--",
                                    style = NeoPopTypography.MetricSmall.copy(
                                        color = if (item.sizeBytes != null) ObsidianColors.ElectricMint else ObsidianColors.MutedText
                                    )
                                )
                            }
                            if (item.folderPath.isNotBlank()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Folder: ${item.folderPath}",
                                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.NeoGold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            NeoPopButton(
                onClick = { if (chosenItems.isNotEmpty()) onBatchDownload(chosenItems) },
                enabled = chosenItems.isNotEmpty(),
                faceColor = if (chosenItems.isNotEmpty()) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                edgeColor = if (chosenItems.isNotEmpty()) ObsidianColors.ElectricMintDim else ObsidianColors.HairlineBorder,
                bottomEdgeColor = if (chosenItems.isNotEmpty()) ObsidianColors.ElectricMintDim else ObsidianColors.Background,
                height = 46.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    tint = if (chosenItems.isNotEmpty()) ObsidianColors.Background else ObsidianColors.MutedText,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (chosenItems.isEmpty()) {
                        "SELECT FILES TO BATCH DOWNLOAD"
                    } else {
                        "BATCH DOWNLOAD (${chosenItems.size})"
                    },
                    style = NeoPopTypography.LabelUppercase.copy(
                        color = if (chosenItems.isNotEmpty()) ObsidianColors.Background else ObsidianColors.MutedText
                    )
                )
            }
        }
    }
}
