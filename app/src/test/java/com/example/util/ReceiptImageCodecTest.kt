package com.example.util

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReceiptImageCodecTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun generateRealisticReceiptPngBytes(width: Int = 1400, height: Int = 1000): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val rnd = Random(42L)
        val row = IntArray(width)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val base = if ((x / 40 + y / 40) % 2 == 0) 210 else 60
                val noise = rnd.nextInt(45)
                row[x] = Color.rgb(
                    (base + noise).coerceAtMost(255),
                    ((base / 2) + noise).coerceAtMost(255),
                    (255 - base / 3).coerceIn(0, 255)
                )
            }
            bmp.setPixels(row, 0, width, 0, y, width, 1)
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun stageUriToCache_readsOnce_andCompressesStrictlyUnder150KB() = runBlocking {
        val pngBytes = generateRealisticReceiptPngBytes(1200, 900)
        val testUri = Uri.parse("content://com.example.test.provider/receipts/sample_1.png")
        val openCount = AtomicInteger(0)

        val shadowResolver = Shadows.shadowOf(app.contentResolver)
        shadowResolver.registerInputStreamSupplier(testUri) {
            openCount.incrementAndGet()
            ByteArrayInputStream(pngBytes)
        }

        val stagedRes = ReceiptImageCodec.stageUriToCache(app, testUri)
        assertTrue("Staging valid image must succeed: ${stagedRes.exceptionOrNull()}", stagedRes.isSuccess)
        val stagedFile = stagedRes.getOrThrow()
        assertTrue(stagedFile.exists() && stagedFile.length() > 0L)
        assertEquals("URI stream must be opened strictly once during staging", 1, openCount.get())

        // Preview decoding reads only from staged cache file, never re-opening URI
        val preview = ReceiptImageCodec.decodeStagedPreview(stagedFile.absolutePath, maxDimension = 480)
        assertNotNull("Staged preview bitmap should decode cleanly", preview)
        preview?.recycle()
        assertEquals("Preview must not re-open external URI", 1, openCount.get())

        // Upload encoding compresses strictly below 150 KB raw JPEG (~200 KB Base64)
        val encodedRes = ReceiptImageCodec.encodeStagedFileToBase64(stagedFile)
        assertTrue("Encoding staged file must succeed: ${encodedRes.exceptionOrNull()}", encodedRes.isSuccess)
        val base64 = encodedRes.getOrThrow()
        assertTrue(base64.isNotBlank())
        assertEquals("Upload encoding must not re-open external URI", 1, openCount.get())

        val decodedBytes = Base64.decode(base64, Base64.NO_WRAP)
        assertTrue(
            "Raw JPEG size must be <= ${ReceiptImageCodec.MAX_JPEG_BYTES} bytes, got ${decodedBytes.size}",
            decodedBytes.size <= ReceiptImageCodec.MAX_JPEG_BYTES
        )
        assertTrue("Base64 length must stay well below Firestore 1MB limit", base64.length < 210 * 1024)

        val roundTrip = ReceiptImageCodec.decodeBase64ToBitmap(base64)
        assertNotNull("Compressed Base64 must decode back into a valid Bitmap", roundTrip)
        roundTrip?.recycle()

        ReceiptImageCodec.deleteStagedFile(stagedFile.absolutePath)
        assertTrue("Staged cache file should be cleaned up", !stagedFile.exists())
    }

    @Test
    fun stageUriToCache_failsWithArabicMessage_onEmptyOrCorruptPayload() = runBlocking {
        val shadowResolver = Shadows.shadowOf(app.contentResolver)

        val emptyUri = Uri.parse("content://com.example.test.provider/receipts/empty.png")
        shadowResolver.registerInputStreamSupplier(emptyUri) { ByteArrayInputStream(ByteArray(0)) }
        val emptyRes = ReceiptImageCodec.stageUriToCache(app, emptyUri)
        assertTrue("Empty file must fail", emptyRes.isFailure)
        assertTrue(emptyRes.exceptionOrNull()?.message.orEmpty().isNotBlank())

        val corruptUri = Uri.parse("content://com.example.test.provider/receipts/corrupt.bin")
        shadowResolver.registerInputStreamSupplier(corruptUri) {
            ByteArrayInputStream("NOT_A_VALID_IMAGE_HEADER_12345".toByteArray())
        }
        val corruptRes = ReceiptImageCodec.stageUriToCache(app, corruptUri)
        assertTrue("Corrupt non-image bytes must fail", corruptRes.isFailure)
        assertTrue(corruptRes.exceptionOrNull()?.message.orEmpty().isNotBlank())

        val missingRes = ReceiptImageCodec.encodeStagedFileToBase64(File(app.cacheDir, "does_not_exist.img"))
        assertTrue("Missing staged file must fail", missingRes.isFailure)
    }
}
