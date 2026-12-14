package au.tenon.booth.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrixColorFilter
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import au.tenon.booth.core.flow.BoothMode
import au.tenon.booth.core.flow.Prices
import au.tenon.booth.core.flow.Product
import au.tenon.booth.core.flow.Session
import au.tenon.booth.core.flow.State
import au.tenon.booth.core.flow.Timer
import au.tenon.booth.core.template.Fill
import au.tenon.booth.core.template.Palette
import au.tenon.booth.core.template.Qr
import au.tenon.booth.core.template.Template
import au.tenon.booth.hw.FakeCamera
import au.tenon.booth.print.Looks
import au.tenon.booth.print.PrintJob
import au.tenon.booth.print.PrintRenderer
import au.tenon.booth.print.ScoochMark
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

/**
 * Renders every booth screen at the tablet's 1280x800 and saves PNGs to app/build/screens/ for the
 * Stage 2 review page. Uses the AI mockup photos from review/stage1/photos/ when they exist
 * (local only), otherwise the fake camera's frames.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-mdpi")
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/screens").apply { mkdirs() }
    private val printType by lazy { au.tenon.booth.print.PrintType.fredoka(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().assets) }
    private val dir = Files.createTempDirectory("shots").toFile()
    private val mockups = File("../../../review/stage1/photos")
    private fun photoFile(id: String, pose: Int) = File(dir, "$id-$pose.jpg")

    private fun session(p: Product, captured: Int = p.poses, filter: Int = 0): Session {
        val id = "K7M2Q9XA4R"
        val cam = FakeCamera(millis = 0)
        for (pose in 1..p.poses) {
            val f = photoFile(id, pose)
            if (f.exists()) continue
            val real = File(mockups, "a$pose.jpg")
            if (real.exists()) real.copyTo(f) else runBlocking { cam.capture(f) }
        }
        return Session(id, p, if (p == Product.TwinCards) 500 else 700, captured = (1..captured).toSet(), filter = filter)
    }

    private fun sheetFor(s: Session, template: String = "door"): File {
        val t = Template.parse(javaClass.getResource("/templates/$template.json")!!.readText())
        val photos = (1..s.product.poses).map { BitmapFactory.decodeFile(photoFile(s.id, it).path) }
        val bmp = PrintRenderer.render(PrintJob(
            t, if (s.product == Product.TwinCards) "twin" else "postcard",
            Fill("Scooch", "Mon 14 Dec 2026", tagline = "Photo booth · Room for one more"), Palette.HOUSE, photos,
            Qr.galleryUrl("https://scooch.example", s.id), logo = ScoochMark.bitmap(600),
            photoFilter = Looks[s.filter].matrix?.let { ColorMatrixColorFilter(it) },
            type = printType,
        ))
        return File(dir, "sheet-${s.product}-${s.filter}.png").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun shot(name: String, state: State, sheet: File? = null, free: Boolean = false) {
        val env = ScreenEnv(
            send = {}, photo = ::photoFile, sheet = sheet, prices = Prices(), freeEvent = free,
            galleryUrl = { Qr.galleryUrl("https://scooch.example", it) }, recompose = {},
        )
        rule.mainClock.autoAdvance = false
        rule.setContent { DesignCanvas { Screen(state, env) } }
        // Images decode on a background thread: give them real time, then a frame.
        repeat(6) { Thread.sleep(150); rule.mainClock.advanceTimeBy(100) }
        rule.waitForIdle()
        // Draw the view in software (Compose's captureToImage waits for a frame Robolectric never sends).
        val root = rule.activity.findViewById<ViewGroup>(android.R.id.content)
        val img = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { root.draw(android.graphics.Canvas(img)) }
        File(out, "$name.png").outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun t(ms: Long) = Timer(1, ms)

    @Test fun s00_attract() = shot("00-attract", State.Attract(BoothMode.Normal))
    @Test fun s01_attractDigital() = shot("01-attract-digital-only", State.Attract(BoothMode.DigitalOnlyToday))
    @Test fun s02_backSoon() = shot("02-back-soon", State.Attract(BoothMode.BackSoon))
    @Test fun s10_choose() = shot("10-choose", State.Choose(BoothMode.Normal, t(30_000)))
    @Test fun s11_chooseDigital() = shot("11-choose-digital-only", State.Choose(BoothMode.DigitalOnlyToday, t(30_000)))
    @Test fun s20_pay() = shot("20-pay", State.Pay(Product.TwinCards, 500, t(60_000)))
    @Test fun s21_free() = shot("21-on-the-house", State.OnTheHouse(session(Product.TwinCards, 0), t(4_000)), free = true)
    @Test fun s22_declined() = shot("22-declined", State.Declined(Product.TwinCards, t(30_000)))
    @Test fun s30_ready() = shot("30-get-ready", State.GetReady(session(Product.TwinCards, 0), t(30_000)))
    @Test fun s40_countdown() = shot("40-countdown", State.Countdown(session(Product.TwinCards, 1), 2, t(5_000)))
    @Test fun s41_eyesUp() = shot("41-countdown-eyes-up", State.Countdown(session(Product.TwinCards, 1), 2, t(900)))
    @Test fun s42_preview() = shot("42-preview", State.Preview(session(Product.TwinCards, 2), 2, true, t(4_000)))
    @Test fun s50_reviewTwin() { val s = session(Product.TwinCards); shot("50-review-twin", State.Review(s, t(45_000)), sheetFor(s)) }
    @Test fun s51_reviewNoir() { val s = session(Product.TwinCards, filter = 2); shot("51-review-twin-noir", State.Review(s, t(45_000)), sheetFor(s)) }
    @Test fun s52_reviewPostcard() { val s = session(Product.Postcard); shot("52-review-postcard", State.Review(s, t(45_000)), sheetFor(s)) }
    @Test fun s53_reviewDigital() = shot("53-review-digital", State.Review(session(Product.DigitalOnly, filter = 1), t(45_000)))
    @Test fun s54_payExtras() = shot("54-pay-extras", State.PayExtras(session(Product.TwinCards), 2, 600, t(20_000)))
    @Test fun s60_printing() { val s = session(Product.TwinCards); shot("60-printing", State.Printing(s, 1), sheetFor(s)) }
    @Test fun s70_thanks() = shot("70-thank-you", State.ThankYou(session(Product.TwinCards), t(20_000)))
    @Test fun s80_printFailed() = shot("80-print-failed", State.PrintFailed(session(Product.TwinCards), 500, false, t(30_000)))
    @Test fun p00_printSheets() {
        for (tpl in listOf("door", "gallery")) for (p in listOf(Product.TwinCards, Product.Postcard)) {
            val s = session(p)
            sheetFor(s, tpl).copyTo(File(out, "print-$tpl-${if (p == Product.TwinCards) "twin" else "postcard"}.png"), overwrite = true)
        }
    }

    /** Text-free sheets plus their text zones, for trying print fonts in review/stage2/fonts.html. */
    @Test fun p01_textFreeSheets() {
        val dir = File(out, "fonts").apply { mkdirs() }
        val zones = org.json.JSONArray()
        for (tpl in listOf("door", "gallery")) for (p in listOf(Product.TwinCards, Product.Postcard)) {
            val s = session(p)
            val fmt = if (p == Product.TwinCards) "twin" else "postcard"
            val t = Template.parse(javaClass.getResource("/templates/$tpl.json")!!.readText())
            val photos = (1..p.poses).map { BitmapFactory.decodeFile(photoFile(s.id, it).path) }
            val bmp = PrintRenderer.render(PrintJob(
                t, fmt, Fill("Scooch", "Mon 14 Dec 2026", tagline = "Photo booth · Room for one more"), Palette.HOUSE, photos,
                Qr.galleryUrl("https://scooch.example", s.id), logo = ScoochMark.bitmap(600),
                textOut = { z, colour ->
                    zones.put(org.json.JSONObject()
                        .put("sheet", "$tpl-$fmt").put("role", z.zone.role).put("text", z.text)
                        .put("x", z.box.x).put("y", z.box.y).put("w", z.box.w).put("h", z.box.h)
                        .put("align", z.zone.align ?: "left").put("lines", z.zone.lines ?: 1)
                        .put("colour", "#%06x".format(colour and 0xFFFFFF)))
                },
            ))
            File(dir, "$tpl-$fmt.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        File(dir, "zones.js").writeText("window.ZONES = ${zones.toString(1)};\n")
    }

    @Test fun s81_cameraFailed() = shot("81-camera-failed", State.CameraFailed(500, t(20_000)))
}
