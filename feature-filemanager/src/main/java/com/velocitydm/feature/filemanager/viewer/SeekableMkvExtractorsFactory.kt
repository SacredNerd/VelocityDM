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

    private val fileLength: Long = reader.length
    private val clusterCache = TreeMap<Long, Long>()

    private val firstClusterOffset: Long by lazy {
        val maxScan = minOf(fileLength, reader.initialScanLimit)
        val chunk = reader.scanChunkBytes
        var offset = 0L
        while (offset < maxScan) {
            val end = minOf(maxScan, offset + chunk + 64L)
            val found = scanClusters(offset, end, stopAtFirst = true)
            if (found.isNotEmpty()) return@lazy found.first().second
            offset += chunk
        }
        0L
    }

    private val usPerTick: Double by lazy {
        if (durationUs <= 0L) return@lazy 1_000.0
        val tailStart = (fileLength - reader.tailScanBytes).coerceAtLeast(firstClusterOffset)
        var tailClusters = scanClusters(tailStart, fileLength, stopAtFirst = false)
        if (tailClusters.isEmpty() && tailStart > firstClusterOffset) {
            val widerStart = (fileLength - reader.maxFallbackScanBytes).coerceAtLeast(firstClusterOffset)
            tailClusters = scanClusters(widerStart, tailStart + 64L, stopAtFirst = false)
        }
        val lastRaw = tailClusters.lastOrNull()?.first ?: return@lazy 1_000.0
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

        val targetTick = (clampedUs.toDouble() / usPerTick).toLong().coerceAtLeast(0L)

        val floor = clusterCache.floorEntry(targetTick)
        val ceil = clusterCache.ceilingEntry(targetTick)
        if (floor != null && (targetTick - floor.key) * usPerTick <= 3_000_000.0) {
            val ptUs = (floor.key * usPerTick).toLong().coerceIn(0L, durationUs)
            return SeekMap.SeekPoints(SeekPoint(ptUs, floor.value))
        }

        var lowOffset = floor?.value ?: firstClusterOffset
        var highOffset = ceil?.value ?: fileLength
        var bestTick = floor?.key ?: 0L
        var bestOffset = floor?.value ?: firstClusterOffset
        var fallbackTick = ceil?.key ?: bestTick
        var fallbackOffset = ceil?.value ?: bestOffset
        var fallbackDiffUs = if (ceil != null) kotlin.math.abs(ceil.key * usPerTick - clampedUs) else Double.MAX_VALUE

        val lowUs = (bestTick * usPerTick)
        val highUs = if (ceil != null) (ceil.key * usPerTick) else durationUs.toDouble()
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

            for ((t, o) in found) {
                val d = kotlin.math.abs(t * usPerTick - clampedUs)
                if (d < fallbackDiffUs) {
                    fallbackDiffUs = d
                    fallbackTick = t
                    fallbackOffset = o
                }
            }

            val below = found.lastOrNull { it.first <= targetTick }
            val above = found.firstOrNull { it.first > targetTick }
            if (below != null) {
                bestTick = below.first
                bestOffset = below.second
                lowOffset = below.second + 4L
            }
            if (above != null) {
                highOffset = minOf(highOffset, above.second)
            }
            val diffUs = kotlin.math.abs(clampedUs - bestTick * usPerTick)
            if (below != null && diffUs <= 3_000_000.0) break
            if (lowOffset >= highOffset) break
            probeOffset = lowOffset + (highOffset - lowOffset) / 2L
        }

        val chosenTick = if (bestTick > 0L || clampedUs < 5_000_000L) bestTick else fallbackTick
        val chosenOffset = if (bestTick > 0L || clampedUs < 5_000_000L) bestOffset else fallbackOffset
        val finalTimeUs = (chosenTick * usPerTick).toLong().coerceIn(0L, durationUs)
        return SeekMap.SeekPoints(SeekPoint(finalTimeUs, chosenOffset))
    }

    private fun scanForwardChunked(start: Long, limit: Long): List<Pair<Long, Long>> {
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

    private fun scanBackwardChunked(end: Long, floor: Long): List<Pair<Long, Long>> {
        var pos = end
        val chunk = reader.scanChunkBytes
        while (pos > floor) {
            val start = maxOf(floor, pos - chunk - 64L)
            val hits = scanClusters(start, pos, stopAtFirst = false)
            if (hits.isNotEmpty()) return hits
            pos -= chunk
        }
        return emptyList()
    }

    private fun scanClusters(start: Long, end: Long, stopAtFirst: Boolean): List<Pair<Long, Long>> {
        if (end <= start) return emptyList()
        val len = minOf(end - start, 8L * 1024L * 1024L).toInt()
        if (len < 16) return emptyList()
        val buf = reader.readRange(start, len)
        val readTotal = buf.size
        if (readTotal < 16) return emptyList()

        val result = mutableListOf<Pair<Long, Long>>()
        var i = 0
        while (i <= readTotal - 16) {
            if (buf[i] == 0x1F.toByte() &&
                buf[i + 1] == 0x43.toByte() &&
                buf[i + 2] == 0xB6.toByte() &&
                buf[i + 3] == 0x75.toByte()
            ) {
                val rawTick = parseClusterTimecode(buf, i + 4, readTotal)
                if (rawTick != null) {
                    val absOffset = start + i
                    clusterCache[rawTick] = absOffset
                    result.add(rawTick to absOffset)
                    if (stopAtFirst) return result
                    i += 12
                    continue
                }
            }
            i++
        }
        return result
    }

    private fun parseClusterTimecode(buf: ByteArray, sizeOffset: Int, limit: Int): Long? {
        val (_, clusterSizeLen) = readEbmlDataSize(buf, sizeOffset, limit) ?: return null
        var cursor = sizeOffset + clusterSizeLen
        val childLimit = minOf(limit, cursor + 64)

        for (childIdx in 0 until 6) {
            if (cursor + 2 >= childLimit) return null
            val (elemId, idLen) = readEbmlElementId(buf, cursor, childLimit) ?: return null
            val sizePos = cursor + idLen
            val (elemSize, sizeLen) = readEbmlDataSize(buf, sizePos, childLimit) ?: return null
            val dataPos = sizePos + sizeLen

            if (elemId == 0xE7L) {
                if (elemSize !in 1L..8L || dataPos + elemSize.toInt() > limit) return null
                var timecode = 0L
                for (b in 0 until elemSize.toInt()) {
                    timecode = (timecode shl 8) or (buf[dataPos + b].toInt() and 0xFF).toLong()
                }
                return timecode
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
        return null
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
