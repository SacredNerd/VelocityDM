package com.velocitydm.core.storage.export

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileOutputStream

/**
 * Storage Access Framework (SAF) helpers.
 *
 * Queries DocumentsContract directly using tree + document URIs so subfolder listing, creation,
 * rename, copy, and delete never accidentally reset child URIs back to the tree root (which
 * `DocumentFile.fromTreeUri(context, childDocUri)` would otherwise do).
 */
object SafDocumentUtils {

    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    const val DEFAULT_VELOCITY_TREE_DOC_ID = "primary:Download/Velocity"

    data class SafChildInfo(
        val documentId: String,
        val documentUri: Uri,
        val displayName: String,
        val isDirectory: Boolean,
        val mimeType: String,
        val sizeBytes: Long,
        val lastModifiedMillis: Long
    )

    class OpenDocumentTreeWithHint : ActivityResultContract<Uri?, Uri?>() {
        override fun createIntent(context: Context, input: Uri?): Intent {
            return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                )
                if (input != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    putExtra(DocumentsContract.EXTRA_INITIAL_URI, input)
                }
            }
        }

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
            if (resultCode != Activity.RESULT_OK) return null
            return intent?.data
        }
    }

    fun defaultVelocityInitialUri(): Uri =
        DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, DEFAULT_VELOCITY_TREE_DOC_ID)

    fun buildExternalDocumentUri(relativePath: String): Uri {
        val clean = relativePath.trim().trim('/')
        val docId = if (clean.isEmpty()) "primary:" else "primary:$clean"
        return DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, docId)
    }

    /**
     * Converts a local external storage path into a `primary:<relative>` ExternalStorage docId.
     */
    fun toExternalDocId(absolutePath: String, externalStorageRootPath: String): String? {
        val normRoot = externalStorageRootPath.trimEnd('/', '\\')
        if (normRoot.isEmpty()) return null
        val normPath = absolutePath.trimEnd('/', '\\')
        return when {
            normPath.equals(normRoot, ignoreCase = true) -> "primary:"
            normPath.startsWith("$normRoot/", ignoreCase = true) -> {
                "primary:${normPath.substring(normRoot.length + 1)}"
            }
            normPath.startsWith("$normRoot\\", ignoreCase = true) -> {
                val rel = normPath.substring(normRoot.length + 1).replace('\\', '/')
                "primary:$rel"
            }
            else -> null
        }
    }

    /**
     * If [targetDocId] lies inside [treeDocId] (inclusive), returns the relative path within the
     * tree (`""` for the tree root itself, or `"sub/file"`), or `null` if outside.
     */
    fun resolveRelativePathWithinTree(treeDocId: String, targetDocId: String): String? {
        val treeVol = treeDocId.substringBefore(':', missingDelimiterValue = "")
        val targetVol = targetDocId.substringBefore(':', missingDelimiterValue = "")
        if (treeVol.isEmpty() || !treeVol.equals(targetVol, ignoreCase = true)) return null

        val treeRel = treeDocId.substringAfter(':', "").trim('/')
        val targetRel = targetDocId.substringAfter(':', "").trim('/')
        if (treeRel.isEmpty()) return targetRel
        if (targetRel.equals(treeRel, ignoreCase = true)) return ""
        if (targetRel.startsWith("$treeRel/", ignoreCase = true)) {
            return targetRel.substring(treeRel.length + 1)
        }
        return null
    }

    fun suggestInitialDocIdForPaths(
        blockedPaths: List<String>,
        externalStorageRootPath: String? = runCatching { Environment.getExternalStorageDirectory().absolutePath }.getOrNull()
    ): String {
        val root = externalStorageRootPath?.trimEnd('/', '\\') ?: return DEFAULT_VELOCITY_TREE_DOC_ID
        for (raw in blockedPaths) {
            val docId = toExternalDocId(raw, root) ?: continue
            val rel = docId.substringAfter(':', "").trim('/')
            if (rel.equals("Download/Velocity", ignoreCase = true) ||
                rel.startsWith("Download/Velocity/", ignoreCase = true)
            ) {
                return DEFAULT_VELOCITY_TREE_DOC_ID
            }
            val segments = rel.split('/').filter { it.isNotBlank() }
            if (segments.isEmpty()) continue
            val firstSeg = segments.first()
            if (firstSeg.equals("Download", ignoreCase = true)) {
                return if (segments.size >= 2) {
                    "primary:Download/${segments[1]}"
                } else {
                    DEFAULT_VELOCITY_TREE_DOC_ID
                }
            }
            if (firstSeg.equals("Android", ignoreCase = true)) {
                return when {
                    segments.size >= 3 && (
                        segments[1].equals("data", ignoreCase = true) ||
                            segments[1].equals("obb", ignoreCase = true)
                        ) -> "primary:Android/${segments[1]}/${segments[2]}"
                    segments.size >= 2 -> "primary:Android/${segments[1]}"
                    else -> "primary:Android"
                }
            }
            return "primary:$firstSeg"
        }
        return DEFAULT_VELOCITY_TREE_DOC_ID
    }

    /**
     * Picks the best initial location hint for `ACTION_OPEN_DOCUMENT_TREE`. Android 11+ blocks
     * selecting top-level `Download` or storage root, so anything under `Download/Velocity` hints
     * `primary:Download/Velocity` directly.
     */
    fun suggestInitialUriForPaths(
        blockedPaths: List<String>,
        externalStorageRootPath: String? = runCatching { Environment.getExternalStorageDirectory().absolutePath }.getOrNull()
    ): Uri = DocumentsContract.buildDocumentUri(
        EXTERNAL_STORAGE_AUTHORITY,
        suggestInitialDocIdForPaths(blockedPaths, externalStorageRootPath)
    )

    enum class SafTreeChildMatchKind {
        DIRECT_GRANTED_TREE,
        DESCENDANT_INTERMEDIATE_DIR
    }

    data class SafTreeChildMatch(
        val childName: String,
        val childRelPath: String,
        val kind: SafTreeChildMatchKind
    )

    fun relativeSubpathFromDocId(docId: String): String {
        return docId.substringAfter(':', docId).trim('/')
    }

    fun isPrimaryExternalTreeDocId(treeDocId: String): Boolean {
        return treeDocId.startsWith("primary:", ignoreCase = true)
    }

    fun matchTreeRelUnderParent(currentRel: String, treeRel: String): SafTreeChildMatch? {
        val cleanCur = currentRel.trim('/')
        val cleanTree = treeRel.trim('/')
        if (cleanTree.isEmpty()) return null
        val remainder = if (cleanCur.isEmpty()) {
            cleanTree
        } else if (cleanTree.startsWith("$cleanCur/", ignoreCase = true)) {
            cleanTree.substring(cleanCur.length + 1).trim('/')
        } else {
            return null
        }
        if (remainder.isEmpty()) return null
        val slashIdx = remainder.indexOf('/')
        return if (slashIdx < 0) {
            SafTreeChildMatch(
                childName = remainder,
                childRelPath = cleanTree,
                kind = SafTreeChildMatchKind.DIRECT_GRANTED_TREE
            )
        } else {
            val seg = remainder.substring(0, slashIdx)
            val childRel = if (cleanCur.isEmpty()) seg else "$cleanCur/$seg"
            SafTreeChildMatch(
                childName = seg,
                childRelPath = childRel,
                kind = SafTreeChildMatchKind.DESCENDANT_INTERMEDIATE_DIR
            )
        }
    }

    fun isDocIdCoveredByTreeDocIds(
        extDocId: String,
        treeDocIds: List<Pair<Uri, String>>
    ): Boolean {
        return treeDocIds.any { (_, treeDocId) ->
            resolveRelativePathWithinTree(treeDocId, extDocId) != null
        }
    }

    fun isRelativePathAncestorOfAnyTree(
        currentRel: String,
        treeDocIds: List<Pair<Uri, String>>
    ): Boolean {
        val cleanCur = currentRel.trim('/')
        return treeDocIds.any { (_, treeDocId) ->
            if (!isPrimaryExternalTreeDocId(treeDocId)) return@any false
            val treeRel = relativeSubpathFromDocId(treeDocId)
            if (treeRel.isEmpty()) return@any false
            if (cleanCur.isEmpty()) true else treeRel.startsWith("$cleanCur/", ignoreCase = true)
        }
    }

    fun getPersistedWritableTreeDocIds(
        context: Context,
        preferredTreeUri: String? = null
    ): List<Pair<Uri, String>> {
        return getPersistedWritableTrees(context, preferredTreeUri).mapNotNull { treeUri ->
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return@mapNotNull null
            treeUri to docId
        }
    }

    fun externalStorageDocIdForFile(file: File): String? {
        @Suppress("DEPRECATION")
        val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull() ?: return null
        val rootCanon = runCatching { extRoot.canonicalPath }.getOrDefault(extRoot.absolutePath)
        val fileCanon = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        return toExternalDocId(fileCanon, rootCanon)
            ?: toExternalDocId(file.absolutePath, extRoot.absolutePath)
    }

    fun effectiveDocumentUri(context: Context, treeUri: Uri, documentUri: Uri): Uri {
        val docId = runCatching {
            if (DocumentsContract.isDocumentUri(context, documentUri)) {
                DocumentsContract.getDocumentId(documentUri)
            } else {
                DocumentsContract.getTreeDocumentId(treeUri)
            }
        }.getOrNull() ?: return documentUri
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
    }

    fun getPersistedWritableTrees(context: Context, preferredTreeUri: String? = null): List<Uri> {
        val ordered = linkedMapOf<String, Uri>()
        fun tryAdd(uri: Uri) {
            val key = uri.toString()
            if (ordered.containsKey(key)) return
            val exists = runCatching {
                val rootId = DocumentsContract.getTreeDocumentId(uri)
                val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(uri, rootId)
                documentExists(context, rootDocUri)
            }.getOrDefault(false)
            if (exists) {
                ordered[key] = uri
            }
        }

        preferredTreeUri?.trim()?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { Uri.parse(raw) }.getOrNull()?.let { parsed ->
                if (hasPersistedWriteOrPreferred(context, parsed)) {
                    tryAdd(parsed)
                }
            }
        }

        runCatching {
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission && it.isWritePermission }
                .sortedByDescending { it.persistedTime }
                .forEach { perm -> tryAdd(perm.uri) }
        }

        return ordered.values.toList()
    }

    private fun hasPersistedWriteOrPreferred(context: Context, uri: Uri): Boolean {
        val persisted = runCatching {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
        }.getOrDefault(false)
        if (persisted) return true
        val doc = runCatching { DocumentFile.fromTreeUri(context, uri) }.getOrNull()
        return doc != null && doc.exists() && doc.canWrite()
    }

    fun takePersistableTreePermission(context: Context, treeUri: Uri): Boolean {
        return runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            true
        }.getOrElse {
            DocumentFile.fromTreeUri(context, treeUri)?.exists() == true
        }
    }

    fun releasePersistedTreePermission(context: Context, treeUri: Uri): Boolean {
        return runCatching {
            context.contentResolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            true
        }.getOrDefault(false)
    }

    fun describeTreeUri(context: Context, treeUri: Uri): String {
        val rootInfo = runCatching {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootDoc = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            queryDocumentInfo(context, rootDoc)?.displayName
        }.getOrNull()
        if (!rootInfo.isNullOrBlank()) return rootInfo
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        return docId?.substringAfterLast(':')?.takeIf { it.isNotBlank() } ?: "Granted Folder"
    }

    fun relativeSubpathForTree(treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return ""
        return docId.substringAfter(':', docId).trim('/')
    }

    fun resolveDocumentInTrees(
        context: Context,
        absolutePath: String,
        preferredTreeUri: String? = null
    ): Pair<Uri, Uri>? {
        val targetFile = File(absolutePath)
        val extDocId = externalStorageDocIdForFile(targetFile) ?: return null
        for (treeUri in getPersistedWritableTrees(context, preferredTreeUri)) {
            val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: continue
            val rel = resolveRelativePathWithinTree(treeDocId, extDocId) ?: continue
            if (rel.isEmpty()) {
                val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
                if (documentExists(context, rootDocUri)) return treeUri to rootDocUri
                continue
            }
            val directDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, "$treeDocId/$rel")
            if (documentExists(context, directDocUri)) {
                return treeUri to directDocUri
            }
            // Fallback traversal handles intermediate folder casing differences
            var curUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            var matched = true
            for (seg in rel.split('/').filter { it.isNotBlank() }) {
                val child = queryChildDocuments(context, treeUri, curUri)
                    .firstOrNull { it.displayName.equals(seg, ignoreCase = true) }
                if (child == null) {
                    matched = false
                    break
                }
                curUri = child.documentUri
            }
            if (matched) return treeUri to curUri
        }
        return null
    }

    fun isPathCoveredByWritableSafTree(
        context: Context,
        absolutePath: String,
        preferredTreeUri: String? = null
    ): Boolean {
        val extDocId = externalStorageDocIdForFile(File(absolutePath)) ?: return false
        return getPersistedWritableTreeDocIds(context, preferredTreeUri).any { (_, treeDocId) ->
            resolveRelativePathWithinTree(treeDocId, extDocId) != null
        }
    }

    fun documentExists(context: Context, docUri: Uri): Boolean {
        return runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null
            )?.use { it.moveToFirst() } ?: false
        }.getOrDefault(false)
    }

    fun queryDocumentInfo(context: Context, docUri: Uri): SafChildInfo? {
        return runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
                ),
                null,
                null,
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                readRow(cursor, docUri)
            }
        }.getOrNull()
    }

    fun queryChildDocuments(context: Context, treeUri: Uri, parentDocUri: Uri): List<SafChildInfo> {
        val parentDocId = runCatching {
            if (DocumentsContract.isDocumentUri(context, parentDocUri)) {
                DocumentsContract.getDocumentId(parentDocUri)
            } else {
                DocumentsContract.getTreeDocumentId(treeUri)
            }
        }.getOrNull() ?: return emptyList()

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val out = mutableListOf<SafChildInfo>()
        runCatching {
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = if (idCol >= 0) cursor.getString(idCol) else null
                    val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                    if (docId.isNullOrBlank() || name.isNullOrBlank()) continue
                    val mime = if (mimeCol >= 0 && !cursor.isNull(mimeCol)) cursor.getString(mimeCol).orEmpty() else ""
                    val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else -1L
                    val mod = if (modCol >= 0 && !cursor.isNull(modCol)) cursor.getLong(modCol) else 0L
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    out.add(
                        SafChildInfo(
                            documentId = docId,
                            documentUri = childUri,
                            displayName = name,
                            isDirectory = isDir,
                            mimeType = mime,
                            sizeBytes = if (isDir) -1L else size,
                            lastModifiedMillis = mod
                        )
                    )
                }
            }
        }
        return out
    }

    private fun readRow(cursor: android.database.Cursor, fallbackUri: Uri): SafChildInfo? {
        val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
        val modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val docId = if (idCol >= 0) cursor.getString(idCol).orEmpty() else ""
        val name = if (nameCol >= 0) cursor.getString(nameCol) else null
        if (name.isNullOrBlank()) return null
        val mime = if (mimeCol >= 0 && !cursor.isNull(mimeCol)) cursor.getString(mimeCol).orEmpty() else ""
        val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else -1L
        val mod = if (modCol >= 0 && !cursor.isNull(modCol)) cursor.getLong(modCol) else 0L
        val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
        return SafChildInfo(
            documentId = docId,
            documentUri = fallbackUri,
            displayName = name,
            isDirectory = isDir,
            mimeType = mime,
            sizeBytes = if (isDir) -1L else size,
            lastModifiedMillis = mod
        )
    }

    fun createDirectory(context: Context, treeUri: Uri, parentDocUri: Uri, displayName: String): Uri? {
        val targetParent = effectiveDocumentUri(context, treeUri, parentDocUri)
        return DocumentsContract.createDocument(
            context.contentResolver,
            targetParent,
            DocumentsContract.Document.MIME_TYPE_DIR,
            displayName
        )
    }

    fun createFile(
        context: Context,
        treeUri: Uri,
        parentDocUri: Uri,
        mimeType: String,
        displayName: String
    ): Uri? {
        val targetParent = effectiveDocumentUri(context, treeUri, parentDocUri)
        return DocumentsContract.createDocument(
            context.contentResolver,
            targetParent,
            mimeType,
            displayName
        )
    }

    fun renameDocument(context: Context, treeUri: Uri, docUri: Uri, newName: String): Uri? {
        val target = effectiveDocumentUri(context, treeUri, docUri)
        return DocumentsContract.renameDocument(context.contentResolver, target, newName)
    }

    fun deleteDocument(context: Context, treeUri: Uri, docUri: Uri): Boolean {
        val target = effectiveDocumentUri(context, treeUri, docUri)
        val deleted = runCatching {
            DocumentsContract.deleteDocument(context.contentResolver, target)
        }.getOrDefault(false)
        if (deleted) return true
        val single = runCatching { DocumentFile.fromSingleUri(context, target) }.getOrNull()
        return single != null && runCatching { single.delete() }.getOrDefault(false)
    }

    fun estimateTreeSizeBytes(context: Context, treeUri: Uri, docUri: Uri): Long {
        val target = effectiveDocumentUri(context, treeUri, docUri)
        val info = queryDocumentInfo(context, target) ?: return 0L
        if (!info.isDirectory) return info.sizeBytes.coerceAtLeast(0L)
        var total = 0L
        val queue = ArrayDeque<Uri>()
        queue.add(target)
        var visited = 0
        while (queue.isNotEmpty() && visited < 4000) {
            val cur = queue.removeFirst()
            for (child in queryChildDocuments(context, treeUri, cur)) {
                visited++
                if (child.isDirectory) {
                    queue.add(child.documentUri)
                } else {
                    total += child.sizeBytes.coerceAtLeast(0L)
                }
            }
        }
        return total
    }

    fun copyDocumentTreeToLocal(context: Context, treeUri: Uri, sourceDirUri: Uri, destDir: File) {
        destDir.mkdirs()
        for (child in queryChildDocuments(context, treeUri, effectiveDocumentUri(context, treeUri, sourceDirUri))) {
            val safeName = StorageExporter.sanitizeFileName(child.displayName, "item")
            val target = File(destDir, safeName)
            if (child.isDirectory) {
                copyDocumentTreeToLocal(context, treeUri, child.documentUri, target)
            } else {
                val unique = StorageExporter.reserveUniqueFile(destDir, safeName)
                try {
                    context.contentResolver.openInputStream(child.documentUri)?.use { input ->
                        FileOutputStream(unique).use { out -> input.copyTo(out, 64 * 1024) }
                    } ?: error("Unable to read SAF file ${child.displayName}")
                } catch (t: Throwable) {
                    runCatching { unique.delete() }
                    throw t
                }
            }
        }
    }

    fun copyLocalToSaf(
        context: Context,
        src: File,
        destTreeUri: Uri,
        destParentDocUri: Uri,
        mimeGuesser: (String) -> String,
        overrideName: String? = null
    ) {
        val rawName = overrideName ?: src.name
        val name = StorageExporter.sanitizeFileName(rawName, "item")
        val targetParent = effectiveDocumentUri(context, destTreeUri, destParentDocUri)
        if (src.isDirectory) {
            val existingSub = queryChildDocuments(context, destTreeUri, targetParent)
                .firstOrNull { it.isDirectory && it.displayName.equals(name, ignoreCase = true) }
                ?.documentUri
            val subDirUri = existingSub
                ?: createDirectory(context, destTreeUri, targetParent, name)
                ?: error("Cannot create SAF directory $name")
            src.listFiles()?.forEach { child ->
                copyLocalToSaf(context, child, destTreeUri, subDirUri, mimeGuesser)
            }
        } else {
            val mime = mimeGuesser(name)
            val createdUri = createFile(context, destTreeUri, targetParent, mime, name)
                ?: error("Cannot create SAF file $name")
            try {
                context.contentResolver.openOutputStream(createdUri)?.use { out ->
                    src.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                } ?: error("Cannot write SAF file $name")
            } catch (t: Throwable) {
                runCatching { deleteDocument(context, destTreeUri, createdUri) }
                throw t
            }
        }
    }

    fun copySafToSaf(
        context: Context,
        srcTreeUri: Uri,
        srcDocUri: Uri,
        destTreeUri: Uri,
        destParentDocUri: Uri,
        mimeGuesser: (String) -> String
    ) {
        val srcEffective = effectiveDocumentUri(context, srcTreeUri, srcDocUri)
        val info = queryDocumentInfo(context, srcEffective)
        val name = StorageExporter.sanitizeFileName(info?.displayName ?: "item", "item")
        val destParent = effectiveDocumentUri(context, destTreeUri, destParentDocUri)
        if (info?.isDirectory == true) {
            val existingSub = queryChildDocuments(context, destTreeUri, destParent)
                .firstOrNull { it.isDirectory && it.displayName.equals(name, ignoreCase = true) }
                ?.documentUri
            val subDirUri = existingSub
                ?: createDirectory(context, destTreeUri, destParent, name)
                ?: error("Cannot create SAF directory $name")
            for (child in queryChildDocuments(context, srcTreeUri, srcEffective)) {
                copySafToSaf(context, srcTreeUri, child.documentUri, destTreeUri, subDirUri, mimeGuesser)
            }
        } else {
            val mime = info?.mimeType?.takeIf { it.isNotBlank() } ?: mimeGuesser(name)
            val createdUri = createFile(context, destTreeUri, destParent, mime, name)
                ?: error("Cannot create SAF file $name")
            try {
                context.contentResolver.openInputStream(srcEffective)?.use { input ->
                    context.contentResolver.openOutputStream(createdUri)?.use { out ->
                        input.copyTo(out, 64 * 1024)
                    } ?: error("Cannot write SAF file $name")
                } ?: error("Cannot read SAF file $name")
            } catch (t: Throwable) {
                runCatching { deleteDocument(context, destTreeUri, createdUri) }
                throw t
            }
        }
    }
}
