package com.velocitydm.feature.filemanager.viewer

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.TreeMap
import java.util.concurrent.TimeUnit

internal interface SeekableByteReader {
    val label: String
    val length: Long
    val initialScanLimit: Long
    val scanChunkBytes: Long
    val tailScanBytes: Long
    val maxFallbackScanBytes: Long
    fun readRange(offset: Long, length: Int): ByteArray
}

internal class LocalFileByteReader(
    private val file: File
) : SeekableByteReader {
    override val label: String = file.name
    override val length: Long = file.length()
    override val initialScanLimit: Long = 16L * 1024L * 1024L
    override val scanChunkBytes: Long = 512L * 1024L
    override val tailScanBytes: Long = 512L * 1024L
    override val maxFallbackScanBytes: Long = 4L * 1024L * 1024L

    override fun readRange(offset: Long, length: Int): ByteArray {
        if (length <= 0 || offset < 0L || offset >= this.length) return ByteArray(0)
        val toRead = minOf(length.toLong(), this.length - offset).toInt()
        if (toRead <= 0) return ByteArray(0)
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                val buf = ByteArray(toRead)
                var readTotal = 0
                while (readTotal < toRead) {
                    val n = raf.read(buf, readTotal, toRead - readTotal)
                    if (n <= 0) break
                    readTotal += n
                }
                if (readTotal == toRead) buf else buf.copyOf(readTotal)
            }
        }.getOrDefault(ByteArray(0))
    }
}

internal class HttpRangeByteReader(
    private val url: String,
    private val headers: Map<String, String> = emptyMap(),
    private val client: OkHttpClient = defaultClient(),
    knownLength: Long = -1L
) : SeekableByteReader {

    @Volatile
    private var cachedLength: Long = knownLength

    @Volatile
    private var rangeSupported: Boolean = true

    private val chunkCache = object : LinkedHashMap<Pair<Long, Int>, ByteArray>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Long, Int>, ByteArray>?): Boolean =
            size > 10
    }

    override val label: String = url.substringAfterLast('/').substringBefore('?').ifBlank { "stream.mkv" }
    override val length: Long get() = if (rangeSupported) cachedLength else -1L
    override val initialScanLimit: Long = 4L * 1024L * 1024L
    override val scanChunkBytes: Long = 256L * 1024L
    override val tailScanBytes: Long = 256L * 1024L
    override val maxFallbackScanBytes: Long = 2L * 1024L * 1024L

    fun ensureLength() {
        if (cachedLength > 0L || !rangeSupported) return
        val req = buildRangeRequest(0L, 0L)
        runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.code == 206) {
                    val total = parseContentRangeTotal(resp.header("Content-Range"))
                    if (total != null && total > 0L) {
                        cachedLength = total
                    }
                } else {
                    rangeSupported = false
                }
            }
        }.onFailure {
            Log.w("VelocitySeek", "Failed HTTP Range length probe: ${it.message}")
        }
    }

    @Synchronized
    override fun readRange(offset: Long, length: Int): ByteArray {
        val totalLen = cachedLength
        if (!rangeSupported || totalLen <= 0L || length <= 0 || offset < 0L || offset >= totalLen) {
            return ByteArray(0)
        }
        val toRead = minOf(length.toLong(), totalLen - offset).toInt()
        if (toRead <= 0) return ByteArray(0)

        // Reuse any cached chunk fully enclosing [offset, offset + toRead)
        for ((key, cached) in chunkCache) {
            val cStart = key.first
            val cEnd = cStart + cached.size
            if (offset >= cStart && offset + toRead <= cEnd) {
                val rel = (offset - cStart).toInt()
                return cached.copyOfRange(rel, rel + toRead)
            }
        }

        val endInclusive = offset + toRead - 1L
        val req = buildRangeRequest(offset, endInclusive)
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.code == 206) {
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    val trimmed = if (bytes.size > toRead) bytes.copyOf(toRead) else bytes
                    if (trimmed.isNotEmpty()) {
                        chunkCache[offset to trimmed.size] = trimmed
                    }
                    trimmed
                } else {
                    // Server ignored Range header (e.g. 200 OK full stream) -> abort without downloading body
                    rangeSupported = false
                    Log.w("VelocitySeek", "HTTP Range unsupported ($label code=${resp.code}), disabling HTTP cluster probe")
                    ByteArray(0)
                }
            }
        }.getOrElse {
            Log.w("VelocitySeek", "HTTP Range read failed ($offset..$endInclusive): ${it.message}")
            ByteArray(0)
        }
    }

    private fun buildRangeRequest(start: Long, endInclusive: Long): Request {
        val builder = Request.Builder().url(url)
        var hasUa = false
        headers.forEach { (k, v) ->
            if (k.equals("Range", ignoreCase = true)) return@forEach
            if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
            builder.header(k, v)
        }
        if (!hasUa) {
            builder.header("User-Agent", "VelocityDM/1.0")
        }
        builder.header("Range", "bytes=$start-$endInclusive")
        return builder.build()
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash == header.lastIndex) return null
        return header.substring(slash + 1).trim().toLongOrNull()
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Wraps [delegate] ExtractorsFactory and replaces [MatroskaExtractor] with a wrapper that
 * provides a Cluster-based [SeekMap] when a local or HTTP-streamed MKV/WebM file lacks Cues
 * or has a broken/partial SeekMap (e.g., HandBrake chained SeekHeads or missing Cues).
 */
