package com.velocitydm.feature.filemanager.viewer

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SubtitlesOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class OnlineSubtitleResult(
    val id: String,
    val title: String,
    val releaseName: String,
    val language: String,
    val downloadUrl: String
)

internal object OnlineSubtitleFetcher {

    internal const val MAX_SUBTITLE_BYTES = 5 * 1024 * 1024 // 5 MB cap
    private val IMDB_ID_REGEX = Regex("""^tt\d+$""")

    fun cleanSearchQuery(fileName: String): String {
        var name = fileName.substringBeforeLast('.')
        // Strip leading/embedded site tags like (Movies4u.Foo) or [YTS.MX]
        name = name.replace(Regex("""\[[^\]]*]"""), " ")
        name = name.replace(Regex("""\([^)]*\.[a-zA-Z]{2,}[^)]*\)"""), " ")
        // Replace dots/underscores with spaces
        name = name.replace('.', ' ').replace('_', ' ')
        // Cut off common release markers and everything after if preceded by space
        val cutRegex = Regex(
            """\b(480p|720p|1080p|2160p|4k|web-?dl|webrip|bluray|brrip|hdrip|dvdrip|x264|x265|hevc|h\.?264|h\.?265|aac|ac3|eac3|dts|dual[\s.]*audio|hindi|english|esub|subbed)\b.*""",
            RegexOption.IGNORE_CASE
        )
        name = name.replace(cutRegex, " ")
        return name.replace(Regex("""\s+"""), " ").trim()
    }

    suspend fun searchSubtitles(query: String): Result<List<OnlineSubtitleResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = query.trim()
            require(trimmed.isNotEmpty()) { "Enter a movie or video name" }
            val encoded = URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")

            val results = mutableListOf<OnlineSubtitleResult>()
            // Search movie catalog first, then series if needed
            val candidates = mutableListOf<Triple<String, String, String>>() // type, imdbId, title
            for (type in listOf("movie", "series")) {
                val url = "https://v3-cinemeta.strem.io/catalog/$type/top/search=$encoded.json"
                val jsonStr = httpGetText(url) ?: continue
                val metas = JSONObject(jsonStr).optJSONArray("metas") ?: continue
                for (i in 0 until minOf(metas.length(), 4)) {
                    val m = metas.optJSONObject(i) ?: continue
                    val imdb = m.optString("imdb_id").ifBlank { m.optString("id") }.trim()
                    val title = m.optString("name")
                    val year = m.optString("releaseInfo")
                    if (IMDB_ID_REGEX.matches(imdb)) {
                        val label = if (year.isNotBlank()) "$title ($year)" else title
                        candidates.add(Triple(type, imdb, label))
                    }
                }
                if (candidates.isNotEmpty() && type == "movie") break
            }

            for ((type, imdbId, titleLabel) in candidates.take(3)) {
                val subUrl = "https://opensubtitles-v3.strem.io/subtitles/$type/$imdbId.json"
                val subJsonStr = httpGetText(subUrl) ?: continue
                val subs = JSONObject(subJsonStr).optJSONArray("subtitles") ?: continue
                for (i in 0 until minOf(subs.length(), 15)) {
                    val s = subs.optJSONObject(i) ?: continue
                    val dlUrl = s.optString("url").trim()
                    if (!isSafeHttpUrl(dlUrl)) continue
                    val lang = s.optString("lang", "eng").uppercase()
                    val fileName = s.optString("subtitleFileName")
                        .ifBlank { s.optString("movieReleaseName") }
                        .ifBlank { "$titleLabel ($lang)" }
                    val id = s.optString("id").ifBlank { "${imdbId}_$i" }
                    results.add(
                        OnlineSubtitleResult(
                            id = id,
                            title = titleLabel,
                            releaseName = fileName,
                            language = lang,
                            downloadUrl = dlUrl
                        )
                    )
                }
                if (results.size >= 20) break
            }

