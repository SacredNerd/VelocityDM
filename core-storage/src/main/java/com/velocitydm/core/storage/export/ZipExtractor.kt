package com.velocitydm.core.storage.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import javax.inject.Inject
import javax.inject.Singleton

sealed class ZipExtractResult {
    data class Success(
        val outputPath: String,
        val fileCount: Int,
        val primaryUri: String?,
        val primaryFileName: String,
        val extractedTotalBytes: Long,
        val isDirectory: Boolean
    ) : ZipExtractResult()
    data object NeedsPassword : ZipExtractResult()
    data class Error(val message: String) : ZipExtractResult()
}

private data class ExportedZipInfo(
    val outputPath: String,
    val fileCount: Int,
    val primaryUri: String?,
    val primaryFileName: String,
    val extractedTotalBytes: Long,
    val isDirectory: Boolean
)

@Singleton
class ZipExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageExporter: StorageExporter
) {
    suspend fun extractZip(
        uriString: String,
        displayName: String,
        safTreeUri: String?,
        password: String?,
        deleteOriginal: Boolean
    ): ZipExtractResult = withContext(Dispatchers.IO) {
        val tempZip = File.createTempFile("velocity_zip_", ".zip", context.cacheDir)
        val tempOutDir = Files.createTempDirectory(context.cacheDir.toPath(), "velocity_unzip_").toFile()

        try {
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempZip.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: return@withContext ZipExtractResult.Error("Unable to open ZIP file")

            when (val stageError = extractZipToStagingDir(tempZip, tempOutDir, password)) {
                null -> Unit
                else -> return@withContext stageError
            }

            val folderName = sanitizeExtractFolderName(displayName)

            val extractedFiles = tempOutDir.walkTopDown().filter { it.isFile }.toList()
            if (extractedFiles.isEmpty()) {
                return@withContext ZipExtractResult.Error("ZIP archive is empty")
            }

            val exported = if (!safTreeUri.isNullOrBlank()) {
                exportExtractedViaSaf(
                    tempOutDir = tempOutDir,
                    extractedFiles = extractedFiles,
                    folderName = folderName,
                    treeUri = Uri.parse(safTreeUri)
                )
            } else {
                exportExtractedToDownloads(
                    tempOutDir = tempOutDir,
                    extractedFiles = extractedFiles,
                    folderName = folderName
                )
            }

            if (exported.fileCount == 0) {
                return@withContext ZipExtractResult.Error("No files could be extracted")
            }

            if (deleteOriginal) {
                deleteOriginalZip(uri)
            }
            storageExporter.notifyStorageChanged()

            ZipExtractResult.Success(
                outputPath = exported.outputPath,
                fileCount = exported.fileCount,
                primaryUri = exported.primaryUri,
                primaryFileName = exported.primaryFileName,
                extractedTotalBytes = exported.extractedTotalBytes,
                isDirectory = exported.isDirectory
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ZipExtractResult.Error(e.message ?: "Extraction failed")
        } finally {
            runCatching { tempZip.delete() }
            runCatching { tempOutDir.deleteRecursively() }
        }
    }

    private fun exportExtractedViaSaf(
        tempOutDir: File,
        extractedFiles: List<File>,
        folderName: String,
        treeUri: Uri
    ): ExportedZipInfo {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("Unable to open SAF directory: $treeUri")
        val existingTarget = root.findFile(folderName)?.takeIf { it.isDirectory }
        val targetRoot = existingTarget
            ?: root.createDirectory(folderName)
            ?: error("Unable to create SAF folder: $folderName")

        var exportedCount = 0
        var extractedTotalBytes = 0L
        var firstExportedUri: String? = null
        var firstExportedName: String? = null
        val createdDocs = mutableListOf<DocumentFile>()

        try {
            for (file in extractedFiles) {
                val relPath = file.relativeTo(tempOutDir).path.replace(File.separatorChar, '/')
                val segments = relPath.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
                if (segments.isEmpty()) continue

                var currentDir = targetRoot
                for (dirName in segments.dropLast(1)) {
                    val safeDir = StorageExporter.sanitizeFolderName(dirName)
                    currentDir = currentDir.findFile(safeDir)?.takeIf { it.isDirectory }
                        ?: currentDir.createDirectory(safeDir)
                        ?: error("Unable to create SAF subfolder: $safeDir")
                }

                val fileName = StorageExporter.sanitizeFileName(segments.last())
                val mimeType = storageExporter.guessMimeType(fileName)
                val destFile = currentDir.createFile(mimeType, fileName)
                    ?: error("Unable to create SAF file: $fileName")
                createdDocs.add(destFile)

                context.contentResolver.openOutputStream(destFile.uri)?.use { out ->
                    FileInputStream(file).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: error("Failed to write SAF file: $fileName")

                exportedCount++
                extractedTotalBytes += file.length()
                if (exportedCount == 1) {
                    firstExportedUri = destFile.uri.toString()
                    firstExportedName = destFile.name ?: fileName
                }
            }
        } catch (e: Exception) {
            createdDocs.forEach { doc -> runCatching { doc.delete() } }
            if (existingTarget == null) {
                runCatching { targetRoot.delete() }
            }
            throw e
        }

        val isSingleFile = exportedCount == 1
        return ExportedZipInfo(
            outputPath = targetRoot.uri.toString(),
            fileCount = exportedCount,
            primaryUri = if (isSingleFile) firstExportedUri else targetRoot.uri.toString(),
            primaryFileName = if (isSingleFile) (firstExportedName ?: folderName) else folderName,
            extractedTotalBytes = extractedTotalBytes,
            isDirectory = !isSingleFile
        )
    }

    private fun exportExtractedToDownloads(
        tempOutDir: File,
        extractedFiles: List<File>,
        folderName: String
    ): ExportedZipInfo {
        var exportedCount = 0
        var extractedTotalBytes = 0L
        var firstExportedUri: String? = null
        var firstExportedName: String? = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val baseRelPath = "${Environment.DIRECTORY_DOWNLOADS}/Velocity/$folderName"
            val createdUris = mutableListOf<Uri>()

            try {
                for (file in extractedFiles) {
                    val rawRelParent = file.relativeTo(tempOutDir).parent?.replace(File.separatorChar, '/')
                    val relParent = StorageExporter.sanitizeRelativeSubdir(rawRelParent)
                    val relPath = if (relParent.isNullOrBlank()) baseRelPath else "$baseRelPath/$relParent"
                    val safeName = StorageExporter.sanitizeFileName(file.name)
                    val mimeType = storageExporter.guessMimeType(safeName)

                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                        if (mimeType != "application/octet-stream") {
                            put(MediaStore.Downloads.MIME_TYPE, mimeType)
                        }
                        put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }

                    val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: error("MediaStore insert failed for $safeName")
                    createdUris.add(itemUri)

                    resolver.openOutputStream(itemUri)?.use { out ->
                        FileInputStream(file).use { input ->
                            input.copyTo(out, bufferSize = 64 * 1024)
                        }
                    } ?: error("Failed to write MediaStore file $safeName")

                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(itemUri, values, null, null)
                    exportedCount++
                    extractedTotalBytes += file.length()
                    if (exportedCount == 1) {
                        firstExportedUri = itemUri.toString()
                        firstExportedName = safeName
                    }
                }
            } catch (e: Exception) {
                createdUris.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
                throw e
            }

            val isSingleFile = exportedCount == 1
            val folderUri = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:Download/Velocity/$folderName"
            ).toString()
            return ExportedZipInfo(
                outputPath = "Download/Velocity/$folderName",
                fileCount = exportedCount,
                primaryUri = if (isSingleFile) firstExportedUri else folderUri,
                primaryFileName = if (isSingleFile) (firstExportedName ?: folderName) else folderName,
                extractedTotalBytes = extractedTotalBytes,
                isDirectory = !isSingleFile
            )
        } else {
            @Suppress("DEPRECATION")
            val destRoot = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Velocity/$folderName"
            )
            val result = exportStagingFilesToLocalDir(tempOutDir, extractedFiles, destRoot, folderName)
            return ExportedZipInfo(
                outputPath = result.outputPath,
                fileCount = result.fileCount,
                primaryUri = result.firstFile?.let { Uri.fromFile(it).toString() } ?: Uri.fromFile(destRoot).toString(),
                primaryFileName = if (result.fileCount == 1) (result.firstFile?.name ?: folderName) else folderName,
                extractedTotalBytes = result.extractedTotalBytes,
                isDirectory = result.fileCount != 1
            )
        }
    }

    internal data class LocalDirExportSummary(
        val outputPath: String,
        val fileCount: Int,
        val firstFile: File?,
        val extractedTotalBytes: Long
    )

    internal companion object {
        private val WINDOWS_DRIVE_PREFIX = Regex("""^[A-Za-z]:.*""")

        internal fun sanitizeExtractFolderName(
            displayName: String,
            fallbackSuffix: String = System.currentTimeMillis().toString()
        ): String {
            val leaf = displayName.substringAfterLast('/').substringAfterLast('\\')
            val stripped = if (leaf.endsWith(".zip", ignoreCase = true)) {
                leaf.dropLast(4)
            } else {
                leaf
            }
            return StorageExporter.sanitizeFolderName(
                raw = stripped,
                fallback = "extracted_$fallbackSuffix"
            )
        }

        internal fun isSafeZipEntryName(entryName: String): Boolean {
            if (entryName.isBlank() || entryName.contains('\u0000')) return false
            val normalized = entryName.replace('\\', '/')
            if (normalized.startsWith("/") || WINDOWS_DRIVE_PREFIX.matches(normalized)) return false
            val segments = normalized.split('/')
            return segments.none { it == ".." }
        }

        internal fun validateZipEntries(zipFile: ZipFile, destDir: File) {
            val destCanonical = destDir.canonicalFile
            val destPrefix = destCanonical.path.let {
                if (it.endsWith(File.separator)) it else it + File.separator
            }
            for (header in zipFile.fileHeaders) {
                val rawName = header.fileName.orEmpty()
                if (!isSafeZipEntryName(rawName)) {
                    throw SecurityException("Unsafe ZIP entry path: $rawName")
                }
                val normalized = rawName.replace('\\', '/').trimEnd('/')
                if (normalized.isEmpty() || normalized == ".") continue
                val targetCanonical = File(destCanonical, normalized).canonicalFile
                if (targetCanonical != destCanonical && !targetCanonical.path.startsWith(destPrefix)) {
                    throw SecurityException("ZIP entry escapes destination directory: $rawName")
                }
            }
        }

        internal fun extractZipToStagingDir(
            sourceZip: File,
            tempOutDir: File,
            password: String?
        ): ZipExtractResult? {
            return try {
                val zipFile = ZipFile(sourceZip)
                if (!zipFile.isValidZipFile) {
                    return ZipExtractResult.Error("Invalid or corrupt ZIP archive")
                }
                validateZipEntries(zipFile, tempOutDir)
                if (zipFile.isEncrypted && password.isNullOrEmpty()) {
                    return ZipExtractResult.NeedsPassword
                }
                if (!password.isNullOrEmpty()) {
                    zipFile.setPassword(password.toCharArray())
                }
                zipFile.extractAll(tempOutDir.absolutePath)

                // Post-extract containment verification
                val destCanonical = tempOutDir.canonicalFile
                val destPrefix = destCanonical.path.let {
                    if (it.endsWith(File.separator)) it else it + File.separator
                }
                tempOutDir.walkTopDown().forEach { entry ->
                    val canonical = entry.canonicalFile
                    if (canonical != destCanonical && !canonical.path.startsWith(destPrefix)) {
                        throw SecurityException("Extracted entry escaped target directory: ${entry.name}")
                    }
                }
                null
            } catch (e: SecurityException) {
                runCatching { tempOutDir.deleteRecursively() }
                ZipExtractResult.Error(e.message ?: "Unsafe ZIP entry path")
            } catch (e: ZipException) {
                if (e.type == ZipException.Type.WRONG_PASSWORD ||
                    e.message?.contains("password", ignoreCase = true) == true
                ) {
                    ZipExtractResult.NeedsPassword
                } else {
                    ZipExtractResult.Error(e.message ?: "Extraction failed")
                }
            }
        }

        internal fun exportStagingFilesToLocalDir(
            tempOutDir: File,
            extractedFiles: List<File>,
            destRoot: File,
            folderName: String
        ): LocalDirExportSummary {
            if (!destRoot.exists()) {
                check(destRoot.mkdirs() || destRoot.exists()) {
                    "Unable to create destination directory: ${destRoot.absolutePath}"
                }
            }
            var exportedCount = 0
            var extractedTotalBytes = 0L
            var firstFile: File? = null
            val createdFiles = mutableListOf<File>()

            try {
                for (file in extractedFiles) {
                    val rawRelParent = file.relativeTo(tempOutDir).parent?.replace(File.separatorChar, '/')
                    val relParent = StorageExporter.sanitizeRelativeSubdir(rawRelParent)
                    val targetDir = if (relParent.isNullOrBlank()) destRoot else File(destRoot, relParent)
                    val dest = StorageExporter.exportFileToDirectory(file, targetDir, file.name)
                    createdFiles.add(dest)
                    exportedCount++
                    extractedTotalBytes += file.length()
                    if (exportedCount == 1) {
                        firstFile = dest
                    }
                }
            } catch (e: Exception) {
                createdFiles.forEach { f -> runCatching { f.delete() } }
                throw e
            }

            return LocalDirExportSummary(
                outputPath = destRoot.absolutePath,
                fileCount = exportedCount,
                firstFile = firstFile,
                extractedTotalBytes = extractedTotalBytes
            )
        }

        /**
         * Pure-JVM entry point for extracting a ZIP file into [destRootDir]/[sanitizedFolderName].
         */
        internal fun extractZipToDirectory(
            sourceZip: File,
            destParentDir: File,
            displayName: String = sourceZip.name,
            password: String? = null
        ): ZipExtractResult {
            val tempOutDir = Files.createTempDirectory("velocity_unzip_test_").toFile()
            return try {
                when (val stageError = extractZipToStagingDir(sourceZip, tempOutDir, password)) {
                    null -> Unit
                    else -> return stageError
                }
                val extractedFiles = tempOutDir.walkTopDown().filter { it.isFile }.toList()
                if (extractedFiles.isEmpty()) {
                    return ZipExtractResult.Error("ZIP archive is empty")
                }
                val folderName = sanitizeExtractFolderName(displayName)
                val destRoot = File(destParentDir, folderName)
                val summary = exportStagingFilesToLocalDir(tempOutDir, extractedFiles, destRoot, folderName)
                if (summary.fileCount == 0) {
                    return ZipExtractResult.Error("No files could be extracted")
                }
                ZipExtractResult.Success(
                    outputPath = summary.outputPath,
                    fileCount = summary.fileCount,
                    primaryUri = summary.firstFile?.toURI()?.toString(),
                    primaryFileName = if (summary.fileCount == 1) {
                        summary.firstFile?.name ?: folderName
                    } else {
                        folderName
                    },
                    extractedTotalBytes = summary.extractedTotalBytes,
                    isDirectory = summary.fileCount != 1
                )
            } catch (e: Exception) {
                ZipExtractResult.Error(e.message ?: "Extraction failed")
            } finally {
                runCatching { tempOutDir.deleteRecursively() }
            }
        }
    }

    private fun deleteOriginalZip(uri: Uri) {
        runCatching {
            if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() }
            } else {
                val doc = DocumentFile.fromSingleUri(context, uri)
                if (doc == null || !doc.delete()) {
                    context.contentResolver.delete(uri, null, null)
                }
            }
        }
    }
}
