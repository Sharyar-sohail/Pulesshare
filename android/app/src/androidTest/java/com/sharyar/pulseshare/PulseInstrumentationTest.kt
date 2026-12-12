package com.sharyar.pulseshare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sharyar.pulseshare.crypto.CryptoManager
import com.sharyar.pulseshare.files.ReceivedFileManager
import com.sharyar.pulseshare.domain.model.FileCategory
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PulseInstrumentationTest {

    @Test
    fun keystoreSqlcipherPassphraseAndIdentityPersist() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val crypto = CryptoManager(ctx)
        val id1 = crypto.getOrCreateIdentity()
        val id2 = crypto.getOrCreateIdentity()
        assertEquals(id1.peerId, id2.peerId)
        assertTrue(id1.peerId.startsWith("PS-"))

        val pass1 = crypto.getOrCreateDatabasePassphrase()
        val pass2 = crypto.getOrCreateDatabasePassphrase()
        assertArrayEquals(pass1, pass2)
        assertEquals(32, pass1.size)
    }

    @Test
    fun receivedFileManagerValidatesMagicBytesAndSanitizesTraversal() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val app = ctx.applicationContext as PulseShareApp
        val mgr = ReceivedFileManager(ctx, app.container.database.receivedFileDao())

        assertEquals("passwd", mgr.sanitizeFileName("../../etc/passwd"))
        val pdfFile = File(ctx.cacheDir, "sample.pdf").apply {
            writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D, 0x31, 0x2E, 0x34))
        }
        val res = mgr.validateFile(pdfFile, null)
        assertEquals("application/pdf", res.detectedMime)
        assertEquals(FileCategory.DOCUMENTS, res.category)
        pdfFile.delete()
    }
}
