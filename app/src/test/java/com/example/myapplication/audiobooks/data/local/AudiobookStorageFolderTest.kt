package com.example.myapplication.audiobooks.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudiobookStorageFolderTest {

    @Test
    fun `parses SAF tree document ids into filesystem paths`() {
        assertEquals(
            "/storage/emulated/0/Audiobooks/AudPlayBooks",
            AudiobookStorageFolder.parseTreeDocumentIdToPath("primary:Audiobooks/AudPlayBooks"),
        )
        assertEquals(
            "/storage/emulated/0",
            AudiobookStorageFolder.parseTreeDocumentIdToPath("primary:"),
        )
        assertEquals(
            "/storage/1234-5678/Books",
            AudiobookStorageFolder.parseTreeDocumentIdToPath("1234-5678:Books"),
        )
        assertEquals(
            "/storage/emulated/0/Download",
            AudiobookStorageFolder.parseTreeDocumentIdToPath("raw:/storage/emulated/0/Download"),
        )
        assertNull(AudiobookStorageFolder.parseTreeDocumentIdToPath("invalid_doc_id"))
    }

    @Test
    fun `sanitizes folder names cleanly for cross-app storage`() {
        assertEquals(
            "Dune Frank Herbert",
            AudiobookStorageFolder.sanitizeFolderName("Dune: Frank/Herbert*"),
        )
        assertEquals(
            "Audiobook",
            AudiobookStorageFolder.sanitizeFolderName("...///", fallback = "Audiobook"),
        )
    }
}
