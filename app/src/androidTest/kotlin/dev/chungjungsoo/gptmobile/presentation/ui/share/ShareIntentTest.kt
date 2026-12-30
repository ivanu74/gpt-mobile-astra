package dev.chungjungsoo.gptmobile.presentation.ui.share

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShareIntentTest {
    private val file = Uri.parse("content://example.provider/1")

    private fun single() = Intent(Intent.ACTION_SEND).apply {
        putExtra(Intent.EXTRA_STREAM, file)
        putExtra(Intent.EXTRA_TEXT, "Caption")
        clipData = ClipData.newRawUri("one", file)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test
    fun systemMirrorsStillCountAsOne() {
        val payload = single().readShare()
        assertEquals(file, payload.stream)
        assertEquals("Caption", payload.text)
    }

    @Test(expected = MultipleSharedFiles::class)
    fun secondClipUriRejectsEntireOperation() {
        val intent = single()
        checkNotNull(intent.clipData).addItem(ClipData.Item(Uri.parse("content://example.provider/2")))
        intent.readShare()
    }

    @Test(expected = MultipleSharedFiles::class)
    fun explicitMultipleIsRejected() {
        Intent(Intent.ACTION_SEND_MULTIPLE).readShare()
    }

    @Test(expected = IllegalArgumentException::class)
    fun missingGrantFlagIsRejected() {
        single().setFlags(0).readShare()
    }

    @Test(expected = IllegalArgumentException::class)
    fun malformedExtraIsRejected() {
        single().putExtra(Intent.EXTRA_STREAM, "wrong type").readShare()
    }

    @Test(expected = IllegalArgumentException::class)
    fun fileUriIsRejected() {
        single().putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///example")).readShare()
    }

    @Test
    fun oauthAndLinksStaySeparate() {
        assertFalse(Intent(Intent.ACTION_VIEW).isAstraShare())
        val link = Intent(Intent.ACTION_SEND).apply { clipData = ClipData.newRawUri("link", Uri.parse("https://example.org")) }
        assertTrue(link.isAstraShare())
        assertEquals("https://example.org", link.readShare().text)
    }
}
