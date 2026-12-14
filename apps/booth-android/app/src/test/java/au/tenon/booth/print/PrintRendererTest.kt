package au.tenon.booth.print

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import au.tenon.booth.core.template.Fill
import au.tenon.booth.core.template.Palette
import au.tenon.booth.core.template.Template
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Renders real sheets on the JVM (Robolectric native graphics) and checks them pixel by pixel.
 * Sample PNGs land in app/build/renders/ for a human look.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PrintRendererTest {

    private fun template(name: String) =
        Template.parse(javaClass.getResource("/templates/$name.json")!!.readText())

    private val door = template("door")
    private val gallery = template("gallery")

    // Fictional venues from review/stage1/templates.html.
    private val neon = Palette(
        paper = Palette.hex("#120a2a"), ink = Palette.hex("#ffffff"), accent = Palette.hex("#2de2e6"),
        flood = Palette.hex("#120a2a"), plaque = Palette.hex("#ffffff"), plaqueInk = Palette.hex("#120a2a"),
        plaqueAccent = Palette.hex("#c81f78"),
    )
    private val quoll = Palette(
        paper = Palette.hex("#f5efe3"), ink = Palette.hex("#2a211c"), accent = Palette.hex("#7b2436"),
        flood = Palette.hex("#5e1a2a"), plaque = Palette.hex("#f7f2e8"), plaqueInk = Palette.hex("#2a211c"),
        plaqueAccent = Palette.hex("#7b2436"),
    )

    /** A stand-in 1600x1200 camera frame: a solid colour with a darker "head" band near the top. */
    private fun fakePhoto(argb: Int): Bitmap {
        val b = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(argb)
        c.drawCircle(800f, 420f, 220f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 })
        return b
    }

    private val photos = listOf(0xFFE8A87C, 0xFF7CB7E8, 0xFF9CE87C, 0xFFE87CC8).map { fakePhoto(it.toInt()) }

    private fun logo(): Bitmap {
        val b = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
        Canvas(b).drawCircle(150f, 100f, 90f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF4FA3.toInt() })
        return b
    }

    private val url = "https://scooch.example/g/S7K2QX"

    private fun job(t: Template, format: String, palette: Palette, fill: Fill = Fill("Neon Numbat", "Tash’s 30th · 14 Dec 2026", tagline = "Karaoke · Cocktails · Till late")) =
        PrintJob(t, format, fill, palette, photos, url, logo = logo())

    private fun save(name: String, b: Bitmap) {
        val dir = File("build/renders").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun decodeQr(b: Bitmap, x: Int, y: Int, size: Int): String {
        val px = IntArray(size * size)
        b.getPixels(px, 0, size, x, y, size, size)
        val src = RGBLuminanceSource(size, size, px)
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(src))).text
    }

    private fun rgb(b: Bitmap, x: Int, y: Int) = b.getPixel(x, y) and 0xFFFFFF

    /**
     * The tablet camera has a fine 4-row brightness pattern. Shrunk into a small window it must stay
     * invisible, not turn into stripes (seen on the first booth prints, 2026-12-15).
     */
    @Test fun finePhotoPatternDoesNotBecomeStripes() {
        val striped = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        val c = Canvas(striped)
        val light = Paint().apply { color = 0xFFC8C8C8.toInt() }
        val dark = Paint().apply { color = 0xFF646464.toInt() }
        for (y in 0 until 1200) c.drawRect(0f, y.toFloat(), 1600f, y + 1f, if (y % 4 < 2) light else dark)
        val sheet = PrintRenderer.render(PrintJob(door, "twin", Fill("Neon Numbat", "14 Dec 2026"), neon, List(3) { striped }, url))
        // Row brightness down the middle of the small pose-2 window (x 45..399, y 597..855).
        val rows = (640 until 820).map { y -> (150 until 300).sumOf { x -> sheet.getPixel(x, y) and 0xFF } / 150.0 }
        val mean = rows.average()
        val worst = rows.maxOf { kotlin.math.abs(it - mean) }
        // The test stripes are 100 levels apart (the real camera's are ~10x fainter). Unfixed this is ~50;
        // averaging leaves ~6, because a window row covers ~4.5 photo rows, not a whole number of repeats.
        assertTrue(worst < 10, "rows vary by up to $worst levels: the pattern shows as stripes")
    }

    @Test fun doorwayTwinCards() {
        val b = PrintRenderer.render(job(door, "twin", neon))
        save("door-twin-neon", b)
        assertEquals(1200, b.width); assertEquals(1800, b.height)
        // Flood colour in the margin on both halves; plaque is light.
        assertEquals(0x120a2a, rgb(b, 10, 10))
        assertEquals(0x120a2a, rgb(b, 10, 910))
        assertEquals(0xffffff, rgb(b, 800, 500))
        // Photo 1 is in its window (orange stand-in), on both cards.
        assertEquals(rgb(photos[0], 100, 1100), rgb(b, 300, 560))
        assertEquals(rgb(b, 300, 560), rgb(b, 300, 560 + 900))
        // The QR scans on both cards.
        assertEquals(url, decodeQr(b, 867, 552, 210))
        assertEquals(url, decodeQr(b, 867, 552 + 900, 210))
    }

    @Test fun doorwayPostcard() {
        val b = PrintRenderer.render(job(door, "postcard", neon))
        save("door-postcard-neon", b)
        assertEquals(url, decodeQr(b, 852, 1476, 240))
        // Arch: the hero's top-left corner shows the flood, its middle shows the photo.
        assertEquals(0x120a2a, rgb(b, 60, 60))
        assertEquals(rgb(photos[0], 100, 1100), rgb(b, 600, 860))
    }

    @Test fun galleryTwinAndPostcard() {
        val fill = Fill("The Quiet Quoll", "Saturday 14 December 2026", tagline = "Wine bar · Cellar door")
        val twin = PrintRenderer.render(job(gallery, "twin", quoll, fill))
        save("gallery-twin-quoll", twin)
        assertEquals(0xf5efe3, rgb(twin, 20, 20))
        assertEquals(url, decodeQr(twin, 929, 633, 210))
        val post = PrintRenderer.render(job(gallery, "postcard", quoll, fill))
        save("gallery-postcard-quoll", post)
        assertEquals(url, decodeQr(post, 885, 1368, 240))
    }

    @Test fun houseStyleLogoOnlyAndWhiteLabel() {
        val house = PrintRenderer.render(job(door, "twin", Palette.HOUSE, Fill("Scooch", "Sat 14 Dec 2026", tagline = "Photo booth · Room for one more")))
        save("door-twin-house", house)
        val plain = PrintRenderer.render(job(door, "twin", Palette.logoOnly("#ff4fa3"), Fill("Neon Numbat", "Sat 14 Dec 2026", whiteLabel = true)))
        save("door-twin-logo-only-white-label", plain)
        assertEquals(0xff4fa3, rgb(plain, 10, 10))
        // White-label leaves the byline space empty: plain plaque colour.
        assertTrue((794..821).all { y -> rgb(plain, 970, y) == 0xffffff })
    }

    @Test fun filterChangesPhotosOnly() {
        val bw = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        val b = PrintRenderer.render(job(door, "twin", neon).let {
            PrintJob(it.template, it.format, it.fill, it.palette, it.photos, it.qrText, it.logo, photoFilter = bw)
        })
        save("door-twin-neon-bw", b)
        val p = b.getPixel(300, 560)
        val r = (p shr 16) and 0xff; val g = (p shr 8) and 0xff; val bl = p and 0xff
        assertTrue(kotlin.math.abs(r - g) <= 2 && kotlin.math.abs(g - bl) <= 2, "photo should be grey")
        assertEquals(0x120a2a, rgb(b, 10, 10))   // venue flood stays in colour
    }
}
