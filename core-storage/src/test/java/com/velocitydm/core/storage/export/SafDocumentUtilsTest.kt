package com.velocitydm.core.storage.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafDocumentUtilsTest {

    @Test
    fun `toExternalDocId maps primary storage paths and rejects external paths`() {
        val root = "/storage/emulated/0"
        assertEquals(
            "primary:",
            SafDocumentUtils.toExternalDocId("/storage/emulated/0", root)
        )
        assertEquals(
            "primary:Download/Velocity/Docs/Learning_Python.pdf",
            SafDocumentUtils.toExternalDocId("/storage/emulated/0/Download/Velocity/Docs/Learning_Python.pdf", root)
        )
        assertNull(
            SafDocumentUtils.toExternalDocId("/data/user/0/com.velocitydm.app/files", root)
        )
    }

    @Test
    fun `resolveRelativePathWithinTree matches tree roots and subfolders case-insensitively`() {
        val treeDocId = "primary:Download/Velocity"
        assertEquals(
            "",
            SafDocumentUtils.resolveRelativePathWithinTree(treeDocId, "primary:Download/Velocity")
        )
        assertEquals(
            "Docs/Learning_Python.pdf",
            SafDocumentUtils.resolveRelativePathWithinTree(
                "primary:download/velocity",
                "primary:Download/Velocity/Docs/Learning_Python.pdf"
            )
        )
        assertNull(
            SafDocumentUtils.resolveRelativePathWithinTree(
                treeDocId,
                "primary:Download/Other/file.pdf"
            )
        )
        assertNull(
            SafDocumentUtils.resolveRelativePathWithinTree(
                treeDocId,
                "1234-5678:Download/Velocity/Movies/film.mkv"
            )
        )
        assertEquals(
            "Download/Velocity/Movies",
            SafDocumentUtils.resolveRelativePathWithinTree("primary:", "primary:Download/Velocity/Movies")
        )
    }

    @Test
    fun `suggestInitialDocIdForPaths chooses selectable ancestor for scoped storage picker`() {
        val extRoot = "/storage/emulated/0"
        assertEquals(
            "primary:Download/Velocity",
            SafDocumentUtils.suggestInitialDocIdForPaths(
                listOf("/storage/emulated/0/Download/Velocity/Docs/Learning_Python.pdf"),
                extRoot
            )
        )
        assertEquals(
            "primary:Download/Velocity",
            SafDocumentUtils.suggestInitialDocIdForPaths(
                listOf("/storage/emulated/0/Download/Velocity/Apps"),
                extRoot
            )
        )
        assertEquals(
            "primary:Documents",
            SafDocumentUtils.suggestInitialDocIdForPaths(
                listOf("/storage/emulated/0/Documents/reports/tax.pdf"),
                extRoot
            )
        )
        assertEquals(
            "primary:Download/OtherFolder",
            SafDocumentUtils.suggestInitialDocIdForPaths(
                listOf("/storage/emulated/0/Download/OtherFolder/archive.zip"),
                extRoot
            )
        )
        assertEquals(
            "primary:Download/Velocity",
            SafDocumentUtils.suggestInitialDocIdForPaths(emptyList(), extRoot)
        )
    }
}