@OptIn(UnstableApi::class)
internal class SeekableMkvExtractorsFactory(
    private val delegate: ExtractorsFactory,
    private val localFile: File?,
    private val streamUrl: String? = null,
    private val httpHeaders: Map<String, String> = emptyMap(),
    private val okHttpClient: OkHttpClient? = null
) : ExtractorsFactory {

    override fun createExtractors(): Array<Extractor> {
        val base = delegate.createExtractors()
        val file = localFile?.takeIf { it.exists() && it.isFile }
        val httpUrl = streamUrl?.takeIf {
            it.startsWith("http://", ignoreCase = true) ||
                it.startsWith("https://", ignoreCase = true)
        }
        if (file == null && httpUrl == null) return base

        return Array(base.size) { idx ->
            val ext = base[idx]
            if (ext is MatroskaExtractor) {
                FallbackSeekMkvExtractor(
                    delegate = ext,
                    readerProvider = { knownLen ->
                        if (file != null) {
                            LocalFileByteReader(file)
                        } else if (httpUrl != null) {
                            HttpRangeByteReader(
                                url = httpUrl,
                                headers = httpHeaders,
                                client = okHttpClient ?: HttpRangeByteReader.defaultClient(),
                                knownLength = knownLen
                            ).also { it.ensureLength() }
                        } else {
                            null
                        }
                    }
                )
            } else {
                ext
            }
        }
    }
}

