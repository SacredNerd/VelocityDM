package com.velocitydm.engine.aria2

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class TorrentFileInfo(
    val index: Int,
    val path: String,
    val length: Long,
    val completedLength: Long,
    val selected: Boolean
)

data class Aria2TaskStatus(
    val gid: String,
    val status: String, // active, waiting, paused, error, complete, removed
    val totalLength: Long,
    val completedLength: Long,
    val downloadSpeed: Long,
    val connections: Int,
    val filePath: String?,
    val errorMessage: String?,
    val followedBy: List<String> = emptyList(),
    val torrentName: String? = null,
    val filePaths: List<String> = emptyList(),
    val numSeeders: Int = 0,
    val dir: String? = null,
    val infoHash: String? = null
) {
    val isMetadataOnly: Boolean
        get() = followedBy.isNotEmpty() ||
            filePath?.substringAfterLast('/')?.startsWith("[METADATA]") == true
}

@Singleton
class Aria2RpcClient internal constructor(
    private val rpcSecretProvider: () -> String,
    private val endpoint: String,
    private val client: OkHttpClient = defaultClient()
) {
    @Inject
    constructor(processManager: Aria2ProcessManager) : this(
        rpcSecretProvider = { processManager.rpcSecret },
        endpoint = "http://127.0.0.1:${Aria2ProcessManager.RPC_PORT}/jsonrpc"
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val idCounter = AtomicLong(1L)
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun addUri(
        url: String,
        dir: String,
        outFileName: String?,
        headers: Map<String, String>,
        maxConnections: Int,
        proxyUrl: String?,
        isTorrentOrMagnet: Boolean = MagnetUtils.isMagnetUri(url),
        selectedFileIndices: String? = null,
        btMetadataOnly: Boolean = false,
        disablePex: Boolean = false,
        btSequential: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val uris = buildJsonArray { add(JsonPrimitive(url)) }
            val options = buildJsonObject {
                put("dir", JsonPrimitive(dir))
                if (isTorrentOrMagnet) {
                    put("follow-torrent", JsonPrimitive(if (btMetadataOnly) "false" else "true"))
                    put("seed-time", JsonPrimitive("0"))
                    put("bt-remove-unselected-file", JsonPrimitive("true"))
                    put("bt-exclude-tracker", JsonPrimitive("*"))
                    put("bt-tracker", JsonPrimitive(com.velocitydm.engine.netmerge.TorrentNetMergeRelay.TRACKER_URL))
                    put("bt-max-peers", JsonPrimitive("250"))
                    put("bt-request-peer-speed-limit", JsonPrimitive("50M"))
                    put(
                        "bt-prioritize-piece",
                        JsonPrimitive(if (btSequential) "head=512M" else "head,tail")
                    )
                    if (disablePex && !btMetadataOnly) {
                        put("enable-peer-exchange", JsonPrimitive("false"))
                    }
                    if (btMetadataOnly) {
                        put("bt-metadata-only", JsonPrimitive("true"))
                        put("bt-save-metadata", JsonPrimitive("false"))
                    }
                    if (!selectedFileIndices.isNullOrBlank()) {
                        put("select-file", JsonPrimitive(selectedFileIndices))
                    }
                    if (!MagnetUtils.isMagnetUri(url)) {
                        val sanitizedHeaders = headers.entries.mapNotNull { (rawKey, rawVal) ->
                            val k = sanitizeHeaderPart(rawKey).trim()
                            val v = sanitizeHeaderPart(rawVal).trim()
                            if (k.isNotEmpty()) "$k: $v" else null
                        }
                        if (sanitizedHeaders.isNotEmpty()) {
                            put("header", buildJsonArray {
                                sanitizedHeaders.forEach { add(JsonPrimitive(it)) }
                            })
                        }
                    }
                    if (!proxyUrl.isNullOrBlank()) {
                        put("all-proxy", JsonPrimitive(proxyUrl))
                    }
                } else {
                    if (!outFileName.isNullOrBlank()) {
                        put("out", JsonPrimitive(outFileName))
                    }
                    put("max-connection-per-server", JsonPrimitive(maxConnections.coerceIn(1, 16).toString()))
                    put("split", JsonPrimitive(maxConnections.coerceIn(1, 16).toString()))
                    if (!proxyUrl.isNullOrBlank()) {
                        put("all-proxy", JsonPrimitive(proxyUrl))
                    }
                    val sanitizedHeaders = headers.entries.mapNotNull { (rawKey, rawVal) ->
                        val k = sanitizeHeaderPart(rawKey).trim()
                        val v = sanitizeHeaderPart(rawVal).trim()
                        if (k.isNotEmpty()) "$k: $v" else null
                    }
                    if (sanitizedHeaders.isNotEmpty()) {
                        put("header", buildJsonArray {
                            sanitizedHeaders.forEach { add(JsonPrimitive(it)) }
                        })
                    }
                }
            }
            val result = call("aria2.addUri", listOf(uris, options))
            (result as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: error("Missing GID in aria2.addUri response")
        }
    }

    suspend fun addTorrent(
        torrentBytes: ByteArray,
        dir: String,
        maxConnections: Int,
        proxyUrl: String?,
        selectedFileIndices: String? = null,
        btSequential: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val encoded = Base64.getEncoder().encodeToString(torrentBytes)
            val options = buildJsonObject {
                put("dir", JsonPrimitive(dir))
                put("seed-time", JsonPrimitive("0"))
                put("follow-torrent", JsonPrimitive("true"))
                put("bt-remove-unselected-file", JsonPrimitive("true"))
                put("bt-exclude-tracker", JsonPrimitive("*"))
                put("bt-tracker", JsonPrimitive(com.velocitydm.engine.netmerge.TorrentNetMergeRelay.TRACKER_URL))
                put("bt-max-peers", JsonPrimitive("250"))
                put("bt-request-peer-speed-limit", JsonPrimitive("50M"))
                put(
                    "bt-prioritize-piece",
                    JsonPrimitive(if (btSequential) "head=512M" else "head,tail")
                )
                if (!selectedFileIndices.isNullOrBlank()) {
                    put("select-file", JsonPrimitive(selectedFileIndices))
                }
                if (!proxyUrl.isNullOrBlank()) {
                    put("all-proxy", JsonPrimitive(proxyUrl))
                }
            }
            val result = call("aria2.addTorrent", listOf(JsonPrimitive(encoded), buildJsonArray {}, options))
            (result as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: error("Missing GID in aria2.addTorrent response")
        }
    }

    suspend fun getFiles(gid: String): List<TorrentFileInfo> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val result = call("aria2.getFiles", listOf(JsonPrimitive(gid)))
            (result as? JsonArray)?.let(::parseTorrentFiles) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun changeOption(gid: String, options: Map<String, String>): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val optObj = buildJsonObject {
                options.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
            }
            call("aria2.changeOption", listOf(JsonPrimitive(gid), optObj))
            Unit
        }
    }

    suspend fun changeGlobalOption(options: Map<String, String>): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val optObj = buildJsonObject {
                options.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
            }
            call("aria2.changeGlobalOption", listOf(optObj))
            Unit
        }
    }

    suspend fun pause(gid: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            call("aria2.forcePause", listOf(JsonPrimitive(gid)))
            Unit
        }
    }

    suspend fun unpause(gid: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            call("aria2.unpause", listOf(JsonPrimitive(gid)))
            Unit
        }
    }

    suspend fun saveSession(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            call("aria2.saveSession", emptyList())
            Unit
        }
    }

    suspend fun remove(gid: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            runCatchingCancellable { call("aria2.forceRemove", listOf(JsonPrimitive(gid))) }
            runCatchingCancellable { call("aria2.removeDownloadResult", listOf(JsonPrimitive(gid))) }
            Unit
        }
    }

    suspend fun tellStatus(gid: String): Aria2TaskStatus? = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val result = call("aria2.tellStatus", listOf(JsonPrimitive(gid)))
            (result as? JsonObject)?.let(::parseTask)
        }.getOrNull()
    }

    suspend fun tellActive(): List<Aria2TaskStatus> = tellList("aria2.tellActive")

    suspend fun tellWaiting(offset: Int = 0, num: Int = 50): List<Aria2TaskStatus> =
        tellList("aria2.tellWaiting", listOf(JsonPrimitive(offset), JsonPrimitive(num)))

    suspend fun tellStopped(offset: Int = 0, num: Int = 50): List<Aria2TaskStatus> =
        tellList("aria2.tellStopped", listOf(JsonPrimitive(offset), JsonPrimitive(num)))

    private suspend fun tellList(
        method: String,
        extraParams: List<JsonElement> = emptyList()
    ): List<Aria2TaskStatus> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val result = call(method, extraParams)
            (result as? JsonArray)
                ?.mapNotNull { elem -> (elem as? JsonObject)?.let(::parseTask) }
                ?: emptyList()
        }.getOrDefault(emptyList())
    }

    internal fun parseTask(obj: JsonObject): Aria2TaskStatus = parseTaskStatus(obj)

    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()

        internal fun parseTorrentFiles(filesArray: JsonArray): List<TorrentFileInfo> {
            return filesArray.mapIndexedNotNull { idx, elem ->
                val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
                val index = (obj["index"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: (idx + 1)
                val path = (obj["path"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: return@mapIndexedNotNull null
                val length = (obj["length"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val completed = (obj["completedLength"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val selected = (obj["selected"] as? JsonPrimitive)?.contentOrNull != "false"
                TorrentFileInfo(
                    index = index,
                    path = path,
                    length = length,
                    completedLength = completed,
                    selected = selected
                )
            }
        }

        internal fun parseTaskStatus(obj: JsonObject): Aria2TaskStatus {
            val files = obj["files"] as? JsonArray
            val allPaths = files?.mapNotNull { entry ->
                val fileObj = entry as? JsonObject ?: return@mapNotNull null
                val selected = (fileObj["selected"] as? JsonPrimitive)?.contentOrNull != "false"
                val path = (fileObj["path"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                if (selected) path else null
            }.orEmpty()
            val firstPath = allPaths.firstOrNull()
            val followedBy = (obj["followedBy"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { gid -> gid.isNotBlank() } }
                .orEmpty()
            val torrentName = (((obj["bittorrent"] as? JsonObject)
                ?.get("info") as? JsonObject)
                ?.get("name") as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() }
            val numSeeders = (obj["numSeeders"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val dir = (obj["dir"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            val infoHash = (obj["infoHash"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            val rawErr = (obj["errorMessage"] as? JsonPrimitive)?.contentOrNull
            val errCode = (obj["errorCode"] as? JsonPrimitive)?.contentOrNull
            val resolvedError = rawErr?.takeIf { it.isNotBlank() }
                ?: errCode?.takeIf { it.isNotBlank() && it != "0" }?.let { "aria2 error code $it" }
            return Aria2TaskStatus(
                gid = (obj["gid"] as? JsonPrimitive)?.contentOrNull ?: "",
                status = (obj["status"] as? JsonPrimitive)?.contentOrNull ?: "unknown",
                totalLength = (obj["totalLength"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                completedLength = (obj["completedLength"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                downloadSpeed = (obj["downloadSpeed"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                connections = (obj["connections"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                filePath = firstPath,
                errorMessage = resolvedError,
                followedBy = followedBy,
                torrentName = torrentName,
                filePaths = allPaths,
                numSeeders = numSeeders,
                dir = dir,
                infoHash = infoHash
            )
        }

        private fun sanitizeHeaderPart(raw: String): String =
            raw.replace(Regex("[\r\n\u0000]"), "")
    }

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private suspend fun call(method: String, params: List<JsonElement>): JsonElement {
        currentCoroutineContext().ensureActive()
        val payload = buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("id", JsonPrimitive(idCounter.getAndIncrement().toString()))
            put("method", JsonPrimitive(method))
            put("params", JsonArray(listOf(JsonPrimitive("token:${rpcSecretProvider()}")) + params))
        }
        val request = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(mediaType))
            .build()

        val okCall = client.newCall(request)
        val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                okCall.cancel()
            }
        }
        try {
            okCall.execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    error("HTTP ${response.code}: $body")
                }
                val parsed = json.parseToJsonElement(body) as? JsonObject
                    ?: error("Malformed aria2 JSON-RPC response")
                val err = parsed["error"]
                if (err != null && err !is JsonNull) {
                    val errObj = err as? JsonObject
                    val code = (errObj?.get("code") as? JsonPrimitive)?.contentOrNull
                    val msg = (errObj?.get("message") as? JsonPrimitive)?.contentOrNull
                    val detail = when {
                        code != null && msg != null -> "code=$code, message=$msg"
                        msg != null -> msg
                        else -> err.toString()
                    }
                    error("aria2 RPC error: $detail")
                }
                return parsed["result"] ?: JsonNull
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            completionHandle?.dispose()
        }
    }
}
