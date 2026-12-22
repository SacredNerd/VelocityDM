package com.velocitydm.feature.filemanager.data

import android.content.Context
import android.net.Uri
import com.github.junrar.Archive as RarArchive
import com.github.junrar.exception.UnsupportedRarV5Exception
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

data class ArchiveChildEntry(
    val name: String,
    val fullEntryPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val isEncrypted: Boolean = false
)

class ArchivePasswordException(val wrongPassword: Boolean) : Exception(
    if (wrongPassword) "Incorrect archive password" else "Archive is password protected"
)

object ArchiveBrowserHelper {

    suspend fun listChildren(
        archiveFile: File,
        archiveName: String,
        parentDir: String,
        password: String?
    ): Result<List<ArchiveChildEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val ext = FileTypeClassifier.extensionOf(archiveName)
            when (ext) {
                "zip", "cbz", "jar", "apk", "xapk" -> listZipChildren(archiveFile, parentDir, password)
                "tar" -> withTarStream(archiveFile, isGzip = false) { listTarChildren(it, parentDir) }
                "tgz" -> withTarStream(archiveFile, isGzip = true) { listTarChildren(it, parentDir) }
                "gz" -> {
                    val innerName = safeGzInnerName(archiveName)
                    if (innerName.endsWith(".tar", ignoreCase = true)) {
                        withTarStream(archiveFile, isGzip = true) { listTarChildren(it, parentDir) }
                    } else if (parentDir.isEmpty()) {
                        listOf(
                            ArchiveChildEntry(
                                name = innerName,
                                fullEntryPath = innerName,
                                isDirectory = false,
                                sizeBytes = -1L,
                                lastModifiedMillis = archiveFile.lastModified()
                            )
                        )
                    } else {
                        emptyList()
                    }
                }
                "7z" -> listSevenZChildren(archiveFile, parentDir, password)
                "rar" -> listRarChildren(archiveFile, parentDir, password)
                else -> error("Unsupported archive format: .$ext")
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    private fun listZipChildren(
        archiveFile: File,
        parentDir: String,
        password: String?
    ): List<ArchiveChildEntry> {
        return ZipFile(archiveFile).use { zip ->
            if (!password.isNullOrEmpty()) {
                zip.setPassword(password.toCharArray())
            }
            val headers = try {
                zip.fileHeaders
            } catch (e: ZipException) {
                if (e.type == ZipException.Type.WRONG_PASSWORD) {
                    throw ArchivePasswordException(wrongPassword = password != null)
                }
                throw e
            }

            val normalizedParent = parentDir.replace('\\', '/').trim('/')
            val prefix = if (normalizedParent.isEmpty()) "" else "$normalizedParent/"

            val directDirs = linkedMapOf<String, ArchiveChildEntry>()
            val directFiles = linkedMapOf<String, ArchiveChildEntry>()

            for (header in headers) {
                val rawName = header.fileName.replace('\\', '/').trimStart('/')
                if (rawName.isEmpty() || !isSafeRelativeEntryPath(rawName)) continue
                if (!rawName.startsWith(prefix)) continue
                val remainder = rawName.removePrefix(prefix)
                if (remainder.isEmpty()) continue

                val slashIdx = remainder.indexOf('/')
                if (slashIdx >= 0) {
                    val dirName = remainder.substring(0, slashIdx)
                    if (dirName.isNotEmpty() && dirName != "." && dirName != "..") {
                        val dirPath = if (prefix.isEmpty()) dirName else "$prefix$dirName"
                        directDirs.putIfAbsent(
                            dirPath,
                            ArchiveChildEntry(
                                name = dirName,
                                fullEntryPath = dirPath,
                                isDirectory = true,
                                sizeBytes = 0L,
                                lastModifiedMillis = header.lastModifiedTimeEpoch,
                                isEncrypted = header.isEncrypted
                            )
                        )
                    }
                } else if (!header.isDirectory) {
                    val filePath = if (prefix.isEmpty()) remainder else "$prefix$remainder"
                    directFiles[filePath] = ArchiveChildEntry(
                        name = remainder,
                        fullEntryPath = filePath,
                        isDirectory = false,
                        sizeBytes = header.uncompressedSize,
                        lastModifiedMillis = header.lastModifiedTimeEpoch,
                        isEncrypted = header.isEncrypted
                    )
                }
            }
            directDirs.values.toList() + directFiles.values.toList()
        }
    }

    private fun listTarChildren(rawStream: InputStream, parentDir: String): List<ArchiveChildEntry> {
        val normalizedParent = parentDir.replace('\\', '/').trim('/')
        val prefix = if (normalizedParent.isEmpty()) "" else "$normalizedParent/"
        val directDirs = linkedMapOf<String, ArchiveChildEntry>()
        val directFiles = linkedMapOf<String, ArchiveChildEntry>()

        BufferedInputStream(rawStream).use { input ->
            val headerBuf = ByteArray(512)
            while (true) {
                val read = readFully(input, headerBuf)
                if (read < 512 || isZeroBlock(headerBuf)) break

                val name = parseTarString(headerBuf, 0, 100)
                val ustarPrefix = parseTarString(headerBuf, 345, 155)
                val rawPath = (if (ustarPrefix.isNotEmpty()) "$ustarPrefix/$name" else name)
                    .replace('\\', '/')
                    .trimStart('/')
                val size = parseTarOctal(headerBuf, 124, 12)
                val mtimeSec = parseTarOctal(headerBuf, 136, 12)
                val typeFlag = headerBuf[156].toInt().toChar()
                val isDir = typeFlag == '5' || rawPath.endsWith('/')

                val cleanPath = rawPath.trimEnd('/')
                if (cleanPath.isNotEmpty() &&
                    isSafeRelativeEntryPath(cleanPath) &&
                    typeFlag != 'L' &&
                    typeFlag != 'K' &&
                    typeFlag != 'x' &&
                    typeFlag != 'g' &&
                    cleanPath.startsWith(prefix)
                ) {
                    val remainder = cleanPath.removePrefix(prefix)
                    if (remainder.isNotEmpty()) {
                        val slashIdx = remainder.indexOf('/')
                        if (slashIdx >= 0 || isDir) {
                            val dirName = if (slashIdx >= 0) remainder.substring(0, slashIdx) else remainder
                            if (dirName.isNotEmpty() && dirName != "." && dirName != "..") {
                                val dirPath = if (prefix.isEmpty()) dirName else "$prefix$dirName"
                                directDirs.putIfAbsent(
                                    dirPath,
                                    ArchiveChildEntry(
                                        name = dirName,
                                        fullEntryPath = dirPath,
                                        isDirectory = true,
                                        sizeBytes = 0L,
                                        lastModifiedMillis = mtimeSec * 1000L
                                    )
                                )
                            }
                        } else if (typeFlag != '1' && typeFlag != '2') {
                            val filePath = if (prefix.isEmpty()) remainder else "$prefix$remainder"
                            directFiles[filePath] = ArchiveChildEntry(
                                name = remainder,
                                fullEntryPath = filePath,
                                isDirectory = false,
                                sizeBytes = size,
                                lastModifiedMillis = mtimeSec * 1000L
                            )
                        }
                    }
                }

                if (size > 0L) {
                    val padded = ((size + 511L) / 512L) * 512L
                    skipFully(input, padded)
                }
            }
        }
        return directDirs.values.toList() + directFiles.values.toList()
    }

    suspend fun extractEntryToFile(
        archiveFile: File,
        archiveName: String,
        entryPath: String,
        destFile: File,
        password: String?
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            destFile.parentFile?.mkdirs()
            val cleanEntry = entryPath.replace('\\', '/').trim('/')
            require(isSafeRelativeEntryPath(cleanEntry)) { "Unsafe archive entry path: $entryPath" }
            val ext = FileTypeClassifier.extensionOf(archiveName)
            when (ext) {
                "zip", "cbz", "jar", "apk", "xapk" -> {
                    ZipFile(archiveFile).use { zip ->
                        if (!password.isNullOrEmpty()) {
                            zip.setPassword(password.toCharArray())
                        }
                        val header = zip.getFileHeader(cleanEntry)
                            ?: zip.fileHeaders.firstOrNull {
                                it.fileName.replace('\\', '/').trim('/') == cleanEntry
                            }
                            ?: error("Archive entry not found: $entryPath")
                        if (header.isEncrypted && password.isNullOrEmpty()) {
                            throw ArchivePasswordException(wrongPassword = false)
                        }
                        try {
                            zip.getInputStream(header).use { input ->
                                FileOutputStream(destFile).use { out ->
                                    input.copyTo(out, bufferSize = 64 * 1024)
                                }
                            }
                        } catch (e: ZipException) {
                            runCatching { destFile.delete() }
                            if (e.type == ZipException.Type.WRONG_PASSWORD ||
                                e.message?.contains("password", ignoreCase = true) == true
                            ) {
                                throw ArchivePasswordException(wrongPassword = password != null)
                            }
                            throw e
                        } catch (t: Throwable) {
                            runCatching { destFile.delete() }
                            throw t
                        }
                        destFile
                    }
                }
                "tar" -> withTarStream(archiveFile, isGzip = false) { extractFromTar(it, cleanEntry, destFile) }
                "tgz" -> withTarStream(archiveFile, isGzip = true) { extractFromTar(it, cleanEntry, destFile) }
                "gz" -> {
                    val innerName = safeGzInnerName(archiveName)
                    if (innerName.endsWith(".tar", ignoreCase = true)) {
                        withTarStream(archiveFile, isGzip = true) { extractFromTar(it, cleanEntry, destFile) }
                    } else {
                        withTarStream(archiveFile, isGzip = true) { input ->
                            try {
                                FileOutputStream(destFile).use { out ->
                                    input.copyTo(out, bufferSize = 64 * 1024)
                                }
                            } catch (t: Throwable) {
                                runCatching { destFile.delete() }
                                throw t
                            }
                        }
                        destFile
                    }
                }
                "7z" -> extractFromSevenZ(archiveFile, cleanEntry, destFile, password)
                "rar" -> extractFromRar(archiveFile, cleanEntry, destFile, password)
                else -> error("Unsupported archive format: .$ext")
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun extractAllToDir(
        archiveFile: File,
        archiveName: String,
        destDir: File,
        password: String?
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            destDir.mkdirs()
            val canonicalDest = destDir.canonicalPath
            val ext = FileTypeClassifier.extensionOf(archiveName)
            when (ext) {
                "zip", "cbz", "jar", "apk", "xapk" -> {
                    ZipFile(archiveFile).use { zip ->
                        if (zip.isEncrypted && password.isNullOrEmpty()) {
                            throw ArchivePasswordException(wrongPassword = false)
                        }
                        if (!password.isNullOrEmpty()) {
                            zip.setPassword(password.toCharArray())
                        }
                        val headers = zip.fileHeaders
                        for (header in headers) {
                            val normalized = header.fileName.replace('\\', '/').trimStart('/')
                            if (normalized.isEmpty()) continue
                            if (!isSafeRelativeEntryPath(normalized) ||
                                !isWithinDir(File(destDir, normalized.trimEnd('/')), canonicalDest)
                            ) {
                                throw SecurityException("Unsafe archive entry path (zip-slip): ${header.fileName}")
                            }
                        }
                        try {
                            zip.extractAll(destDir.absolutePath)
                        } catch (e: ZipException) {
                            if (e.type == ZipException.Type.WRONG_PASSWORD ||
                                e.message?.contains("password", ignoreCase = true) == true
                            ) {
                                throw ArchivePasswordException(wrongPassword = password != null)
                            }
                            throw e
                        }
                        headers.count { !it.isDirectory }
                    }
                }
                "tar" -> withTarStream(archiveFile, isGzip = false) { extractAllTar(it, destDir) }
                "tgz" -> withTarStream(archiveFile, isGzip = true) { extractAllTar(it, destDir) }
                "gz" -> {
                    val innerName = safeGzInnerName(archiveName)
                    if (innerName.endsWith(".tar", ignoreCase = true)) {
                        withTarStream(archiveFile, isGzip = true) { extractAllTar(it, destDir) }
                    } else {
                        val outFile = File(destDir, innerName)
                        if (!isWithinDir(outFile, canonicalDest)) {
                            throw SecurityException("Unsafe gzip output path: $innerName")
                        }
                        withTarStream(archiveFile, isGzip = true) { input ->
                            try {
                                FileOutputStream(outFile).use { out -> input.copyTo(out, 64 * 1024) }
                            } catch (t: Throwable) {
                                runCatching { outFile.delete() }
                                throw t
                            }
                        }
                        1
                    }
                }
                "7z" -> extractAllSevenZ(archiveFile, destDir, password)
                "rar" -> extractAllRar(archiveFile, destDir, password)
                else -> error("Unsupported archive format: .$ext")
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun createZip(
        sources: List<File>,
        destZipFile: File,
        password: String? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            destZipFile.parentFile?.mkdirs()
            if (destZipFile.exists()) destZipFile.delete()
            val destCanonical = destZipFile.canonicalPath
            val validSources = sources.filter { src ->
                src.exists() && !(src.isDirectory && destCanonical.startsWith(src.canonicalPath + File.separator))
            }
            require(validSources.isNotEmpty()) { "No valid sources to compress" }
            val zip = if (!password.isNullOrEmpty()) {
                ZipFile(destZipFile, password.toCharArray())
            } else {
                ZipFile(destZipFile)
            }
            try {
                zip.use { z ->
                    val params = ZipParameters().apply {
                        compressionMethod = CompressionMethod.DEFLATE
                        compressionLevel = CompressionLevel.NORMAL
                        if (!password.isNullOrEmpty()) {
                            isEncryptFiles = true
                            encryptionMethod = net.lingala.zip4j.model.enums.EncryptionMethod.AES
                            aesKeyStrength = net.lingala.zip4j.model.enums.AesKeyStrength.KEY_STRENGTH_256
                        }
                    }
                    for (src in validSources) {
                        if (src.isDirectory) {
                            z.addFolder(src, params)
                        } else {
                            z.addFile(src, params)
                        }
                    }
                }
            } catch (t: Throwable) {
                runCatching { destZipFile.delete() }
                throw t
            }
            destZipFile
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun copyContentUriToTemp(context: Context, uri: Uri, destFile: File): File =
        withContext(Dispatchers.IO) {
            destFile.parentFile?.mkdirs()
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { out -> input.copyTo(out, 64 * 1024) }
            } ?: error("Unable to open stream for $uri")
            destFile
        }

    private fun extractFromTar(rawStream: InputStream, targetPath: String, destFile: File): File {
        val cleanTarget = targetPath.trimStart('/').trimEnd('/')
        BufferedInputStream(rawStream).use { input ->
            val headerBuf = ByteArray(512)
            while (true) {
                val read = readFully(input, headerBuf)
                if (read < 512 || isZeroBlock(headerBuf)) break

                val name = parseTarString(headerBuf, 0, 100)
                val ustarPrefix = parseTarString(headerBuf, 345, 155)
                val rawPath = (if (ustarPrefix.isNotEmpty()) "$ustarPrefix/$name" else name)
                    .replace('\\', '/')
                    .trimStart('/')
                    .trimEnd('/')
                val size = parseTarOctal(headerBuf, 124, 12)
                val typeFlag = headerBuf[156].toInt().toChar()
                val isSpecial = typeFlag == '1' || typeFlag == '2' || typeFlag == '5' ||
                    typeFlag == 'L' || typeFlag == 'K' || typeFlag == 'x' || typeFlag == 'g'
                if (!isSpecial && rawPath == cleanTarget) {
                    try {
                        FileOutputStream(destFile).use { out ->
                            copyExact(input, out, size)
                        }
                    } catch (t: Throwable) {
                        runCatching { destFile.delete() }
                        throw t
                    }
                    return destFile
                }
                if (size > 0L) {
                    val padded = ((size + 511L) / 512L) * 512L
                    skipFully(input, padded)
                }
            }
        }
        error("Entry not found in tar archive: $targetPath")
    }

    private fun extractAllTar(rawStream: InputStream, destDir: File): Int {
        var count = 0
        val canonicalDest = destDir.canonicalPath
        BufferedInputStream(rawStream).use { input ->
            val headerBuf = ByteArray(512)
            while (true) {
                val read = readFully(input, headerBuf)
                if (read < 512 || isZeroBlock(headerBuf)) break

                val name = parseTarString(headerBuf, 0, 100)
                val ustarPrefix = parseTarString(headerBuf, 345, 155)
                val rawPath = (if (ustarPrefix.isNotEmpty()) "$ustarPrefix/$name" else name)
                    .replace('\\', '/')
                    .trimStart('/')
                val size = parseTarOctal(headerBuf, 124, 12)
                val typeFlag = headerBuf[156].toInt().toChar()
                val isDir = typeFlag == '5' || rawPath.endsWith('/')

                val cleanPath = rawPath.trimEnd('/')
                val targetFile = File(destDir, cleanPath)
                val isSpecialLink = typeFlag == '1' || typeFlag == '2' ||
                    typeFlag == 'L' || typeFlag == 'K' || typeFlag == 'x' || typeFlag == 'g'
                if (cleanPath.isNotEmpty() && cleanPath != "." && !isSpecialLink) {
                    if (!isSafeRelativeEntryPath(cleanPath) || !isWithinDir(targetFile, canonicalDest)) {
                        throw SecurityException("Unsafe tar archive entry path: $rawPath")
                    }
                    if (isDir) {
                        targetFile.mkdirs()
                    } else {
                        targetFile.parentFile?.mkdirs()
                        try {
                            FileOutputStream(targetFile).use { out ->
                                copyExact(input, out, size)
                            }
                        } catch (t: Throwable) {
                            runCatching { targetFile.delete() }
                            throw t
                        }
                        count++
                        val remainder = size % 512L
                        if (remainder > 0L) {
                            skipFully(input, 512L - remainder)
                        }
                        continue
                    }
                }
                if (size > 0L) {
                    val padded = ((size + 511L) / 512L) * 512L
                    skipFully(input, padded)
                }
            }
        }
        return count
    }

    private fun parseTarString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val max = minOf(buf.size, offset + length)
        while (end < max && buf[end].toInt() != 0) end++
        return String(buf, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun parseTarOctal(buf: ByteArray, offset: Int, length: Int): Long {
        val raw = parseTarString(buf, offset, length).trim()
        if (raw.isEmpty()) return 0L
        return (raw.toLongOrNull(8) ?: 0L).coerceAtLeast(0L)
    }

    private fun isZeroBlock(buf: ByteArray): Boolean = buf.all { it.toInt() == 0 }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val r = input.read(buf, total, buf.size - total)
            if (r < 0) break
            total += r
        }
        return total
    }

    private fun skipFully(input: InputStream, bytes: Long) {
        var remaining = bytes
        val scratch = ByteArray(8192)
        while (remaining > 0L) {
            val toRead = minOf(remaining, scratch.size.toLong()).toInt()
            val r = input.read(scratch, 0, toRead)
            if (r <= 0) break
            remaining -= r
        }
    }

    private inline fun <T> withTarStream(archiveFile: File, isGzip: Boolean, block: (InputStream) -> T): T {
        return FileInputStream(archiveFile).use { fis ->
            if (isGzip) {
                GZIPInputStream(BufferedInputStream(fis)).use(block)
            } else {
                block(fis)
            }
        }
    }

    internal fun isSafeRelativeEntryPath(normalizedPath: String): Boolean {
        val trimmed = normalizedPath.replace('\\', '/').trim('/')
        if (trimmed.isEmpty()) return false
        if (trimmed.contains('\u0000')) return false
        if (trimmed.length >= 2 && trimmed[1] == ':' && trimmed[0].isLetter()) return false
        val segments = trimmed.split('/')
        return segments.none { it == ".." || it.isEmpty() }
    }

    private fun isWithinDir(targetFile: File, canonicalDest: String): Boolean {
        val targetCanon = targetFile.canonicalPath
        val prefix = if (canonicalDest.endsWith(File.separator)) canonicalDest else canonicalDest + File.separator
        return targetCanon.startsWith(prefix) || targetCanon == canonicalDest
    }

    private fun safeGzInnerName(archiveName: String): String {
        val base = archiveName.replace('\\', '/').substringAfterLast('/')
        val stripped = if (base.endsWith(".gz", ignoreCase = true)) {
            base.dropLast(3)
        } else {
            base
        }
        val clean = stripped.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").trim()
        return if (clean.isBlank() || clean == "." || clean == "..") "decompressed.bin" else clean
    }

    private fun copyExact(input: InputStream, out: FileOutputStream, bytes: Long) {
        var remaining = bytes
        val buf = ByteArray(64 * 1024)
        while (remaining > 0L) {
            val toRead = minOf(remaining, buf.size.toLong()).toInt()
            val r = input.read(buf, 0, toRead)
            if (r <= 0) break
            out.write(buf, 0, r)
            remaining -= r
        }
    }

    private fun collectArchiveChild(
        rawName: String,
        isDir: Boolean,
        sizeBytes: Long,
        mtimeMillis: Long,
        isEncrypted: Boolean,
        prefix: String,
        directDirs: LinkedHashMap<String, ArchiveChildEntry>,
        directFiles: LinkedHashMap<String, ArchiveChildEntry>
    ) {
        val normalizedRaw = rawName.replace('\\', '/').trimStart('/')
        val effectiveIsDir = isDir || normalizedRaw.endsWith('/')
        val cleanPath = normalizedRaw.trimEnd('/')
        if (cleanPath.isEmpty() || !isSafeRelativeEntryPath(cleanPath) || !cleanPath.startsWith(prefix)) return
        val remainder = cleanPath.removePrefix(prefix)
        if (remainder.isEmpty()) return

        val slashIdx = remainder.indexOf('/')
        if (slashIdx >= 0 || effectiveIsDir) {
            val dirName = if (slashIdx >= 0) remainder.substring(0, slashIdx) else remainder
            if (dirName.isNotEmpty() && dirName != "." && dirName != "..") {
                val dirPath = if (prefix.isEmpty()) dirName else "$prefix$dirName"
                directFiles.remove(dirPath)
                directDirs.putIfAbsent(
                    dirPath,
                    ArchiveChildEntry(
                        name = dirName,
                        fullEntryPath = dirPath,
                        isDirectory = true,
                        sizeBytes = 0L,
                        lastModifiedMillis = mtimeMillis,
                        isEncrypted = isEncrypted
                    )
                )
            }
        } else {
            val filePath = if (prefix.isEmpty()) remainder else "$prefix$remainder"
            if (!directDirs.containsKey(filePath)) {
                directFiles[filePath] = ArchiveChildEntry(
                    name = remainder,
                    fullEntryPath = filePath,
                    isDirectory = false,
                    sizeBytes = sizeBytes,
                    lastModifiedMillis = mtimeMillis,
                    isEncrypted = isEncrypted
                )
            }
        }
    }

    private fun openSevenZ(archiveFile: File, password: String?): SevenZFile {
        val builder = SevenZFile.builder().setFile(archiveFile)
        if (!password.isNullOrEmpty()) {
            builder.setPassword(password.toCharArray())
        }
        return try {
            builder.get()
        } catch (e: PasswordRequiredException) {
            throw ArchivePasswordException(wrongPassword = password != null)
        } catch (e: Throwable) {
            if (e.message?.contains("password", ignoreCase = true) == true ||
                e.message?.contains("encrypted", ignoreCase = true) == true
            ) {
                throw ArchivePasswordException(wrongPassword = password != null)
            }
            throw e
        }
    }

    private fun listSevenZChildren(
        archiveFile: File,
        parentDir: String,
        password: String?
    ): List<ArchiveChildEntry> {
        val normalizedParent = parentDir.replace('\\', '/').trim('/')
        val prefix = if (normalizedParent.isEmpty()) "" else "$normalizedParent/"
        val directDirs = linkedMapOf<String, ArchiveChildEntry>()
        val directFiles = linkedMapOf<String, ArchiveChildEntry>()
        openSevenZ(archiveFile, password).use { sevenZ ->
            try {
                for (entry in sevenZ.entries) {
                    val mtime = runCatching { entry.lastModifiedDate?.time ?: 0L }.getOrDefault(0L)
                    collectArchiveChild(
                        rawName = entry.name.orEmpty(),
                        isDir = entry.isDirectory,
                        sizeBytes = entry.size,
                        mtimeMillis = mtime,
                        isEncrypted = false,
                        prefix = prefix,
                        directDirs = directDirs,
                        directFiles = directFiles
                    )
                }
            } catch (e: PasswordRequiredException) {
                throw ArchivePasswordException(wrongPassword = password != null)
            }
        }
        return directDirs.values.toList() + directFiles.values.toList()
    }

    private fun extractFromSevenZ(
        archiveFile: File,
        targetPath: String,
        destFile: File,
        password: String?
    ): File {
        val cleanTarget = targetPath.replace('\\', '/').trim('/')
        openSevenZ(archiveFile, password).use { sevenZ ->
            try {
                var entry = sevenZ.nextEntry
                while (entry != null) {
                    val entryPath = entry.name.orEmpty().replace('\\', '/').trim('/')
                    if (!entry.isDirectory && entryPath == cleanTarget) {
                        FileOutputStream(destFile).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val r = sevenZ.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                            }
                        }
                        return destFile
                    }
                    entry = sevenZ.nextEntry
                }
            } catch (e: PasswordRequiredException) {
                runCatching { destFile.delete() }
                throw ArchivePasswordException(wrongPassword = password != null)
            } catch (t: Throwable) {
                runCatching { destFile.delete() }
                if (password != null && t.message?.contains("corrupt", ignoreCase = true) == true) {
                    throw ArchivePasswordException(wrongPassword = true)
                }
                throw t
            }
        }
        error("Entry not found in 7z archive: $targetPath")
    }

    private fun extractAllSevenZ(
        archiveFile: File,
        destDir: File,
        password: String?
    ): Int {
        var count = 0
        val canonicalDest = destDir.canonicalPath
        openSevenZ(archiveFile, password).use { sevenZ ->
            try {
                var entry = sevenZ.nextEntry
                val buf = ByteArray(64 * 1024)
                while (entry != null) {
                    val cleanPath = entry.name.orEmpty().replace('\\', '/').trim('/')
                    if (cleanPath.isNotEmpty() && cleanPath != ".") {
                        val targetFile = File(destDir, cleanPath)
                        if (!isSafeRelativeEntryPath(cleanPath) || !isWithinDir(targetFile, canonicalDest)) {
                            throw SecurityException("Unsafe 7z archive entry path: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            targetFile.mkdirs()
                        } else {
                            targetFile.parentFile?.mkdirs()
                            FileOutputStream(targetFile).use { out ->
                                while (true) {
                                    val r = sevenZ.read(buf)
                                    if (r <= 0) break
                                    out.write(buf, 0, r)
                                }
                            }
                            count++
                        }
                    }
                    entry = sevenZ.nextEntry
                }
            } catch (e: PasswordRequiredException) {
                throw ArchivePasswordException(wrongPassword = password != null)
            } catch (t: Throwable) {
                if (password != null && t.message?.contains("corrupt", ignoreCase = true) == true) {
                    throw ArchivePasswordException(wrongPassword = true)
                }
                throw t
            }
        }
        return count
    }

    private fun openRar(archiveFile: File, password: String?): RarArchive {
        return try {
            val archive = if (!password.isNullOrEmpty()) {
                RarArchive(archiveFile, password)
            } else {
                RarArchive(archiveFile)
            }
            if (archive.isEncrypted && password.isNullOrEmpty()) {
                runCatching { archive.close() }
                throw ArchivePasswordException(wrongPassword = false)
            }
            archive
        } catch (v5: UnsupportedRarV5Exception) {
            throw IllegalStateException("RAR5 archives are not supported yet (RAR4/7z/ZIP supported)", v5)
        }
    }

    private fun listRarChildren(
        archiveFile: File,
        parentDir: String,
        password: String?
    ): List<ArchiveChildEntry> {
        val normalizedParent = parentDir.replace('\\', '/').trim('/')
        val prefix = if (normalizedParent.isEmpty()) "" else "$normalizedParent/"
        val directDirs = linkedMapOf<String, ArchiveChildEntry>()
        val directFiles = linkedMapOf<String, ArchiveChildEntry>()
        openRar(archiveFile, password).use { rar ->
            for (header in rar.fileHeaders) {
                val mtime = runCatching { header.mTime?.time ?: 0L }.getOrDefault(0L)
                collectArchiveChild(
                    rawName = header.fileName.orEmpty(),
                    isDir = header.isDirectory,
                    sizeBytes = header.fullUnpackSize,
                    mtimeMillis = mtime,
                    isEncrypted = header.isEncrypted,
                    prefix = prefix,
                    directDirs = directDirs,
                    directFiles = directFiles
                )
            }
        }
        return directDirs.values.toList() + directFiles.values.toList()
    }

    private fun extractFromRar(
        archiveFile: File,
        targetPath: String,
        destFile: File,
        password: String?
    ): File {
        val cleanTarget = targetPath.replace('\\', '/').trim('/')
        openRar(archiveFile, password).use { rar ->
            val header = rar.fileHeaders.firstOrNull {
                !it.isDirectory && it.fileName.orEmpty().replace('\\', '/').trim('/') == cleanTarget
            } ?: error("Entry not found in RAR archive: $targetPath")
            if (header.isEncrypted && password.isNullOrEmpty()) {
                throw ArchivePasswordException(wrongPassword = false)
            }
            try {
                FileOutputStream(destFile).use { out -> rar.extractFile(header, out) }
            } catch (t: Throwable) {
                runCatching { destFile.delete() }
                if (header.isEncrypted) {
                    throw ArchivePasswordException(wrongPassword = password != null)
                }
                throw t
            }
        }
        return destFile
    }

    private fun extractAllRar(
        archiveFile: File,
        destDir: File,
        password: String?
    ): Int {
        var count = 0
        val canonicalDest = destDir.canonicalPath
        openRar(archiveFile, password).use { rar ->
            for (header in rar.fileHeaders) {
                val cleanPath = header.fileName.orEmpty().replace('\\', '/').trim('/')
                if (cleanPath.isEmpty() || cleanPath == ".") continue
                val targetFile = File(destDir, cleanPath)
                if (!isSafeRelativeEntryPath(cleanPath) || !isWithinDir(targetFile, canonicalDest)) {
                    throw SecurityException("Unsafe RAR archive entry path: ${header.fileName}")
                }
                if (header.isDirectory) {
                    targetFile.mkdirs()
                } else {
                    if (header.isEncrypted && password.isNullOrEmpty()) {
                        throw ArchivePasswordException(wrongPassword = false)
                    }
                    targetFile.parentFile?.mkdirs()
                    try {
                        FileOutputStream(targetFile).use { out -> rar.extractFile(header, out) }
                    } catch (t: Throwable) {
                        runCatching { targetFile.delete() }
                        if (header.isEncrypted) {
                            throw ArchivePasswordException(wrongPassword = password != null)
                        }
                        throw t
                    }
                    count++
                }
            }
        }
        return count
    }
}
