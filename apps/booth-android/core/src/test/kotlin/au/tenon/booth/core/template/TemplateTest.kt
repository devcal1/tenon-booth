package au.tenon.booth.core.template

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TemplateTest {

    private fun load(name: String): Template =
        Template.parse(javaClass.getResource("/templates/$name.json")!!.readText())

    private val door = load("door")
    private val gallery = load("gallery")
    private val fill = Fill(name = "Neon Numbat", event = "14 Dec 2026")

    @Test fun `both shipped templates parse and validate clean`() {
        for (t in listOf(door, gallery)) {
            assertEquals(emptyList(), Layout.validate(t), t.template)
            assertEquals(Size(1200, 1800), t.sheet)
            assertEquals(300, t.dpi)
        }
    }

    @Test fun `twin cards take 3 poses and postcard 4`() {
        for (t in listOf(door, gallery)) {
            assertEquals(3, t.format("twin").poses)
            assertEquals(4, t.format("postcard").poses)
            assertEquals("4x6-div2", t.format("twin").printMode)
            assertEquals("4x6", t.format("postcard").printMode)
        }
    }

    @Test fun `radii accept one number or four`() {
        val plaque = door.format("postcard").zones.first { it.id == "plaque" }
        assertEquals(Radii(48, 48, 48, 48), plaque.r)
        val hero = door.format("twin").zones.first { it.id == "photo1" }
        assertEquals(Radii(180, 180, 18, 18), hero.r)
        assertTrue(gallery.format("twin").zones.first { it.id == "photo1" }.r.isZero)
    }

    @Test fun `twin card repeats every zone on both halves of the sheet`() {
        val placed = Layout.sheet(door, "twin", fill)
        val qrs = placed.filter { it.zone.role == Role.QR }
        assertEquals(listOf(552.0, 552.0 + 900), qrs.map { it.box.y })
        val photos = placed.filter { it.zone.role == Role.PHOTO }
        assertEquals(6, photos.size)
        assertTrue(placed.all { it.box.bottom <= 1800 })
    }

    @Test fun `optional and white-label zones drop out without moving others`() {
        val plain = Layout.sheet(door, "twin", fill).map { it.zone.id }
        assertTrue("tagline" !in plain)          // no tagline supplied
        assertTrue("overlay" !in plain)          // no overlay art
        assertTrue("byline" in plain)

        val wl = Layout.sheet(door, "twin", fill.copy(whiteLabel = true, tagline = "Sing it", hasOverlay = true))
        val ids = wl.map { it.zone.id }
        assertTrue("byline" !in ids)
        assertTrue("tagline" in ids)
        assertTrue("overlay" in ids)
        val qr = wl.first { it.zone.role == Role.QR }.box
        assertEquals(Box(867.0, 552.0, 210.0, 210.0), qr)
    }

    @Test fun `text zones are filled from the venue`() {
        val p = Layout.sheet(door, "postcard", fill).associateBy { it.zone.id }
        assertEquals("Neon Numbat", p["name"]?.text)
        assertEquals("14 Dec 2026", p["event"]?.text)
        assertEquals(Fill.DEFAULT_MESSAGE, p["message"]?.text)
        assertEquals("Scan for your photos", p["qrcaption"]?.text)
        assertEquals("by Scooch", p["byline"]?.text)
        assertNull(p["tagline"])
    }

    @Test fun `cover crop fills the zone without stretching`() {
        // 1600x1200 camera frame into the Doorway hero (720x540): same 4:3, uses the whole frame.
        assertEquals(Box(0.0, 0.0, 1600.0, 1200.0), Layout.coverCrop(1600, 1200, 720.0, 540.0))
        // Into a 354x258 small window: slightly wider, so a little is cropped top/bottom.
        val c = Layout.coverCrop(1600, 1200, 354.0, 258.0)
        assertEquals(1600.0, c.w, 1e-9)
        assertEquals(354.0 / 258.0, c.w / c.h, 1e-9)
        assertEquals((1200 - c.h) / 2, c.y, 1e-9)
    }

    @Test fun `focus keeps heads when cropping`() {
        val centre = Layout.coverCrop(1600, 1200, 400.0, 150.0)
        val heads = Layout.coverCrop(1600, 1200, 400.0, 150.0, listOf(0.5, 0.3))
        assertTrue(heads.y < centre.y)
        assertEquals(0.3 * 1200 - heads.h / 2, heads.y, 1e-9)
        // A focus near the edge clamps inside the photo.
        val top = Layout.coverCrop(1600, 1200, 400.0, 200.0, listOf(0.5, 0.0))
        assertEquals(0.0, top.y, 1e-9)
    }

    @Test fun `contain fit centres a logo without stretching`() {
        val b = Layout.containFit(400, 100, Box(867.0, 108.0, 210.0, 156.0))
        assertEquals(210.0, b.w, 1e-9)
        assertEquals(52.5, b.h, 1e-9)
        assertEquals(108.0 + (156 - 52.5) / 2, b.y, 1e-9)
    }

    @Test fun `validate catches bad templates`() {
        val f = door.format("twin")
        val broken = door.copy(formats = mapOf("twin" to f.copy(zones = f.zones.map {
            when (it.id) {
                "qr" -> it.copy(x = 1100)                 // off the piece and into the safe margin
                "photo3" -> it.copy(pose = 2)            // pose 2 twice, 3 missing
                else -> it
            }
        })))
        val problems = Layout.validate(broken)
        assertNotNull(problems.find { "qr: outside the piece" in it })
        assertNotNull(problems.find { "safe margin" in it })
        assertNotNull(problems.find { "poses must be 1..N" in it })
    }

    @Test fun `round trips through json`() {
        val again = Template.parse(Template.json.encodeToString(Template.serializer(), door))
        assertEquals(door, again)
    }

    @Test fun `print sizes at 300 dpi`() {
        assertEquals(1200, Layout.px(4.0))
        assertEquals(1800, Layout.px(6.0))
        assertEquals(210, Layout.px(0.7))
    }
}
