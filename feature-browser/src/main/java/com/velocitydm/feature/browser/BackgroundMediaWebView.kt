package com.velocitydm.feature.browser

import android.content.Context
import android.view.View
import android.webkit.WebView

class BackgroundMediaWebView(context: Context) : WebView(context) {
    @Volatile
    var keepAliveInBackground: Boolean = false

    @Volatile
    var blockedAdultTargetUrl: String? = null

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility != View.VISIBLE && keepAliveInBackground) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        if (visibility != View.VISIBLE && keepAliveInBackground) {
            super.onVisibilityChanged(changedView, View.VISIBLE)
        } else {
            super.onVisibilityChanged(changedView, visibility)
        }
    }
}
