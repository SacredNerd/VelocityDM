package com.velocitydm.app.ads

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.nativead.AdChoicesView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import com.velocitydm.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates Google UMP consent (for EEA/UK GDPR compliance) and lazy MobileAds SDK
 * initialization only when the user has ads enabled.
 */
object AdMobConsentManager {
    private val sdkInitialized = AtomicBoolean(false)
    private val consentRequested = AtomicBoolean(false)
    private val _canRequestAds = MutableStateFlow(false)
    val canRequestAds: StateFlow<Boolean> = _canRequestAds.asStateFlow()

    fun ensureInitialized(activity: Activity) {
        val consentInfo = UserMessagingPlatform.getConsentInformation(activity)
        if (consentInfo.canRequestAds()) {
            initializeMobileAds(activity.applicationContext)
        }
        if (!consentRequested.compareAndSet(false, true)) return

        val params = ConsentRequestParameters.Builder().build()
        consentInfo.requestConsentInfoUpdate(
            activity,
            params,
            {
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                    if (consentInfo.canRequestAds()) {
                        initializeMobileAds(activity.applicationContext)
                    }
                }
            },
            {
                // If consent update fails (e.g., offline), fall back to cached consent state.
                if (consentInfo.canRequestAds()) {
                    initializeMobileAds(activity.applicationContext)
                }
            }
        )
    }

    private fun initializeMobileAds(appContext: Context) {
        if (sdkInitialized.compareAndSet(false, true)) {
            if (BuildConfig.DEBUG) {
                val requestConfig = RequestConfiguration.Builder()
                    .setTestDeviceIds(listOf("4391F3C2B454B6A21A39192D7A33D0F9"))
                    .build()
                MobileAds.setRequestConfiguration(requestConfig)
            }
            MobileAds.initialize(appContext) {}
        }
        _canRequestAds.value = true
    }
}

/**
 * Minimal, NeoPop-styled AdMob Native Advanced strip for the bottom of the Downloads screen.
 * Renders nothing while loading, on error, or when disabled in Settings.
 */
@Composable
fun MinimalNativeAdStrip(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onAdVisibilityChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var canRequestAds by remember { mutableStateOf(false) }
    var nativeAd by remember { mutableStateOf<NativeAd?>(null) }

    LaunchedEffect(enabled, activity) {
        if (enabled && activity != null) {
            AdMobConsentManager.ensureInitialized(activity)
            AdMobConsentManager.canRequestAds.collect { ready ->
                canRequestAds = ready
            }
        } else {
            canRequestAds = false
        }
    }

    DisposableEffect(enabled, canRequestAds) {
        if (!enabled || !canRequestAds) {
            nativeAd?.destroy()
            nativeAd = null
            onAdVisibilityChanged(false)
            return@DisposableEffect onDispose {}
        }

        var disposed = false
        val adLoader = AdLoader.Builder(context, BuildConfig.ADMOB_NATIVE_AD_UNIT_ID)
            .forNativeAd { loadedAd ->
                if (disposed || activity?.isDestroyed == true) {
                    loadedAd.destroy()
                    return@forNativeAd
                }
                nativeAd?.destroy()
                nativeAd = loadedAd
                onAdVisibilityChanged(true)
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) {
                    if (!disposed) {
                        onAdVisibilityChanged(false)
                    }
                }
            })
            .withNativeAdOptions(
                NativeAdOptions.Builder()
                    .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
                    .build()
            )
            .build()

        adLoader.loadAd(AdRequest.Builder().build())

        onDispose {
            disposed = true
            nativeAd?.destroy()
            nativeAd = null
            onAdVisibilityChanged(false)
        }
    }

    val currentAd = nativeAd
    AnimatedVisibility(
        visible = enabled && currentAd != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        if (currentAd != null) {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                factory = { ctx -> createCompactNativeAdView(ctx) },
                update = { adView -> bindCompactNativeAd(adView, currentAd) }
            )
        }
    }
}

private data class NativeStripRefs(
    val iconView: ImageView,
    val badgeView: TextView,
    val headlineView: TextView,
    val bodyView: TextView,
    val ctaView: TextView,
    val adChoicesView: AdChoicesView
)

private fun createCompactNativeAdView(context: Context): NativeAdView {
    fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics
    ).toInt()

    val nativeAdView = NativeAdView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    val container = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#16161A"))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.parseColor("#2A2A32"))
        }
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    val iconView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            marginEnd = dp(8)
        }
    }

    val textCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        }
    }

    val titleRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    val badgeView = TextView(context).apply {
        text = "AD"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(Color.parseColor("#FBBF24"))
        setPadding(dp(4), dp(1), dp(4), dp(1))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#26262E"))
            cornerRadius = dp(4).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(6)
        }
    }

    val headlineView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(Color.parseColor("#F4F4F5"))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    val adChoicesView = AdChoicesView(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginStart = dp(4)
        }
    }

    titleRow.addView(badgeView)
    titleRow.addView(headlineView)
    titleRow.addView(adChoicesView)

    val bodyView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        setTextColor(Color.parseColor("#A1A1AA"))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    textCol.addView(titleRow)
    textCol.addView(bodyView)

    val ctaView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(Color.parseColor("#09090B"))
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#34D399"))
            cornerRadius = dp(8).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    container.addView(iconView)
    container.addView(textCol)
    container.addView(ctaView)
    nativeAdView.addView(container)

    nativeAdView.iconView = iconView
    nativeAdView.headlineView = headlineView
    nativeAdView.bodyView = bodyView
    nativeAdView.callToActionView = ctaView
    nativeAdView.adChoicesView = adChoicesView
    nativeAdView.tag = NativeStripRefs(
        iconView = iconView,
        badgeView = badgeView,
        headlineView = headlineView,
        bodyView = bodyView,
        ctaView = ctaView,
        adChoicesView = adChoicesView
    )
    return nativeAdView
}

private fun bindCompactNativeAd(adView: NativeAdView, ad: NativeAd) {
    val refs = adView.tag as? NativeStripRefs ?: return
    refs.headlineView.text = ad.headline.orEmpty()

    val secondary = ad.body?.takeIf { it.isNotBlank() } ?: ad.advertiser.orEmpty()
    if (secondary.isNotBlank()) {
        refs.bodyView.visibility = View.VISIBLE
        refs.bodyView.text = secondary
    } else {
        refs.bodyView.visibility = View.GONE
    }

    val iconDrawable = ad.icon?.drawable
    if (iconDrawable != null) {
        refs.iconView.visibility = View.VISIBLE
        refs.iconView.setImageDrawable(iconDrawable)
    } else {
        refs.iconView.visibility = View.GONE
    }

    val ctaText = ad.callToAction?.takeIf { it.isNotBlank() }
    if (ctaText != null) {
        refs.ctaView.visibility = View.VISIBLE
        refs.ctaView.text = ctaText
    } else {
        refs.ctaView.visibility = View.GONE
    }

    adView.setNativeAd(ad)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