@OptIn(UnstableApi::class)
private class FallbackSeekMkvExtractor(
    private val delegate: MatroskaExtractor,
    private val readerProvider: (knownLength: Long) -> SeekableByteReader?
) : Extractor {

    @Volatile
    private var observedInputLength: Long = -1L

    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun init(output: ExtractorOutput) {
        val wrappedOutput = object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = output.track(id, type)
            override fun endTracks() = output.endTracks()
            override fun seekMap(seekMap: SeekMap) {
                val durUs = seekMap.durationUs
                val hasValidDuration = durUs > 0L && durUs != C.TIME_UNSET
                val brokenMidpoint = hasValidDuration && durUs > 10_000_000L &&
                    seekMap.getSeekPoints(durUs / 2L).first.timeUs == 0L
                val brokenPartial = hasValidDuration && durUs > 60_000_000L && run {
                    val q1 = seekMap.getSeekPoints(durUs / 4L).first
                    val q3 = seekMap.getSeekPoints((durUs / 4L) * 3L).first
                    q1.position == q3.position && q1.timeUs == q3.timeUs
                }
                if (hasValidDuration && (!seekMap.isSeekable || brokenMidpoint || brokenPartial)) {
                    val reader = readerProvider(observedInputLength)
                    if (reader != null && reader.length > 0L) {
                        Log.d(
                            "VelocitySeek",
                            "Using MkvClusterSeekMap for ${reader.label} (origSeekable=${seekMap.isSeekable}, brokenMid=$brokenMidpoint, brokenPartial=$brokenPartial, durUs=$durUs, len=${reader.length})"
                        )
                        output.seekMap(MkvClusterSeekMap(reader, durUs))
                        return
                    }
                }
                Log.d("VelocitySeek", "Using native SeekMap (seekable=${seekMap.isSeekable}, durUs=$durUs)")
                output.seekMap(seekMap)
            }
        }
        delegate.init(wrappedOutput)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (observedInputLength <= 0L && input.length > 0L) {
            observedInputLength = input.length
        }
        return delegate.read(input, seekPosition)
    }

    override fun seek(position: Long, timeUs: Long) = delegate.seek(position, timeUs)

    override fun release() = delegate.release()
}

/**
 * Provides fast, cached Cluster-aligned seeking for MKV/WebM streams without a usable Cues index
 * by probing small windows for Matroska Cluster headers (0x1F43B675) and Timecode (0xE7),
 * cleanly skipping optional Cluster header elements like CRC-32 (0xBF), Void (0xEC),
 * Position (0xA7), PrevSize (0xAB), and SilentTracks (0x5854).
 */
