package com.velocitydm.core.storage.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TrashRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `purgeExpiredLocked removes items older than 30 days and missing payloads`() {
        val trashDir = tempFolder.newFolder("trash")
        val freshFile = File(trashDir, "fresh.txt").apply { writeText("ok") }
        val expiredFile = File(trashDir, "old.txt").apply { writeText("stale") }
        val now = 100_000_000_000L

        val entries = listOf(
            TrashEntry(
                id = "1",
                originalName = "fresh.txt",
                sizeBytes = 2L,
                deletedAtMillis = now - 5_000L,
                trashedFileName = "fresh.txt"
            ),
            TrashEntry(
                id = "2",
                originalName = "old.txt",
                sizeBytes = 5L,
                deletedAtMillis = now - TrashRepository.RETENTION_MS - 1_000L,
                trashedFileName = "old.txt"
            ),
            TrashEntry(
                id = "3",
                originalName = "ghost.txt",
                sizeBytes = 1L,
                deletedAtMillis = now - 1_000L,
                trashedFileName = "ghost.txt"
            )
        )

        val kept = TrashRepository.purgeExpiredLocked(entries, trashDir, now)
        assertEquals(listOf("1"), kept.map { it.id })
        assertTrue(freshFile.exists())
        assertFalse(expiredFile.exists())

        val roundTripped = TrashRepository.decodeIndex(TrashRepository.encodeIndex(kept))
        assertEquals(kept, roundTripped)
    }

    @Test
    fun `moveOrCopyDelete and uniqueTargetFile preserve content and avoid collisions`() {
        val srcDir = tempFolder.newFolder("src")
        val dstDir = tempFolder.newFolder("dst")
        val src = File(srcDir, "report.pdf").apply { writeText("pdf-data") }
        File(dstDir, "report.pdf").writeText("existing")

        val unique = TrashRepository.uniqueTargetFile(dstDir, "report.pdf")
        assertEquals("report (1).pdf", unique.name)

        TrashRepository.moveOrCopyDelete(src, unique)
        assertFalse(src.exists())
        assertEquals("pdf-data", unique.readText())
    }

    @Test
    fun `resolvePayloadFile and purgeExpiredLocked support external volume trash dirs`() {
        val internalTrash = tempFolder.newFolder("internal_trash")
        val externalTrash = tempFolder.newFolder("external_trash")
        val externalPayload = File(externalTrash, "abcd_movie.mkv").apply { writeText("video") }
        val now = 200_000_000_000L

        val entry = TrashEntry(
            id = "ext-1",
            originalName = "movie.mkv",
            originalPath = "/storage/emulated/0/Download/Velocity/Movies/movie.mkv",
            sizeBytes = 5L,
            deletedAtMillis = now - 2_000L,
            trashedFileName = "abcd_movie.mkv",
            trashedDirPath = externalTrash.absolutePath
        )

        val resolved = TrashRepository.resolvePayloadFile(entry, internalTrash)
        assertEquals(externalPayload.absolutePath, resolved?.absolutePath)

        val kept = TrashRepository.purgeExpiredLocked(listOf(entry), internalTrash, now)
        assertEquals(1, kept.size)
        assertTrue(externalPayload.exists())
    }
}