            // Sort English first
            results.sortedBy { if (it.language.startsWith("EN")) 0 else 1 }
        }
    }

    suspend fun downloadSubtitle(
        context: Context,
        result: OnlineSubtitleResult,
        videoLocalPath: String?,
        videoDisplayName: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val content = httpGetBytes(result.downloadUrl)
                ?: throw IllegalStateException("Failed to download subtitle file")
            val targetFile = resolveTargetSrtFile(context, videoLocalPath, videoDisplayName)
            targetFile.parentFile?.mkdirs()
            targetFile.writeBytes(content)
            targetFile
        }
    }

    internal fun isSafeHttpUrl(urlStr: String): Boolean {
        if (urlStr.isBlank()) return false
        return runCatching {
            val url = URL(urlStr.trim())
            val scheme = url.protocol.lowercase()
            (scheme == "http" || scheme == "https") && !url.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    internal fun sanitizeSubtitleBaseName(videoDisplayName: String): String {
        val lastSegment = videoDisplayName.replace('\\', '/').substringAfterLast('/')
        val withoutExt = lastSegment.substringBeforeLast('.')
        val cleaned = withoutExt
            .replace("..", "_")
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
            .trim('.', ' ')
        return if (cleaned.isBlank() || cleaned == "." || cleaned == "..") "subtitle" else cleaned
    }

    internal fun resolveTargetSrtFile(
        context: Context,
        videoLocalPath: String?,
        videoDisplayName: String
    ): File {
        val localFile = videoLocalPath?.let { File(it) }
        if (localFile != null && localFile.parentFile?.canWrite() == true) {
            val safeBase = sanitizeSubtitleBaseName(localFile.name)
            return File(localFile.parentFile, "$safeBase.srt")
        }
        val base = sanitizeSubtitleBaseName(videoDisplayName)
        val dir = File(context.cacheDir, "fetched_subtitles").apply { mkdirs() }
        val candidate = File(dir, "$base.srt")
        val canonDir = dir.canonicalPath
        val canonCandidate = candidate.canonicalPath
        val prefix = if (canonDir.endsWith(File.separator)) canonDir else canonDir + File.separator
        if (!canonCandidate.startsWith(prefix)) {
            return File(dir, "subtitle.srt")
        }
        return candidate
    }

    internal fun readBoundedBytes(input: InputStream, maxBytes: Int = MAX_SUBTITLE_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val remaining = maxBytes - total
            val toRead = minOf(buf.size, remaining + 1)
            val r = input.read(buf, 0, toRead)
            if (r <= 0) break
            total += r
            if (total > maxBytes) {
                throw IllegalStateException("Response exceeds max allowed size ($maxBytes bytes)")
            }
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    private fun httpGetText(urlStr: String): String? {
        val bytes = httpGetBytes(urlStr) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }

    internal fun httpGetBytes(urlStr: String, maxBytes: Int = MAX_SUBTITLE_BYTES): ByteArray? {
        require(isSafeHttpUrl(urlStr)) { "Unsupported subtitle URL scheme" }
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "VelocityDM/1.0")
        }
        return try {
            if (conn.responseCode in 200..299) {
                val contentLength = conn.contentLengthLong
                if (contentLength > maxBytes) {
                    throw IllegalStateException("Response content-length ($contentLength) exceeds $maxBytes bytes")
                }
                conn.inputStream.use { readBoundedBytes(it, maxBytes) }
            } else {
                runCatching { conn.errorStream?.close() }
                null
            }
        } finally {
            conn.disconnect()
        }
    }
}