@OptIn(UnstableApi::class)
internal class MkvClusterSeekMap(
    private val reader: SeekableByteReader,
    private val durationUs: Long
) : SeekMap {

    constructor(file: File, durationUs: Long) : this(LocalFileByteReader(file), durationUs)

    private data class ClusterProbeEntry(
        val clusterTick: Long,
        val offset: Long,
        val keyframeTick: Long?
    )

    private val fileLength: Long = reader.length
    private val clusterCache = TreeMap<Long, Long>()
    private val keyframeClusterCache = TreeMap<Long, Long>() // keyframeTick -> clusterOffset
    @Volatile
    private var observedVideoBlocksInFile = false

    private val firstClusterOffset: Long by lazy {
        val maxScan = minOf(fileLength, reader.initialScanLimit)
        val chunk = reader.scanChunkBytes
        var offset = 0L
        while (offset < maxScan) {
            val end = minOf(maxScan, offset + chunk + 64L)
            val found = scanClusters(offset, end, stopAtFirst = true)
            if (found.isNotEmpty()) return@lazy found.first().offset
            offset += chunk
        }
        0L
    }

    private val videoTrackNumbers: Set<Long> by lazy {
        parseVideoTrackNumbers()
    }

    private val usPerTick: Double by lazy {
        if (durationUs <= 0L) return@lazy 1_000.0
        val tailStart = (fileLength - reader.tailScanBytes).coerceAtLeast(firstClusterOffset)
        var tailClusters = scanClusters(tailStart, fileLength, stopAtFirst = false)
        if (tailClusters.isEmpty() && tailStart > firstClusterOffset) {
            val widerStart = (fileLength - reader.maxFallbackScanBytes).coerceAtLeast(firstClusterOffset)
            tailClusters = scanClusters(widerStart, tailStart + 64L, stopAtFirst = false)
        }
        val lastRaw = tailClusters.lastOrNull()?.clusterTick ?: return@lazy 1_000.0
        if (lastRaw <= 0L) return@lazy 1_000.0
        val defaultEndUs = lastRaw * 1_000.0
        if (kotlin.math.abs(defaultEndUs - durationUs) / durationUs.toDouble() <= 0.35) {
            1_000.0
        } else {
            durationUs.toDouble() / lastRaw.toDouble()
        }
    }

    override fun isSeekable(): Boolean = fileLength > 0L && durationUs > 0L

    override fun getDurationUs(): Long = durationUs

    @Synchronized
    override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
        if (durationUs <= 0L || fileLength <= 0L) {
            return SeekMap.SeekPoints(SeekPoint(0L, 0L))
        }
        val clampedUs = timeUs.coerceIn(0L, durationUs)
        if (clampedUs == 0L || fileLength <= firstClusterOffset) {
            return SeekMap.SeekPoints(SeekPoint(0L, firstClusterOffset))
        }

        // Ensure track header is inspected before probing clusters
        val _tracks = videoTrackNumbers
        val targetTick = (clampedUs.toDouble() / usPerTick).toLong().coerceAtLeast(0L)

        val kfFloor = keyframeClusterCache.floorEntry(targetTick)
        val kfCeil = keyframeClusterCache.ceilingEntry(targetTick)
        if (kfFloor != null && (targetTick - kfFloor.key) * usPerTick <= 3_000_000.0) {
            val ptUs = (kfFloor.key * usPerTick).toLong().coerceIn(0L, durationUs)
            return SeekMap.SeekPoints(SeekPoint(ptUs, kfFloor.value))
        }

        val rawFloor = clusterCache.floorEntry(targetTick)
        val rawCeil = clusterCache.ceilingEntry(targetTick)
        if (!observedVideoBlocksInFile && rawFloor != null && (targetTick - rawFloor.key) * usPerTick <= 3_000_000.0) {
            val ptUs = (rawFloor.key * usPerTick).toLong().coerceIn(0L, durationUs)
            return SeekMap.SeekPoints(SeekPoint(ptUs, rawFloor.value))
        }

        var lowOffset = rawFloor?.value ?: kfFloor?.value ?: firstClusterOffset
        var highOffset = rawCeil?.value ?: kfCeil?.value ?: fileLength
        var bestRawTick = rawFloor?.key ?: 0L
        var bestRawOffset = rawFloor?.value ?: firstClusterOffset
        var bestKfTick: Long? = kfFloor?.key
        var bestKfOffset: Long? = kfFloor?.value
        var fallbackTick = rawCeil?.key ?: bestRawTick
        var fallbackOffset = rawCeil?.value ?: bestRawOffset
        var fallbackDiffUs = if (rawCeil != null) kotlin.math.abs(rawCeil.key * usPerTick - clampedUs) else Double.MAX_VALUE

        val lowUs = (bestRawTick * usPerTick)
        val highUs = if (rawCeil != null) (rawCeil.key * usPerTick) else durationUs.toDouble()
        val spanUs = (highUs - lowUs).coerceAtLeast(1.0)
        val frac = ((clampedUs - lowUs) / spanUs).coerceIn(0.0, 1.0)
        var probeOffset = lowOffset + (frac * (highOffset - lowOffset)).toLong()

        for (step in 0 until 5) {
            val windowStart = (probeOffset - 64L * 1024L).coerceAtLeast(lowOffset)
            val windowEnd = (probeOffset + 192L * 1024L).coerceAtMost(highOffset)
            var found = scanClusters(windowStart, windowEnd, stopAtFirst = false)
            if (found.isEmpty()) {
                found = scanForwardChunked(
                    start = windowEnd - 32L,
                    limit = minOf(highOffset, windowEnd + reader.maxFallbackScanBytes)
                )
            }
            if (found.isEmpty() && windowStart > lowOffset) {
                found = scanBackwardChunked(
                    end = minOf(highOffset, windowStart + 32L),
                    floor = maxOf(lowOffset, windowStart - reader.maxFallbackScanBytes)
                )
            }
            if (found.isEmpty()) break

            for (entry in found) {
                val effTick = entry.keyframeTick ?: entry.clusterTick
                val d = kotlin.math.abs(effTick * usPerTick - clampedUs)
                if (d < fallbackDiffUs) {
                    fallbackDiffUs = d
                    fallbackTick = effTick
                    fallbackOffset = entry.offset
                }
            }

            val belowRaw = found.lastOrNull { it.clusterTick <= targetTick }
            val aboveRaw = found.firstOrNull { it.clusterTick > targetTick }
            val belowKf = found.lastOrNull { it.keyframeTick != null && it.keyframeTick <= targetTick }
            if (belowKf != null) {
                bestKfTick = belowKf.keyframeTick
                bestKfOffset = belowKf.offset
            }
            if (belowRaw != null) {
                bestRawTick = belowRaw.clusterTick
                bestRawOffset = belowRaw.offset
                lowOffset = belowRaw.offset + 4L
            }
            if (aboveRaw != null) {
                highOffset = minOf(highOffset, aboveRaw.offset)
            }
            if (belowKf != null && kotlin.math.abs(clampedUs - belowKf.keyframeTick!! * usPerTick) <= 3_000_000.0) {
                break
            }
            if (!observedVideoBlocksInFile && belowRaw != null && kotlin.math.abs(clampedUs - belowRaw.clusterTick * usPerTick) <= 3_000_000.0) {
                break
            }
            if (lowOffset >= highOffset) break
            probeOffset = lowOffset + (highOffset - lowOffset) / 2L
        }

        // If we observed video blocks in this MKV and haven't hit a keyframe cluster near target yet, scan backward briefly from bestRawOffset
        if (observedVideoBlocksInFile && (bestKfTick == null || kotlin.math.abs(targetTick - bestKfTick) * usPerTick > 5_000_000.0) && bestRawOffset > firstClusterOffset) {
            scanBackwardChunked(
                end = minOf(fileLength, bestRawOffset + 64L),
                floor = maxOf(firstClusterOffset, bestRawOffset - reader.maxFallbackScanBytes),
                requireKeyframe = true
            )
            keyframeClusterCache.floorEntry(targetTick)?.let { entry ->
                bestKfTick = entry.key
                bestKfOffset = entry.value
            }
        }

        val chosenTick: Long
        val chosenOffset: Long
        if (bestKfTick != null && bestKfOffset != null && (!observedVideoBlocksInFile || kotlin.math.abs(targetTick - bestKfTick) <= kotlin.math.abs(targetTick - bestRawTick) + (5_000_000.0 / usPerTick).toLong())) {
            chosenTick = bestKfTick
            chosenOffset = bestKfOffset
        } else {
            chosenTick = if (bestRawTick > 0L || clampedUs < 5_000_000L) bestRawTick else fallbackTick
            chosenOffset = if (bestRawTick > 0L || clampedUs < 5_000_000L) bestRawOffset else fallbackOffset
        }
        val finalTimeUs = (chosenTick * usPerTick).toLong().coerceIn(0L, durationUs)
        return SeekMap.SeekPoints(SeekPoint(finalTimeUs, chosenOffset))
    }

    private fun scanForwardChunked(start: Long, limit: Long): List<ClusterProbeEntry> {
        var pos = start.coerceAtLeast(firstClusterOffset)
        val chunk = reader.scanChunkBytes
        while (pos < limit) {
            val end = minOf(limit, pos + chunk + 64L)
            val hits = scanClusters(pos, end, stopAtFirst = true)
            if (hits.isNotEmpty()) return hits
            pos += chunk
        }
        return emptyList()
    }

    private fun scanBackwardChunked(end: Long, floor: Long, requireKeyframe: Boolean = false): List<ClusterProbeEntry> {
        var pos = end
        val chunk = reader.scanChunkBytes
        while (pos > floor) {
            val start = maxOf(floor, pos - chunk - 64L)
            val hits = scanClusters(start, pos, stopAtFirst = false)
            if (hits.isNotEmpty() && (!requireKeyframe || hits.any { it.keyframeTick != null })) {
                return hits
            }
            pos -= chunk
        }
        return emptyList()
    }

    private fun scanClusters(start: Long, end: Long, stopAtFirst: Boolean): List<ClusterProbeEntry> {
        if (end <= start) return emptyList()
        val len = minOf(end - start, 8L * 1024L * 1024L).toInt()
        if (len < 16) return emptyList()
        val buf = reader.readRange(start, len)
        val readTotal = buf.size
        if (readTotal < 16) return emptyList()

        val result = mutableListOf<ClusterProbeEntry>()
        var i = 0
        while (i <= readTotal - 16) {
            if (buf[i] == 0x1F.toByte() &&
                buf[i + 1] == 0x43.toByte() &&
                buf[i + 2] == 0xB6.toByte() &&
                buf[i + 3] == 0x75.toByte()
            ) {
                val header = parseClusterHeaderAndKeyframe(buf, i + 4, readTotal)
                if (header != null) {
                    val (rawTick, keyframeRelTick, sawVideoBlocks) = header
                    val absOffset = start + i
                    clusterCache[rawTick] = absOffset
                    if (sawVideoBlocks) {
                        observedVideoBlocksInFile = true
                    }
                    val effectiveKfTick = keyframeRelTick?.let { rel -> (rawTick + rel).coerceAtLeast(0L) }
                    if (effectiveKfTick != null) {
                        keyframeClusterCache[effectiveKfTick] = absOffset
                    }
                    result.add(ClusterProbeEntry(rawTick, absOffset, effectiveKfTick))
                    if (stopAtFirst) return result
                    i += 12
                    continue
                }
            }
            i++
        }
        return result
    }

    private data class ClusterScanResult(
        val timecode: Long,
        val keyframeRelTick: Long?,
        val sawVideoBlocks: Boolean
    )

    private fun parseVideoTrackNumbers(): Set<Long> {
        val searchLimit = minOf(fileLength, reader.scanChunkBytes)
        if (searchLimit < 16L) return emptySet()
        val buf = reader.readRange(0L, searchLimit.toInt())
        val total = buf.size
        val tracks = mutableSetOf<Long>()
        var i = 0
        while (i <= total - 8) {
            if (buf[i] == 0x1F.toByte() &&
                buf[i + 1] == 0x43.toByte() &&
                buf[i + 2] == 0xB6.toByte() &&
                buf[i + 3] == 0x75.toByte() &&
                tracks.isNotEmpty()
            ) {
                break
            }
            if (buf[i] == 0x16.toByte() &&
                buf[i + 1] == 0x54.toByte() &&
                buf[i + 2] == 0xAE.toByte() &&
                buf[i + 3] == 0x6B.toByte()
            ) {
                val (tracksSize, sizeLen) = readEbmlDataSize(buf, i + 4, total) ?: break
                val startPos = i + 4 + sizeLen
                val endPos = minOf(total.toLong(), startPos.toLong() + tracksSize.coerceAtLeast(0L)).toInt()
                var cursor = startPos
                while (cursor + 2 < endPos) {
                    val (elemId, idLen) = readEbmlElementId(buf, cursor, endPos) ?: break
                    val (elemSize, eSizeLen) = readEbmlDataSize(buf, cursor + idLen, endPos) ?: break
                    val dataPos = cursor + idLen + eSizeLen
                    val elemEnd = minOf(endPos.toLong(), dataPos.toLong() + elemSize.coerceAtLeast(0L)).toInt()
                    if (elemId == 0xAEL) {
                        var trackNum: Long? = null
                        var trackType: Long? = null
                        var c2 = dataPos
                        while (c2 + 2 < elemEnd) {
                            val (cid, cidLen) = readEbmlElementId(buf, c2, elemEnd) ?: break
                            val (csize, csizeLen) = readEbmlDataSize(buf, c2 + cidLen, elemEnd) ?: break
                            val cdata = c2 + cidLen + csizeLen
                            val cend = minOf(elemEnd.toLong(), cdata.toLong() + csize.coerceAtLeast(0L)).toInt()
                            if (cid == 0xD7L && csize in 1L..8L && cdata + csize.toInt() <= elemEnd) {
                                trackNum = readUnsignedInt(buf, cdata, csize.toInt())
                            } else if (cid == 0x83L && csize in 1L..8L && cdata + csize.toInt() <= elemEnd) {
                                trackType = readUnsignedInt(buf, cdata, csize.toInt())
                            }
                            c2 = maxOf(cend, c2 + 1)
                        }
                        if (trackType == 1L && trackNum != null) {
                            tracks.add(trackNum)
                        }
                    }
                    cursor = maxOf(elemEnd, cursor + 1)
                }
                if (tracks.isNotEmpty()) return tracks
                break
            }
            i++
        }
        return tracks
    }

    private fun readUnsignedInt(buf: ByteArray, offset: Int, len: Int): Long {
        var v = 0L
        for (k in 0 until len) {
            v = (v shl 8) or (buf[offset + k].toInt() and 0xFF).toLong()
        }
        return v
    }

    private fun parseClusterHeaderAndKeyframe(buf: ByteArray, sizeOffset: Int, limit: Int): ClusterScanResult? {
        val (clusterSize, clusterSizeLen) = readEbmlDataSize(buf, sizeOffset, limit) ?: return null
        var cursor = sizeOffset + clusterSizeLen
        val childLimit = minOf(limit, cursor + 64)
        var timecode: Long? = null
        var afterTimecodePos = cursor

        for (childIdx in 0 until 6) {
            if (cursor + 2 >= childLimit) return null
            val (elemId, idLen) = readEbmlElementId(buf, cursor, childLimit) ?: return null
            val sizePos = cursor + idLen
            val (elemSize, sizeLen) = readEbmlDataSize(buf, sizePos, childLimit) ?: return null
            val dataPos = sizePos + sizeLen

            if (elemId == 0xE7L) {
                if (elemSize !in 1L..8L || dataPos + elemSize.toInt() > limit) return null
                timecode = readUnsignedInt(buf, dataPos, elemSize.toInt())
                afterTimecodePos = dataPos + elemSize.toInt()
                break
            }

            // Skip known optional Cluster header elements preceding Timecode
            val isSkippableHeader = elemId == 0xBFL || // CRC-32
                elemId == 0xECL || // Void
                elemId == 0xA7L || // Position
                elemId == 0xABL || // PrevSize
                elemId == 0x5854L  // SilentTracks
            if (!isSkippableHeader || elemSize < 0L || elemSize > 1024L) {
                return null
            }
            cursor = dataPos + elemSize.toInt()
        }

        val tc = timecode ?: return null
        val knownVideoTracks = videoTrackNumbers
        val clusterEndLimit = if (clusterSize > 0L) {
            minOf(limit.toLong(), (sizeOffset + clusterSizeLen).toLong() + clusterSize).toInt()
        } else {
            limit
        }
        val blockInspectLimit = minOf(clusterEndLimit, afterTimecodePos + 128 * 1024)
        var bc = afterTimecodePos
        var sawVideoBlocks = false
        var inspectedBlocks = 0

        while (bc + 3 < blockInspectLimit && inspectedBlocks < 48) {
            val (elemId, idLen) = readEbmlElementId(buf, bc, blockInspectLimit) ?: break
            if (elemId == 0x1F43B675L) break
            val sizePos = bc + idLen
            val (elemSize, sizeLen) = readEbmlDataSize(buf, sizePos, blockInspectLimit) ?: break
            if (elemSize < 0L) break
            val dataPos = sizePos + sizeLen
            val nextPos = minOf(blockInspectLimit.toLong(), dataPos.toLong() + elemSize).toInt()

            if (elemId == 0xA3L && dataPos + 4 <= blockInspectLimit) {
                // SimpleBlock
                val (trackNum, trackLen) = readEbmlDataSize(buf, dataPos, blockInspectLimit) ?: break
                val hdrPos = dataPos + trackLen
                if (hdrPos + 3 <= blockInspectLimit) {
                    val relTick = (((buf[hdrPos].toInt() and 0xFF) shl 8) or (buf[hdrPos + 1].toInt() and 0xFF)).toShort().toLong()
                    val flags = buf[hdrPos + 2].toInt() and 0xFF
                    val isVideoTrack = if (knownVideoTracks.isNotEmpty()) {
                        trackNum in knownVideoTracks
                    } else {
                        trackNum == 1L && (flags and 0x80 == 0 || elemSize > 1200L)
                    }
                    if (isVideoTrack) {
                        sawVideoBlocks = true
                        if ((flags and 0x80) != 0) {
                            return ClusterScanResult(tc, relTick.coerceAtLeast(0L), true)
                        }
                    }
                }
                inspectedBlocks++
            } else if (elemId == 0xA0L && nextPos <= blockInspectLimit) {
                // BlockGroup: keyframe if video Block has no ReferenceBlock (0xFB)
                var bgPos = dataPos
                var bgVideoRelTick: Long? = null
                var hasReferenceBlock = false
                while (bgPos + 2 < nextPos) {
                    val (gid, gidLen) = readEbmlElementId(buf, bgPos, nextPos) ?: break
                    val (gsize, gsizeLen) = readEbmlDataSize(buf, bgPos + gidLen, nextPos) ?: break
                    val gdata = bgPos + gidLen + gsizeLen
                    val gend = minOf(nextPos.toLong(), gdata.toLong() + gsize.coerceAtLeast(0L)).toInt()
                    if (gid == 0xA1L && gdata + 4 <= gend) {
                        val (trackNum, trackLen) = readEbmlDataSize(buf, gdata, gend) ?: break
                        val hdrPos = gdata + trackLen
                        if (hdrPos + 3 <= gend) {
                            val relTick = (((buf[hdrPos].toInt() and 0xFF) shl 8) or (buf[hdrPos + 1].toInt() and 0xFF)).toShort().toLong()
                            val isVideoTrack = if (knownVideoTracks.isNotEmpty()) {
                                trackNum in knownVideoTracks
                            } else {
                                trackNum == 1L && gsize > 1200L
                            }
                            if (isVideoTrack) {
                                sawVideoBlocks = true
                                bgVideoRelTick = relTick.coerceAtLeast(0L)
                            }
                        }
                    } else if (gid == 0xFBL) {
                        hasReferenceBlock = true
                    }
                    bgPos = maxOf(gend, bgPos + 1)
                }
                if (bgVideoRelTick != null && !hasReferenceBlock) {
                    return ClusterScanResult(tc, bgVideoRelTick, true)
                }
                inspectedBlocks++
            }

            if (nextPos <= bc) break
            if (dataPos.toLong() + elemSize > limit) break
            bc = nextPos
        }

        return ClusterScanResult(tc, null, sawVideoBlocks)
    }

    private fun readEbmlElementId(buf: ByteArray, offset: Int, limit: Int): Pair<Long, Int>? {
        if (offset >= limit) return null
        val first = buf[offset].toInt() and 0xFF
        if (first == 0) return null
        var len = 1
        var mask = 0x80
        while (len <= 4 && (first and mask) == 0) {
            mask = mask ushr 1
            len++
        }
        if (len > 4 || offset + len > limit) return null
        var value = 0L
        for (i in 0 until len) {
            value = (value shl 8) or (buf[offset + i].toInt() and 0xFF).toLong()
        }
        return value to len
    }

    private fun readEbmlDataSize(buf: ByteArray, offset: Int, limit: Int): Pair<Long, Int>? {
        if (offset >= limit) return null
        val first = buf[offset].toInt() and 0xFF
        if (first == 0) return null
        var len = 1
        var mask = 0x80
        while (len <= 8 && (first and mask) == 0) {
            mask = mask ushr 1
            len++
        }
        if (len > 8 || offset + len > limit) return null
        var value = (first and (mask - 1)).toLong()
        for (i in 1 until len) {
            value = (value shl 8) or (buf[offset + i].toInt() and 0xFF).toLong()
        }
        return value to len
    }
}
