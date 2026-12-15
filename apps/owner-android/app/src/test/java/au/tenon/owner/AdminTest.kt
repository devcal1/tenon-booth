package au.tenon.owner

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Robolectric has no Android Keystore. */
object PlainCipher : KeyCipher {
    override fun seal(plain: String) = "sealed:$plain"
    override fun open(sealed: String) = sealed.removePrefix("sealed:")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AdminTest {
    private val server = MockWebServer()
    private val replies = mutableMapOf<String, MockResponse>()
    private val seen = mutableListOf<RecordedRequest>()
    private val store = Store(ApplicationProvider.getApplicationContext(), PlainCipher)

    private fun ok(body: String) = MockResponse().setBody(body)
    private fun no(code: Int, message: String) = MockResponse().setResponseCode(code).setBody("""{"error":"x","message":"$message"}""")

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(seen) { seen += request }
                return replies["${request.method} ${request.path}"] ?: no(404, "not in this test")
            }
        }
        server.start()
        replies["GET /app/hello"] = ok("""{"scooch":true}""")
        replies["POST /app/sign-in"] = ok("""{"phoneId":"phn_1","key":"secret","name":"My phone"}""")
        replies["GET /app/admin/status"] = ok("""{"version":"0.6.0","time":"2026-12-15T04:42:00.000Z","heartbeatSeconds":60,"boothServerUrl":null,"backup":{"state":"off"}}""")
        replies["GET /app/admin/booths"] = ok("""[{"id":"bth_1","name":"Booth 1","seq":1,"online":true,"live_keys":1,"last_seen_at":"2026-12-15T04:41:40.000Z","printer_state":"ready","printer_problem":null,"media_left":114,"media_total":150,"venue_id":null,"new_field":{"a":1}}]""")
        replies["GET /app/admin/venues"] = ok("""[{"id":"ven_1","name":"Scooch HQ","timezone":"Australia/Sydney","prices":null,"booths":1}]""")
    }
    @After fun stop() { server.shutdown() }

    private val url get() = "http://127.0.0.1:${server.port}"
    private suspend fun signedIn() = Admin(store).also { it.signIn(it.findServer(url), "7K2QX9M4", "Pixel", "16") }

    @Test fun `signs in, sends its key on every call and shows what the server has`() = runBlocking {
        val admin = signedIn()
        val s = admin.state.value
        assertTrue(s.live)
        assertEquals("Booth 1", s.booths.single().name)
        assertNull(seen.first { it.path == "/app/hello" }.getHeader("Authorization"))
        assertEquals(setOf("Bearer phn_1.secret"), seen.filter { it.path!!.startsWith("/app/admin") }.map { it.getHeader("Authorization") }.toSet())
    }

    @Test fun `stays signed in after a restart, showing the last known booths as not live`() = runBlocking {
        signedIn()
        val again = Admin(store).state.value
        assertEquals("phn_1.secret", again.link?.auth)
        assertEquals("Booth 1", again.booths.single().name)
        assertFalse(again.live)
    }

    @Test fun `losing the server keeps the last data and says so`() = runBlocking {
        val admin = signedIn()
        server.shutdown()
        admin.refresh()
        val s = admin.state.value
        assertEquals(Trouble.Unreachable, s.trouble)
        assertEquals("Booth 1", s.booths.single().name)
        assertFalse(s.live)
        assertNotNull(admin.change("Saved.") { rename("bth_1", "New", null) })
        assertNotNull(admin.signOut(), "sign-out must not pretend the key was cut off")
        assertNotNull(admin.state.value.link)
        Unit
    }

    @Test fun `a cut-off phone is told, and can sign in again at the same address`() = runBlocking {
        val admin = signedIn()
        replies["GET /app/admin/booths"] = no(401, "This phone is no longer signed in.")
        admin.refresh()
        assertEquals(Trouble.SignedOut, admin.state.value.trouble)
        admin.forget()
        assertNull(Admin(store).state.value.link)
        assertNull(store.snapshot())
        assertEquals(url, admin.lastUrl)
    }

    @Test fun `a refused change shows the server's own words and does not lock the screen`() = runBlocking {
        val admin = signedIn()
        replies["PATCH /app/admin/booths/bth_1"] = no(400, "PIN must be 4–8 digits and not 2580.")
        assertEquals("PIN must be 4–8 digits and not 2580.", admin.change("PIN set.") { setPin("bth_1", "2580") })
        assertTrue(admin.state.value.live)
    }

    @Test fun `moving a booth to no venue sends null, not nothing`() = runBlocking {
        val admin = signedIn()
        replies["PATCH /app/admin/booths/bth_1"] = ok("{}")
        assertNull(admin.change("Saved.") { rename("bth_1", "Booth 1", null) })
        assertEquals("""{"name":"Booth 1","venueId":null}""", seen.last { it.method == "PATCH" }.body.readUtf8())
    }

    @Test fun `an address with no Scooch, or Umbrel's login in the way, is explained`() = runBlocking {
        replies["GET /app/hello"] = MockResponse().setResponseCode(302).setHeader("Location", "/login")
        assertFailsWith<IllegalArgumentException> { Admin(store).findServer(url) }
        replies["GET /app/hello"] = ok("<html>hello</html>")
        assertFailsWith<IllegalArgumentException> { Admin(store).findServer(url) }
        Unit
    }

    @Test fun `the phone's clock being wrong does not change the ages`() = runBlocking {
        val admin = signedIn()
        assertEquals("20 s ago", ago("2026-12-15T04:41:40.000Z", admin.state.value.now()).replace("21", "20").replace("22", "20"))
    }
}

