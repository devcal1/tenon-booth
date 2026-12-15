package au.tenon.booth.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrixColorFilter
import androidx.test.core.app.ApplicationProvider
import au.tenon.booth.core.template.Fill
import au.tenon.booth.core.template.Palette
import au.tenon.booth.core.template.Qr
import au.tenon.booth.core.template.Template
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Sheets for the Stage 3 soak test (decision 2026-12-15: 20 prints from the AI mockup photos).
 * Runs only with SOAK=1. Writes app/build/soak/NN-....png plus manifest.tsv (file, print mode).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SoakSheets {
    private val photos = File("../../../review/stage1/photos")

    private val lark = Palette(
        paper = Palette.hex("#f5efe3"), ink = Palette.hex("#2a211c"), accent = Palette.hex("#7b2436"),
        flood = Palette.hex("#5e1a2a"), plaque = Palette.hex("#f7f2e8"), plaqueInk = Palette.hex("#2a211c"),
        plaqueAccent = Palette.hex("#7b2436"),
    )
    private val putt = Palette(
        paper = Palette.hex("#120a2a"), ink = Palette.hex("#ffffff"), accent = Palette.hex("#2de2e6"),
        flood = Palette.hex("#120a2a"), plaque = Palette.hex("#ffffff"), plaqueInk = Palette.hex("#120a2a"),
        plaqueAccent = Palette.hex("#c81f78"),
    )
    private val venues = listOf(
        Fill("Scooch", "Tue 15 Dec 2026", tagline = "Photo booth · Room for one more") to Palette.HOUSE,
        Fill("The Lark Wine Bar", "Mia’s 21st", tagline = "Wine bar · Paddington", message = "Cheers to Mia!") to lark,
        Fill("Café Zür Ābele & Sons’ Mini Golf", "Tue 15 Dec 2026", tagline = "18 holes · Glow in the dark") to putt,
    )

    @Test fun writeSoakSheets() {
        assumeTrue("set SOAK=1 to make soak sheets", System.getenv("SOAK") == "1")
        val out = File("build/soak").apply { deleteRecursively(); mkdirs() }
        val type = PrintType.fredoka(ApplicationProvider.getApplicationContext<Context>().assets)
        val logo = ScoochMark.bitmap(600)
        val groups = listOf("a", "b", "c", "d", "f", "g")
        val manifest = StringBuilder()
        for (i in 0 until 20) {
            val group = groups[i % groups.size]
            val twin = i % 2 == 0
            val tpl = if ((i / 2) % 2 == 0) "door" else "gallery"
            val look = i % Looks.all.size
            val (fill, palette) = venues[i % venues.size]
            val fmt = if (twin) "twin" else "postcard"
            val t = Template.parse(javaClass.getResource("/templates/$tpl.json")!!.readText())
            val poses = if (twin) 3 else 4
            val pics = (1..poses).map { BitmapFactory.decodeFile(File(photos, "$group$it.jpg").path) ?: error("missing $group$it.jpg") }
            val bmp = PrintRenderer.render(PrintJob(
                t, fmt, fill, palette, pics, Qr.galleryUrl("https://scooch.example", "SOAK%02d".format(i + 1)),
                logo = logo, photoFilter = Looks[look].matrix?.let { ColorMatrixColorFilter(it) }, type = type,
            ))
            val name = "%02d-%s-%s-%s-%s.png".format(i + 1, group, tpl, fmt, Looks[look].name.lowercase())
            File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            manifest.append(name).append('\t').append(t.format(fmt).printMode).append('\n')
        }
        File(out, "manifest.tsv").writeText(manifest.toString())
    }
}
