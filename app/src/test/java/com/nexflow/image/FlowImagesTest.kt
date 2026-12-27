package com.nexflow.image

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.File

/** What may become a picture variable, and what a picture path can reach. */
@RunWith(AndroidJUnit4::class)
class FlowImagesTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val images = FlowImages(context)

    private fun offer(uri: String, bytes: ByteArray): Uri = Uri.parse(uri).also {
        shadowOf(context.contentResolver).registerInputStream(it, bytes.inputStream())
    }

    @Test
    fun `another app's picture is copied into the private folder`() {
        val file = images.import(offer("content://com.other.provider/1", byteArrayOf(1, 2, 3)))!!

        assertArrayEquals(byteArrayOf(1, 2, 3), file.readBytes())
        assertNotNull(images.resolve(file.absolutePath))
    }

    @Test
    fun `our own providers and files are refused`() {
        val own = context.packageName
        assertNull(images.import(offer("content://$own.fileprovider/x", byteArrayOf(1))))
        assertNull(images.import(offer("content://10@$own.fileprovider/x", byteArrayOf(1))))
        val secret = File(context.filesDir, "secret").apply { writeText("key") }
        assertNull(images.import(Uri.fromFile(secret)))
    }

    @Test
    fun `an empty or oversized picture leaves nothing behind`() {
        assertNull(images.import(offer("content://com.other.provider/big", ByteArray(11)), maxBytes = 10))
        assertNull(images.import(offer("content://com.other.provider/empty", ByteArray(0))))

        assertTrue(File(context.cacheDir, "flow_images").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a path outside the folder is not a picture`() {
        val secret = File(context.filesDir, "secret").apply { writeText("key") }
        val folder = images.newFile("run").parentFile!!

        assertNull(images.resolve(secret.absolutePath))
        assertNull(images.resolve("${folder.absolutePath}/../../files/secret"))
        assertNull(images.resolve(""))
    }

    @Test
    fun `a finished run takes its own pictures with it, and no one else's`() {
        val started = images.newFile("shared").apply { writeText("s") }
        val produced = images.newFile("run1").apply { writeText("a") }
        val other = images.newFile("run2").apply { writeText("b") }
        val secret = File(context.filesDir, "secret").apply { writeText("key") }

        images.release("run1", started.absolutePath)
        images.release("run3", secret.absolutePath)

        assertFalse(started.exists())
        assertFalse(produced.exists())
        assertTrue(other.exists())
        assertTrue("a path from outside is never deleted", secret.exists())
    }

    @Test
    fun `leftovers older than a day are swept`() {
        val old = images.newFile("a").apply { writeText("a") }
        val fresh = images.newFile("b").apply { writeText("b") }
        old.setLastModified(System.currentTimeMillis() - 25L * 60 * 60 * 1000)

        images.sweep()

        assertFalse(old.exists())
        assertTrue(fresh.exists())
    }
}
