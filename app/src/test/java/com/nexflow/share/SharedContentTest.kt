package com.nexflow.share

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedContentTest {

    private fun send(text: CharSequence?, type: String? = "text/plain", action: String = Intent.ACTION_SEND) =
        Intent(action).apply {
            this.type = type
            text?.let { putExtra(Intent.EXTRA_TEXT, it) }
        }

    @Test
    fun `text and its subject are read`() {
        val content = SharedContent.from(send("hello").putExtra(Intent.EXTRA_SUBJECT, "Greeting"))!!

        assertEquals(SharedContent("hello", "Greeting"), content)
    }

    @Test
    fun `anything that is not a share of text is refused`() {
        assertNull(SharedContent.from(null))
        assertNull(SharedContent.from(send("hello", action = Intent.ACTION_VIEW)))
        assertNull(SharedContent.from(send("hello", type = "video/mp4")))
        assertNull(SharedContent.from(send("hello", type = null)))
        assertNull(SharedContent.from(send(null)))
        assertNull(SharedContent.from(send("   ")))
    }

    @Test
    fun `a picture is taken by where to read it, and only as a picture`() {
        val uri = Uri.parse("content://com.other/1")
        val intent = send(null, type = "image/png").putExtra(Intent.EXTRA_STREAM, uri)

        assertEquals(uri, SharedContent.from(intent)!!.image)
        assertNull(SharedContent.from(send("text but no picture", type = "image/png")))
    }

    @Test
    fun `text beyond the limit is cut, and says so`() {
        val content = SharedContent.from(send("a".repeat(MAX_SHARED_TEXT + 1)))!!

        assertEquals(MAX_SHARED_TEXT, content.text.length)
        assertTrue(content.truncated)
    }

    @Test
    fun `the first web address is found without the punctuation around it`() {
        assertEquals("https://a.example/x?q=1", firstWebAddress("Look: https://a.example/x?q=1. Or http://b.example"))
        assertEquals("https://a.example/x", firstWebAddress("(see https://a.example/x)"))
        assertEquals("https://w.example/A_(b)", firstWebAddress("https://w.example/A_(b)"))
        assertEquals("https://a.example/", firstWebAddress("看這個 https://a.example/。"))
        assertEquals("", firstWebAddress("no address, ftp://a.example"))
    }

    @Test
    fun `the variables follow the text as the user left it`() {
        val variables = shareVariables("edited https://a.example", "t")

        assertEquals("SHARE", variables["type"])
        assertEquals("edited https://a.example", variables["text"])
        assertEquals("https://a.example", variables["url"])
        assertEquals("t", variables["title"])
    }
}
