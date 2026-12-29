package com.velocitydm.engine.aria2

import android.content.Context
import android.util.Log
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.engine.netmerge.TorrentNetMergeRelay
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class Aria2ProcessManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageExporter: StorageExporter
) {
    companion object {
        private const val TAG = "Aria2ProcessManager"
        const val RPC_PORT = 6800
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var process: Process? = null

    val rpcSecret: String = UUID.randomUUID().toString().replace("-", "")

    @Synchronized
    fun ensureStarted(
        maxConnections: Int = 16,
        torrentSequential: Boolean = false,
        globalSpeedLimitKbps: Int = 0
    ): Boolean {
        if (process?.isAlive == true) return true

        val nativeDir = context.applicationInfo.nativeLibraryDir
        val binary = File(nativeDir, "libaria2c.so")
        if (!binary.exists()) {
            Log.e(TAG, "libaria2c.so not found in $nativeDir")
            return false
        }

        val stagingDir = storageExporter.getStagingDir().absolutePath
        val sessionFile = File(context.filesDir, "aria2.session").apply {
            if (!exists()) createNewFile()
        }
        pruneOrphanedSessionEntries(sessionFile)
        val dhtFile = File(context.filesDir, "dht.dat")
        val dht6File = File(context.filesDir, "dht6.dat")

        val basePackages = File(context.noBackupFilesDir, "youtubedl-android/packages")
        val aria2LibDir = File(basePackages, "aria2c/usr/lib")
        val aria2Zlib = File(aria2LibDir, "libz.so.1")
        if (!aria2LibDir.exists() || !aria2Zlib.exists()) {
            runCatching { com.yausername.aria2c.Aria2c.getInstance().init(context) }
        }
        // Wait briefly if extraction is still in progress
        var waitMs = 0
        while (!aria2Zlib.exists() && waitMs < 4000) {
            try {
                Thread.sleep(200)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
            waitMs += 200
        }

        val cmd = listOf(
            binary.absolutePath,
            "--enable-rpc",
            "--rpc-listen-all=false",
            "--rpc-listen-port=$RPC_PORT",
            "--rpc-secret=$rpcSecret",
            "--max-concurrent-downloads=5",
            "--max-overall-download-limit=${if (globalSpeedLimitKbps > 0) "${globalSpeedLimitKbps}K" else "0"}",
            "--max-connection-per-server=${maxConnections.coerceIn(1, 16)}",
            "--split=${maxConnections.coerceIn(1, 16)}",
            "--min-split-size=1M",
            "--piece-length=1M",
            "--disk-cache=64M",
            "--socket-recv-buffer-size=2M",
            "--file-allocation=none",
            "--max-tries=0",
            "--retry-wait=3",
            "--continue=true",
            "--check-integrity=true",
            "--bt-hash-check-seed=true",
            "--auto-file-renaming=false",
            "--check-certificate=false",
            "--allow-overwrite=true",
            "--enable-dht=true",
            "--enable-dht6=true",
            "--dht-file-path=${dhtFile.absolutePath}",
            "--dht-file-path6=${dht6File.absolutePath}",
            "--dht-entry-point=dht.transmissionbt.com:6881",
            "--dht-entry-point6=dht.transmissionbt.com:6881",
            "--bt-enable-lpd=true",
            "--enable-peer-exchange=true",
            "--bt-save-metadata=true",
            "--bt-load-saved-metadata=true",
            "--bt-max-peers=250",
            "--bt-max-open-files=100",
            "--bt-request-peer-speed-limit=80M",
            "--bt-tracker-connect-timeout=6",
            "--bt-tracker-timeout=6",
            "--bt-tracker-interval=10",
            "--bt-min-crypto-level=plain",
            "--bt-require-crypto=false",
            "--bt-prioritize-piece=${if (torrentSequential) "head=512M" else "head,tail"}",
            "--bt-remove-unselected-file=true",
            "--bt-exclude-tracker=*",
            "--bt-tracker=${TorrentNetMergeRelay.TRACKER_URL}",
            "--no-proxy=127.0.0.1,localhost",
            "--listen-port=6881-6999",
            "--dht-listen-port=6881-6999",
            "--follow-torrent=true",
            "--seed-time=0",
            "--dir=$stagingDir",
            "--input-file=${sessionFile.absolutePath}",
            "--save-session=${sessionFile.absolutePath}",
            "--save-session-interval=5"
        )

        return try {
            val ldPaths = listOfNotNull(
                aria2LibDir.takeIf { it.exists() }?.absolutePath,
                File(basePackages, "python/usr/lib").takeIf { it.exists() }?.absolutePath,
                File(basePackages, "ffmpeg/usr/lib").takeIf { it.exists() }?.absolutePath,
                nativeDir
            ).joinToString(":")

            val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            pb.environment()["LD_LIBRARY_PATH"] = ldPaths
            val proc = pb.start()
            runCatching { proc.outputStream.close() }
            process = proc
            scope.launch {
                runCatching {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line -> Log.d(TAG, line) }
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start aria2c", e)
            false
        }
    }

    @Synchronized
    fun stop() {
        val proc = process ?: return
        process = null
        runCatching {
            proc.destroy()
            val exited = runCatching { proc.waitFor(1500, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            if (!exited && proc.isAlive) {
                proc.destroyForcibly()
                runCatching { proc.waitFor(500, TimeUnit.MILLISECONDS) }
            }
        }
        runCatching { proc.outputStream.close() }
        runCatching { proc.inputStream.close() }
        runCatching { proc.errorStream.close() }
    }

    fun isRunning(): Boolean = process?.isAlive == true

    private fun pruneOrphanedSessionEntries(sessionFile: File) {
        runCatching {
            if (!sessionFile.exists() || sessionFile.length() == 0L) return
            val lines = sessionFile.readLines()
            if (lines.isEmpty()) return

            val keptBlocks = mutableListOf<List<String>>()
            val seenDirs = HashSet<String>()
            val seenHashes = HashSet<String>()
            val hashRegex = Regex("xt=urn:btih:([A-Za-z0-9=]{32,40})", RegexOption.IGNORE_CASE)
            var current = mutableListOf<String>()

            fun flushBlock() {
                if (current.isEmpty()) return
                val header = current.first()
                val infoHash = MagnetUtils.extractInfoHashHex(header)
                    ?: hashRegex.find(header)?.groupValues?.getOrNull(1)?.lowercase()
                val dirLine = current.firstOrNull { it.trimStart().startsWith("dir=") }
                val dirPath = dirLine?.substringAfter("dir=")?.trim()
                val isOrphanTorrent = dirPath != null &&
                    dirPath.contains("/staging/torrent_") &&
                    !File(dirPath).exists()
                val isDuplicateDir = dirPath != null &&
                    dirPath.contains("/staging/torrent_") &&
                    !seenDirs.add(dirPath)
                val isDuplicateHash = infoHash != null && !seenHashes.add(infoHash)
                if (!isOrphanTorrent && !isDuplicateDir && !isDuplicateHash) {
                    keptBlocks.add(current.toList())
                }
                current = mutableListOf()
            }

            for (line in lines) {
                if (line.isBlank()) continue
                if (!line.startsWith(" ") && !line.startsWith("\t")) {
                    flushBlock()
                }
                current.add(line)
            }
            flushBlock()

            val rewritten = keptBlocks.flatten().joinToString("\n").let {
                if (it.isEmpty()) "" else "$it\n"
            }
            val tmpFile = File(sessionFile.parentFile, "${sessionFile.name}.tmp")
            tmpFile.writeText(rewritten)
            if (!tmpFile.renameTo(sessionFile)) {
                sessionFile.writeText(rewritten)
                tmpFile.delete()
            }
        }
    }
}