@Composable
internal fun VideoAudioTrackDialog(
    tracks: List<MediaTrackOption>,
    onSelect: (MediaTrackOption) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Audiotrack, null, tint = ObsidianColors.CellularCyan, modifier = Modifier.size(20.dp))
                Text("AUDIO TRACKS", style = NeoPopTypography.HeadlineMedium)
            }
            if (tracks.isEmpty()) {
                Text(
                    "NO AUDIO TRACKS DETECTED",
                    style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.MutedText)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(tracks) { tr ->
                        val rowShape = RoundedCornerShape(10.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(
                                    if (tr.isSelected) ObsidianColors.ElectricMint.copy(alpha = 0.14f)
                                    else ObsidianColors.Background.copy(alpha = 0.5f)
                                )
                                .border(
                                    1.dp,
                                    if (tr.isSelected) ObsidianColors.ElectricMint else ObsidianColors.HairlineBorder,
                                    rowShape
                                )
                                .clickable {
                                    onSelect(tr)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tr.label,
                                style = NeoPopTypography.LabelUppercase.copy(
                                    color = if (tr.isSelected) ObsidianColors.ElectricMint else ObsidianColors.PureWhite
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            if (tr.isSelected) {
                                Icon(Icons.Default.Check, null, tint = ObsidianColors.ElectricMint, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun VideoSubtitleTrackDialog(
    tracks: List<MediaTrackOption>,
    subtitlesVisible: Boolean,
    onDisable: () -> Unit,
    onSelect: (MediaTrackOption) -> Unit,
    onOpenFetchOnline: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.ClosedCaption, null, tint = ObsidianColors.ElectricMint, modifier = Modifier.size(20.dp))
                Text("SUBTITLES", style = NeoPopTypography.HeadlineMedium)
            }

            val rowShape = RoundedCornerShape(10.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(rowShape)
                    .background(
                        if (!subtitlesVisible) ObsidianColors.CoralRed.copy(alpha = 0.14f)
                        else ObsidianColors.Background.copy(alpha = 0.5f)
                    )
                    .border(
                        1.dp,
                        if (!subtitlesVisible) ObsidianColors.CoralRed else ObsidianColors.HairlineBorder,
                        rowShape
                    )
                    .clickable {
                        onDisable()
                        onDismiss()
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.SubtitlesOff, null, tint = ObsidianColors.CoralRed, modifier = Modifier.size(18.dp))
                Text(
                    text = "OFF (HIDE SUBTITLES)",
                    style = NeoPopTypography.LabelUppercase.copy(
                        color = if (!subtitlesVisible) ObsidianColors.CoralRed else ObsidianColors.OffWhite
                    ),
                    modifier = Modifier.weight(1f)
                )
            }

            if (tracks.isEmpty()) {
                Text(
                    "NO EMBEDDED OR LOCAL SUBTITLES FOUND",
                    style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.MutedText, fontSize = 12.sp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(tracks) { tr ->
                        val active = subtitlesVisible && tr.isSelected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(
                                    if (active) ObsidianColors.ElectricMint.copy(alpha = 0.14f)
                                    else ObsidianColors.Background.copy(alpha = 0.5f)
                                )
                                .border(
                                    1.dp,
                                    if (active) ObsidianColors.ElectricMint else ObsidianColors.HairlineBorder,
                                    rowShape
                                )
                                .clickable {
                                    onSelect(tr)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tr.label,
                                style = NeoPopTypography.LabelUppercase.copy(
                                    color = if (active) ObsidianColors.ElectricMint else ObsidianColors.PureWhite
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            if (active) {
                                Icon(Icons.Default.Check, null, tint = ObsidianColors.ElectricMint, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            NeoPopButton(
                onClick = {
                    onDismiss()
                    onOpenFetchOnline()
                },
                faceColor = ObsidianColors.CellularCyan,
                edgeColor = ObsidianColors.CellularCyan,
                bottomEdgeColor = ObsidianColors.CellularCyan,
                height = 40.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Search, null, tint = ObsidianColors.Background, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "FETCH FROM INTERNET",
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                )
            }
        }
    }
}

@Composable
internal fun FetchSubtitlesDialog(
    initialFileName: String,
    videoLocalPath: String?,
    onSubtitleDownloaded: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember(initialFileName) {
        mutableStateOf(OnlineSubtitleFetcher.cleanSearchQuery(initialFileName))
    }
    var isSearching by remember { mutableStateOf(false) }
    var isDownloadingId by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<OnlineSubtitleResult>>(emptyList()) }
    var hasSearched by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("FETCH SUBTITLES", style = NeoPopTypography.HeadlineMedium)

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("MOVIE / VIDEO NAME", style = NeoPopTypography.LabelUppercase.copy(fontSize = 10.sp)) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ObsidianColors.ElectricMint,
                    unfocusedBorderColor = ObsidianColors.HairlineBorder,
                    focusedTextColor = ObsidianColors.PureWhite,
                    unfocusedTextColor = ObsidianColors.PureWhite
                ),
                modifier = Modifier.fillMaxWidth()
            )

            NeoPopButton(
                onClick = {
                    if (isSearching) return@NeoPopButton
                    isSearching = true
                    errorText = null
                    hasSearched = true
                    scope.launch {
                        val res = OnlineSubtitleFetcher.searchSubtitles(query)
                        isSearching = false
                        res.onSuccess { list ->
                            results = list
                            if (list.isEmpty()) {
                                errorText = "No subtitles found. Try editing the title."
                            }
                        }.onFailure { err ->
                            errorText = err.localizedMessage ?: "Subtitle search failed"
                        }
                    }
                },
                faceColor = ObsidianColors.ElectricMint,
                edgeColor = ObsidianColors.ElectricMintDim,
                bottomEdgeColor = ObsidianColors.ElectricMintDim,
                height = 40.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isSearching) {
                    CircularProgressIndicator(
                        color = ObsidianColors.Background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(Icons.Default.Search, null, tint = ObsidianColors.Background, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    if (isSearching) "SEARCHING..." else "SEARCH SUBTITLES",
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                )
            }

            errorText?.let { err ->
                Text(err, style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.CoralRed, fontSize = 12.sp))
            }

            if (results.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(results, key = { it.id }) { sub ->
                        val rowShape = RoundedCornerShape(10.dp)
                        val downloading = isDownloadingId == sub.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(ObsidianColors.Background.copy(alpha = 0.6f))
                                .border(1.dp, ObsidianColors.HairlineBorder, rowShape)
                                .clickable(enabled = isDownloadingId == null) {
                                    isDownloadingId = sub.id
                                    scope.launch {
                                        val dl = OnlineSubtitleFetcher.downloadSubtitle(
                                            context = context,
                                            result = sub,
                                            videoLocalPath = videoLocalPath,
                                            videoDisplayName = initialFileName
                                        )
                                        isDownloadingId = null
                                        dl.onSuccess { file ->
                                            Toast.makeText(context, "Subtitles loaded: ${sub.language}", Toast.LENGTH_SHORT).show()
                                            onSubtitleDownloaded(file)
                                            onDismiss()
                                        }.onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                err.localizedMessage ?: "Download failed",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(ObsidianColors.CellularCyan.copy(alpha = 0.18f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    sub.language,
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        fontSize = 10.sp,
                                        color = ObsidianColors.CellularCyan
                                    )
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = sub.releaseName,
                                    style = NeoPopTypography.BodyMedium.copy(fontSize = 12.sp, color = ObsidianColors.PureWhite),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = sub.title,
                                    style = NeoPopTypography.BodyMedium.copy(fontSize = 10.sp, color = ObsidianColors.MutedText),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (downloading) {
                                CircularProgressIndicator(
                                    color = ObsidianColors.ElectricMint,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            } else if (hasSearched && !isSearching && errorText == null) {
                Text(
                    "NO RESULTS",
                    style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.MutedText)
                )
            }
        }
    }
}
