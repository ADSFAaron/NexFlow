package com.nexflow.executor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.image.FlowImages
import com.nexflow.image.ImageOps
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File

// ImageDecoder and real pixels need Robolectric's native graphics.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(AndroidJUnit4::class)
class ImageEditActionExecutorTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val images = FlowImages(context)

    private fun picture(width: Int, height: Int): File {
        val bitmap = createBitmap(width, height).apply { eraseColor(Color.BLUE) }
        return images.newFile("seed").also { file ->
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun edit(config: Map<String, String>, variables: MutableMap<String, String>) = runBlocking {
        ImageEditActionExecutor(images).execute(
            Action("a", ActionType.IMAGE_EDIT, mapOf("output_variable" to "out") + config, 0, true),
            variables,
        )
    }

    private fun size(path: String) = ImageOps.decode(File(path)).let { it.width to it.height }

    @Test
    fun `turned, then cropped, then shrunk`() {
        val variables = mutableMapOf("trigger.image" to picture(400, 200).absolutePath)

        val result = edit(mapOf("rotate" to "90", "crop" to "1:1", "max_edge" to "50"), variables)

        assertEquals(ActionResult.Success, result)
        assertEquals(50 to 50, size(variables.getValue("out")))
    }

    @Test
    fun `the order matters - cropping happens to the turned picture`() {
        val variables = mutableMapOf("trigger.image" to picture(400, 200).absolutePath)

        edit(mapOf("rotate" to "90", "crop" to "CUSTOM", "crop_ratio" to "1:4"), variables)

        // 200 × 400 after turning, so 1:4 is 100 × 400. Cropped before turning it would be 200 × 50.
        assertEquals(100 to 400, size(variables.getValue("out")))
    }

    @Test
    fun `shrinking never enlarges`() {
        val variables = mutableMapOf("trigger.image" to picture(40, 20).absolutePath)

        edit(mapOf("max_edge" to "4000"), variables)

        assertEquals(40 to 20, size(variables.getValue("out")))
    }

    @Test
    fun `a watermark changes the pixels and not the size`() {
        val source = picture(200, 100).absolutePath
        val variables = mutableMapOf("trigger.image" to source)

        edit(mapOf("text" to "NexFlow", "text_size" to "20", "position" to "CENTER"), variables)

        val result = ImageOps.decode(File(variables.getValue("out")))
        assertEquals(200 to 100, result.width to result.height)
        val changed = (0 until 200).any { x -> (0 until 100).any { y -> result.getPixel(x, y) != Color.BLUE } }
        assertTrue(changed)
    }

    @Test
    fun `a file outside the picture folder is not a source`() {
        val outside = File(context.filesDir, "private.png").apply { writeBytes(picture(10, 10).readBytes()) }
        val variables = mutableMapOf<String, String>()

        val result = edit(mapOf("source" to outside.absolutePath), variables)

        assertTrue(result is ActionResult.Failure)
        assertEquals(null, variables["out"])
    }

    @Test
    fun `a global output, a bad ratio or a non-picture fail`() {
        val source = mutableMapOf("trigger.image" to picture(10, 10).absolutePath)
        assertTrue(edit(mapOf("output_variable" to "g:x"), source) is ActionResult.Failure)
        assertTrue(edit(mapOf("crop" to "CUSTOM", "crop_ratio" to "wide"), source) is ActionResult.Failure)
        assertTrue(edit(mapOf("max_edge" to "big"), source) is ActionResult.Failure)
        val text = images.newFile("seed").apply { writeText("not a picture") }
        assertTrue(edit(mapOf("source" to text.absolutePath), source) is ActionResult.Failure)
    }
}
