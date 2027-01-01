package fr.foulee.app

import android.graphics.Bitmap
import android.util.Base64
import fr.foulee.app.ui.RewindCapture
import fr.foulee.app.ui.RewindPage
import fr.foulee.app.ui.sameStory
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RewindPageTest {
    @Test
    fun `the template of the assets is the one of the tool, filled with its fingerprint`() {
        val template = RewindPage.template(contexte)
        assertEquals(fixture("outils/rewind/gabarit.html"), template)
        val html = RewindPage.fill(template, """{"nom":"</script><img>"}""")
        assertFalse(html.contains("__DONNEES__"))
        assertFalse(html.contains("__CSP_SCRIPT__"))
        assertFalse(html.contains("</script><img"))
        val script = html.substringAfter("<script>").substringBefore("</script>")
        val fingerprint = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(script.toByteArray()), Base64.NO_WRAP)
        assertTrue(html.contains("script-src 'sha256-$fingerprint'"))
    }

    private fun png(width: Int, height: Int): String {
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    @Test
    fun `only the picture of a slide is taken from the page`() {
        val slide = png(RewindPage.WIDTH, RewindPage.HEIGHT)
        assertNotNull(RewindPage.slide(0, slide))
        assertNull(RewindPage.slide(-1, slide))
        assertNull(RewindPage.slide(100, slide))
        assertNull(RewindPage.slide(0, png(10, 10)))
        assertNull(RewindPage.slide(0, "pas une image"))
        assertNull(RewindPage.slide(0, null))
    }

    @Test
    fun `new traces alone do not restart the story`() {
        assertTrue(sameStory("""{"km":1,"traces":[]}""", """{"km":1,"traces":[1]}"""))
        assertFalse(sameStory("""{"km":1}""", """{"km":2}"""))
    }

    @Test
    fun `one colour everywhere is not a picture`() {
        val bitmap = Bitmap.createBitmap(108, 192, Bitmap.Config.ARGB_8888)
        assertTrue(RewindCapture.isBlank(bitmap))
        bitmap.eraseColor(-1)
        assertTrue(RewindCapture.isBlank(bitmap))
        for (x in 0 until 108) for (y in 0 until 96) bitmap.setPixel(x, y, 0xFF000000.toInt())
        assertFalse(RewindCapture.isBlank(bitmap))
    }
}
