package com.velocitydm.feature.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors

/**
 * Shared browser-data cleanup utility and dialog reused by Browser and Control Settings.
 */
object BrowserClearDataHelper {
    fun clear(
        context: Context,
        clearHistory: Boolean,
        clearCookiesAndSiteData: Boolean,
        clearCache: Boolean,
        activeWebViews: Collection<WebView> = emptyList()
    ) {
        if (clearHistory) {
            BrowserHistoryStore(context).clearAll()
            activeWebViews.forEach { wv -> runCatching { wv.clearHistory() } }
        }
        if (clearCookiesAndSiteData) {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
            runCatching {
                WebStorage.getInstance().deleteAllData()
            }
        }
        if (clearCache) {
            activeWebViews.forEach { wv -> runCatching { wv.clearCache(true) } }
            runCatching { WebView(context).apply { clearCache(true); destroy() } }
        }
    }
}

@Composable
fun ClearBrowsingDataDialog(
    onDismiss: () -> Unit,
    onConfirm: (clearHistory: Boolean, clearCookies: Boolean, clearCache: Boolean) -> Unit
) {
    var clearHistory by remember { mutableStateOf(true) }
    var clearCookies by remember { mutableStateOf(true) }
    var clearCache by remember { mutableStateOf(true) }
    val anySelected = clearHistory || clearCookies || clearCache

    val dialogShape = RoundedCornerShape(12.dp)
    val rowShape = RoundedCornerShape(8.dp)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dialogShape)
                .background(ObsidianColors.ElevatedCard, dialogShape)
                .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                .padding(20.dp)
        ) {
            Text(
                text = "CLEAR BROWSING DATA",
                style = NeoPopTypography.HeadlineMedium
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Bookmarks and homepage shortcuts stay untouched.",
                style = NeoPopTypography.BodyMedium.copy(fontSize = 12.sp)
            )
            Spacer(modifier = Modifier.height(14.dp))

            val options = listOf(
                Triple("Browsing History", clearHistory) { clearHistory = !clearHistory },
                Triple("Cookies & Site Data", clearCookies) { clearCookies = !clearCookies },
                Triple("Cached Files & Images", clearCache) { clearCache = !clearCache }
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (label, checked, toggle) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(ObsidianColors.Background, rowShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, rowShape)
                            .clickable(onClick = toggle)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { toggle() },
                            colors = CheckboxDefaults.colors(
                                checkedColor = ObsidianColors.ElectricMint,
                                checkmarkColor = ObsidianColors.Background,
                                uncheckedColor = ObsidianColors.MutedText
                            )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = label,
                            style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite)
                        )
                    }
                }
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
                    height = 44.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                    )
                }
                NeoPopButton(
                    onClick = { onConfirm(clearHistory, clearCookies, clearCache) },
                    enabled = anySelected,
                    faceColor = ObsidianColors.CoralRed,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        text = "CLEAR DATA",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = if (anySelected) ObsidianColors.PureWhite else ObsidianColors.MutedText
                        )
                    )
                }
            }
        }
    }
}