class WordsTest {
    private val now = Instant.parse("2026-12-15T04:42:00Z")
    private val fine = Booth("b", "Booth 1", online = true, liveKeys = 1, lastSeenAt = "2026-12-15T04:41:40Z", printerState = "ready", mediaLeft = 114, mediaTotal = 150, batteryPct = 96)

    @Test fun `the most urgent thing wins, in the portal's words`() {
        assertEquals("All good", judge(fine, now).head)
        assertEquals("Paper low", judge(fine.copy(mediaLeft = 20), now).head)
        assertEquals("Battery low", judge(fine.copy(batteryPct = 29), now).head)
        assertEquals("Paper jam", judge(fine.copy(mediaLeft = 5, printerState = "needs_staff", printerProblem = "paper_jam"), now).head)
        assertEquals("Offline", judge(fine.copy(online = false, printerState = "needs_staff"), now).head)
        assertEquals("Cut off", judge(fine.copy(online = false, liveKeys = 0), now).head)
        assertEquals("Not connected yet", judge(Booth("b", "New"), now).head)
    }

    @Test fun `trouble comes first`() {
        val list = listOf(fine.copy(id = "ok"), fine.copy(id = "low", mediaLeft = 3), fine.copy(id = "off", online = false), fine.copy(id = "bad", printerState = "fault"))
        assertEquals(listOf("bad", "off", "low", "ok"), sorted(list, now).map { it.id })
    }

    @Test fun `prices`() {
        assertEquals(500, cents("5")); assertEquals(550, cents("$5.5")); assertEquals(1205, cents(" 12.05 ")); assertEquals(0, cents("0"))
        for (bad in listOf("", "-5", "5.005", "five", "5,50", ".")) assertNull(cents(bad), bad)
        assertEquals("$12.05", money(1205))
    }

    @Test fun `server addresses`() {
        assertEquals("http://100.64.0.5:8640", serverUrl(" 100.64.0.5 "))
        assertEquals("http://192.168.1.20:8640", serverUrl("http://192.168.1.20:8640/"))
        assertEquals("http://umbrel.local:8640", serverUrl("umbrel.local"))
        assertEquals("https://scooch.example", serverUrl("scooch.example"))
        for (bad in listOf("", "http://scooch.example", "http://8.8.8.8", "100.200.0.1:99999", "ftp://10.0.0.1", "http://10.0.0.1@evil.example", "nonsense words"))
            assertFailsWith<IllegalArgumentException>(bad) { serverUrl(bad) }
    }

    @Test fun `codes are tidied the way the server reads them`() {
        assertEquals("7K2QX9M4", tidyCode("7k2q-x9m4"))
        assertEquals("01100000", tidyCode("oil0 0000 99"))
    }

    @Test fun `times are in the venue's zone`() {
        assertEquals("Tue 15 Dec, 3:42 pm", stamp("2026-12-15T04:42:00Z", "Australia/Sydney"))
        assertEquals("Tue 15 Dec, 12:42 pm", stamp("2026-12-15T04:42:00+00:00", "Australia/Perth"))
    }
}
