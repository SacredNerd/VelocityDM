package com.velocitydm.feature.filemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.images.StandardArtwork
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class MetadataDraft(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val lyrics: String = "",
    val albumArtBytes: ByteArray? = null,
    val albumArtBitmap: Bitmap? = null,
    val artSourceLabel: String = "",
    val metadataFound: Boolean = false,
    val artFound: Boolean = false,
    val lyricsFound: Boolean = false
)

object MusicMetadataHelper {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    suspend fun loadCurrentDraft(context: Context, item: ViewerPayloadItem): MetadataDraft =
        withContext(Dispatchers.IO) {
            var title = item.displayName.substringBeforeLast('.')
            var artist = ""
            var album = ""
            var artBytes: ByteArray? = null
            var artBitmap: Bitmap? = null

            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    val file = item.localPath?.let { File(it) }
                    if (file != null && file.exists()) {
                        retriever.setDataSource(file.absolutePath)
                    } else if (!item.contentUri.isNullOrBlank()) {
                        retriever.setDataSource(context, Uri.parse(item.contentUri))
                    }
                    title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        ?.takeIf { it.isNotBlank() } ?: title
                    artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
                    album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty()
                    artBytes = retriever.embeddedPicture
                    artBitmap = artBytes?.let { decodeSampledBitmap(it, 512) }
                } finally {
                    runCatching { retriever.release() }
                }
            }

            val existingLyrics = readRawLyricsText(context, item).orEmpty()
            MetadataDraft(
                title = title,
                artist = artist,
                album = album,
                lyrics = existingLyrics,
                albumArtBytes = artBytes,
                albumArtBitmap = artBitmap,
                artSourceLabel = if (artBitmap != null) "Embedded Art" else ""
            )
        }

    fun parseFromFileName(fileName: String): Triple<String, String, String> {
        var raw = fileName.substringBeforeLast('.')
            .replace('_', ' ')
            .replace(Regex("""\[[^\]]*]"""), " ")
            .trim()

        var album = ""
        val parenMatch = Regex("""\((?:Movie[:\s]+|From[:\s]+)?([^)]+)\)""", RegexOption.IGNORE_CASE).find(raw)
        if (parenMatch != null) {
            val inner = parenMatch.groupValues[1].trim()
            if (!inner.contains("official", ignoreCase = true) &&
                !inner.contains("audio", ignoreCase = true) &&
                !inner.contains("video", ignoreCase = true) &&
                !inner.contains("lyrics", ignoreCase = true)
            ) {
                album = inner
            }
            raw = raw.removeRange(parenMatch.range).trim()
        }
        raw = raw.replace(Regex("""\s+"""), " ").trim(' ', '-', '|')

        val parts = raw.split(" - ", limit = 2).map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.size == 2) {
            Triple(parts[1], parts[0], album)
        } else {
            Triple(raw, "", album)
        }
    }

    suspend fun autoFetchOnline(
        fileName: String,
        titleHint: String,
        artistHint: String
    ): Result<MetadataDraft> = withContext(Dispatchers.IO) {
        runCatching {
            val (parsedTitle, parsedArtist, _) = parseFromFileName(fileName)
            val cleanTitle = titleHint.ifBlank { parsedTitle }
            val cleanArtist = artistHint.ifBlank { parsedArtist }
            val searchTerm = listOf(cleanTitle, cleanArtist)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .ifBlank { fileName.substringBeforeLast('.') }

            var fetchedTitle = cleanTitle
            var fetchedArtist = cleanArtist
            var fetchedAlbum = ""
            var artBytes: ByteArray? = null
            var artBitmap: Bitmap? = null
            var metadataFound = false
            var artFound = false

            // 1. Free iTunes Search API (metadata + 600x600 album art)
            runCatching {
                val encoded = URLEncoder.encode(searchTerm, "UTF-8")
                val req = Request.Builder()
                    .url("https://itunes.apple.com/search?term=$encoded&entity=song&limit=5")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val bodyBytes = resp.body?.byteStream()?.use {
                            OnlineSubtitleFetcher.readBoundedBytes(it, 1024 * 1024)
                        } ?: ByteArray(0)
                        val body = bodyBytes.toString(Charsets.UTF_8)
                        val results = JSONObject(body).optJSONArray("results")
                        if (results != null && results.length() > 0) {
                            val hit = results.getJSONObject(0)
                            metadataFound = true
                            fetchedTitle = hit.optString("trackName").ifBlank { fetchedTitle }
                            fetchedArtist = hit.optString("artistName").ifBlank { fetchedArtist }
                            fetchedAlbum = hit.optString("collectionName").ifBlank { fetchedAlbum }
                            val artUrl = hit.optString("artworkUrl100")
                                .replace("100x100bb", "600x600bb")
                            if (OnlineSubtitleFetcher.isSafeHttpUrl(artUrl)) {
                                val artReq = Request.Builder().url(artUrl).build()
                                httpClient.newCall(artReq).execute().use { artResp ->
                                    if (artResp.isSuccessful) {
                                        val bytes = artResp.body?.byteStream()?.use {
                                            OnlineSubtitleFetcher.readBoundedBytes(it, 5 * 1024 * 1024)
                                        }
                                        if (bytes != null && bytes.isNotEmpty()) {
                                            artBytes = bytes
                                            artBitmap = decodeSampledBitmap(bytes, 600)
                                            artFound = artBitmap != null
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Free LRCLIB API (synced .lrc or plain lyrics) — try exact query then simplified title
            var fetchedLyrics = ""
            val queriesToTry = linkedSetOf(
                listOf(fetchedTitle, fetchedArtist).filter { it.isNotBlank() }.joinToString(" "),
                fetchedTitle.replace(Regex("""\([^)]*\)"""), "").trim()
            ).filter { it.isNotBlank() }

            for (q in queriesToTry) {
                if (fetchedLyrics.isNotEmpty()) break
                runCatching {
                    val lyricQuery = URLEncoder.encode(q, "UTF-8")
                    val req = Request.Builder()
                        .url("https://lrclib.net/api/search?q=$lyricQuery")
                        .header("User-Agent", "VelocityDM/1.0")
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bodyStr = resp.body?.byteStream()?.use {
                                OnlineSubtitleFetcher.readBoundedBytes(it, 1024 * 1024).toString(Charsets.UTF_8)
                            }.orEmpty()
                            val arr = JSONArray(bodyStr)
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                val synced = obj.optString("syncedLyrics").trim()
                                val plain = obj.optString("plainLyrics").trim()
                                if (synced.isNotEmpty()) {
                                    fetchedLyrics = synced
                                    break
                                } else if (fetchedLyrics.isEmpty() && plain.isNotEmpty()) {
                                    fetchedLyrics = plain
                                }
                            }
                        }
                    }
                }
            }

            val lyricsFound = fetchedLyrics.isNotEmpty()
            val finalLyrics = if (lyricsFound && LyricsRomanizer.needsRomanization(fetchedLyrics)) {
                LyricsRomanizer.romanizeLrcOrText(fetchedLyrics)
            } else {
                fetchedLyrics
            }
            check(metadataFound || artFound || lyricsFound) {
                "No metadata or lyrics found online for \"$searchTerm\""
            }

            MetadataDraft(
                title = fetchedTitle,
                artist = fetchedArtist,
                album = fetchedAlbum,
                lyrics = finalLyrics,
                albumArtBytes = artBytes,
                albumArtBitmap = artBitmap,
                artSourceLabel = if (artFound) "Fetched from iTunes" else "",
                metadataFound = metadataFound,
                artFound = artFound,
                lyricsFound = lyricsFound
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun saveMetadataAndLyrics(
        context: Context,
        item: ViewerPayloadItem,
        draft: MetadataDraft
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            TagOptionSingleton.getInstance().isAndroid = true

            var embeddedOk = false
            val localFile = item.localPath?.let { File(it) }
            if (localFile != null && localFile.exists() && localFile.canWrite()) {
                embeddedOk = writeTagsToFile(localFile, draft)
            } else if (!item.contentUri.isNullOrBlank()) {
                val uri = Uri.parse(item.contentUri)
                val rawExt = item.displayName.substringAfterLast('.', "m4a")
                val ext = rawExt.filter { it.isLetterOrDigit() }.ifBlank { "m4a" }
                val temp = File(context.cacheDir, "meta_edit_${System.currentTimeMillis()}.$ext")
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { out -> input.copyTo(out) }
                    }
                    if (temp.exists() && temp.length() > 0L && writeTagsToFile(temp, draft)) {
                        embeddedOk = context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                            temp.inputStream().use { input -> input.copyTo(out) }
                            true
                        } ?: false
                    }
                } finally {
                    runCatching { temp.delete() }
                }
            }

            // Save sibling .lrc if lyrics are present
            var lrcSaved = false
            if (draft.lyrics.isNotBlank()) {
                val baseName = OnlineSubtitleFetcher.sanitizeSubtitleBaseName(item.displayName)
                val targetDir = localFile?.parentFile?.takeIf { it.canWrite() } ?: run {
                    @Suppress("DEPRECATION")
                    File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "Velocity"
                    ).apply { if (!exists()) mkdirs() }
                }
                if (baseName.isNotBlank() && targetDir.exists() && targetDir.canWrite()) {
                    runCatching {
                        File(targetDir, "$baseName.lrc").writeText(draft.lyrics.trim())
                        lrcSaved = true
                    }
                }
            }

            when {
                embeddedOk && lrcSaved -> "Metadata, art & lyrics saved"
                embeddedOk -> "Metadata updated"
                lrcSaved -> "Lyrics (.lrc) saved"
                else -> error("Unable to write tags (storage permission may be read-only)")
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    internal fun calculateInSampleSize(width: Int, height: Int, maxDimensionPx: Int): Int {
        if (width <= 0 || height <= 0 || maxDimensionPx <= 0) return 1
        var inSampleSize = 1
        var halfW = width
        var halfH = height
        while (halfW / 2 >= maxDimensionPx || halfH / 2 >= maxDimensionPx) {
            halfW /= 2
            halfH /= 2
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    internal fun decodeSampledBitmap(bytes: ByteArray, maxDimensionPx: Int = 512): Bitmap? {
        if (bytes.isEmpty()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }.getOrNull()
    }

    private fun writeTagsToFile(file: File, draft: MetadataDraft): Boolean {
        return runCatching {
            val audioFile = AudioFileIO.read(file)
            val tag = audioFile.tagOrCreateAndSetDefault
            if (draft.title.isNotBlank()) tag.setField(FieldKey.TITLE, draft.title)
            if (draft.artist.isNotBlank()) tag.setField(FieldKey.ARTIST, draft.artist)
            if (draft.album.isNotBlank()) tag.setField(FieldKey.ALBUM, draft.album)
            if (draft.lyrics.isNotBlank()) tag.setField(FieldKey.LYRICS, draft.lyrics)
            val artBytes = draft.albumArtBytes
            if (artBytes != null && artBytes.isNotEmpty()) {
                val artwork = StandardArtwork().apply {
                    binaryData = artBytes
                    mimeType = "image/jpeg"
                    pictureType = 3
                }
                tag.deleteArtworkField()
                tag.setField(artwork)
            }
            audioFile.commit()
            true
        }.getOrDefault(false)
    }

    private fun readRawLyricsText(context: Context, item: ViewerPayloadItem): String? {
        val baseName = OnlineSubtitleFetcher.sanitizeSubtitleBaseName(item.displayName)
        if (baseName.isEmpty()) return null
        item.localPath?.let { path ->
            val parent = File(path).parentFile
            if (parent != null) {
                for (ext in listOf("lrc", "txt")) {
                    val f = File(parent, "$baseName.$ext")
                    if (f.exists() && f.canRead()) return runCatching { f.readText() }.getOrNull()
                }
            }
        }
        @Suppress("DEPRECATION")
        val velocityDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Velocity"
        )
        for (ext in listOf("lrc", "txt")) {
            val f = File(velocityDir, "$baseName.$ext")
            if (f.exists() && f.canRead()) return runCatching { f.readText() }.getOrNull()
        }
        return null
    }
}
