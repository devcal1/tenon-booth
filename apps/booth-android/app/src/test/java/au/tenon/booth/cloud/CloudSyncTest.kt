package au.tenon.booth.cloud

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import au.tenon.booth.core.flow.Product
import au.tenon.booth.core.flow.Session
import au.tenon.booth.data.BoothDb
import au.tenon.booth.data.SessionContext
import au.tenon.booth.data.SessionStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * CloudSync against a fake server that behaves like apps/api (same paths and JSON). The real
 * server's own behaviour is covered by its integration tests; this checks the booth's side.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudSyncTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val db = Room.inMemoryDatabaseBuilder(context, BoothDb::class.java)
        .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    private val root = Files.createTempDirectory("booth").toFile()
    private var clock = 1_800_000_000_000L
    private val sessions = SessionStore(db, root, now = { clock }, context = { SessionContext("ven_1", null, "door", false) })
    private val cloudStore = CloudStore(context, PlainCipher()).also { it.forget() }
    private val server = MockWebServer()
    private val fake = FakeServer()
    private var idle = true
    private val configs = mutableListOf<CloudConfig>()

    private val sync = CloudSync(
        store = cloudStore, db = db, sessions = sessions, crashDir = File(root, "crashes"), appVersion = "0.4.0",
        device = DeviceInfo("test", "15", "0.4.0"),
        beat = { BeatInfo(PrinterBeat("ready", null, 100, 150), "Normal", true, 1000, 90) },
        isIdle = { idle }, onConfig = { configs += it }, now = { clock }, chunkBytes = 1000,
    )

    init { server.dispatcher = fake; server.start() }
    @After fun close() { server.shutdown(); db.close() }

    private val url get() = server.url("/").toString()

    @Test fun `enrols with the code and keeps the key`() = runTest {
        assertEquals("Booth 2 · Holey Moley", sync.enrol(url, "7k2q-x9m4"))
        val link = cloudStore.link()!!
        assertEquals("bth_TEST000001", link.boothId)
        assertEquals("bth_TEST000001.secret-key", link.auth)
        assertEquals("7K2Q-X9M4", fake.enrolCode)
    }

    @Test fun `a pass sends heartbeat, gets config, then events and sessions`() = runTest {
        sync.enrol(url, "7K2Q-X9M4")
        sync.record("session.product_chosen", null, mapOf("product" to "TwinCards"))
        sessions.save(Session("KQEDQNEHCK", Product.TwinCards, 500, captured = setOf(1, 2, 3), retaken = setOf(2), filter = 2))
        sessions.close("KQEDQNEHCK", "ok", sheetsPrinted = 1)

        sync.syncOnce()
        assertNull(cloudStore.lastError)
        assertEquals("v1", cloudStore.config()!!.version)
        assertEquals(listOf("v1"), configs.map { it.version })
        assertEquals("Bearer bth_TEST000001.secret-key", fake.lastAuth)
        assertEquals(1, fake.events.size)
        assertEquals("session.product_chosen", fake.events[0])
        val s = fake.sessions.single()
        assertEquals("ven_1", s["venueId"]!!.jsonPrimitive.content)
        assertEquals("3", s["poses"]!!.jsonPrimitive.content)
        assertEquals("1", s["retakes"]!!.jsonPrimitive.content)
        assertEquals("1", s["sheetsPrinted"]!!.jsonPrimitive.content)

        // Nothing new: no second config download, nothing re-sent.
        sync.syncOnce()
        assertEquals(1, configs.size)
        assertEquals(1, fake.sessions.size)
        assertEquals(0, sync.status.value.waitingEvents)
    }

    @Test fun `photos upload in chunks and resume after the server lost a chunk`() = runTest {
        sync.enrol(url, "7K2Q-X9M4")
        sessions.save(Session("KQEDQNEHCK", Product.TwinCards, 500, captured = setOf(1)))
        val photo = sessions.photo("KQEDQNEHCK", 1).apply { writeBytes(ByteArray(3500) { (it % 251).toByte() }) }
        sessions.close("KQEDQNEHCK", "ok")
        fake.loseChunkAt = 2000

        idle = false
        sync.syncOnce()
        assertTrue(fake.files.isEmpty(), "no uploads while a guest is using the booth")

        idle = true
        sync.syncOnce()
        assertNull(cloudStore.lastError)
        assertTrue(fake.files.values.single().contentEquals(photo.readBytes()))
        assertEquals(0, sync.status.value.waitingUploads)
    }

    @Test fun `old photos are cleaned up only while idle, at most hourly`() = runTest {
        fun sent(id: String) = sessions.photo(id, 1).apply { writeText("x") }
        suspend fun add(id: String) { sessions.save(Session(id, Product.TwinCards, 500, captured = setOf(1))); sessions.close(id, "ok"); db.sessions().uploaded(id, clock) }
        add("a"); add("b")
        val a = sent("a")
        clock += SessionStore.KEEP_SENT_MS
        idle = false
        sync.tidyPhotos()
        assertTrue(a.exists(), "not while a guest is using the booth")
        idle = true
        sync.tidyPhotos()
        assertTrue(!a.exists())
        val b = sent("b")
        clock += 3600_000 - 1
        sync.tidyPhotos()
        assertTrue(b.exists(), "already looked this hour")
        clock += 1
        sync.tidyPhotos()
        assertTrue(!b.exists())
    }

    @Test fun `server address is https unless it is on a private network`() {
        assertEquals("https://api.scooch.example", serverUrl(" api.scooch.example/ "))
        assertEquals("https://api.scooch.example", serverUrl("https://api.scooch.example"))
        for (ok in listOf("http://192.168.1.159:8640", "http://10.0.0.2:8640", "http://172.20.0.1", "http://100.64.0.2:8640", "http://umbrel.local:8640"))
            assertEquals(ok, serverUrl(ok))
        for (bad in listOf("http://api.scooch.example", "http://172.32.0.1", "http://100.128.0.1", "http://10.evil.example", "ftp://10.0.0.1", "https://", ""))
            kotlin.test.assertFailsWith<IllegalArgumentException>(bad) { serverUrl(bad) }
    }

    @Test fun `a session records the template it printed with`() {
        val c = CloudConfig("v1", BoothRef("bth_1", "Booth"), prices = PricesCfg(1, 1, 1, 1))
        assertEquals("gallery", c.templateFor("gallery"), "server has none set: the booth's own")
        assertEquals("tpl_1", c.copy(templates = listOf(TemplateCfg("tpl_1", "door", 1)), defaultTemplate = "tpl_1").templateFor("gallery"))
        assertEquals("door", c.copy(defaultTemplate = "tpl_gone").templateFor("door"), "one the booth doesn't have")
    }

    @Test fun `a revoked key stops syncing and says why`() = runTest {
        sync.enrol(url, "7K2Q-X9M4")
        fake.revoked = true
        sync.syncOnce()
        assertTrue(cloudStore.revoked)
        assertTrue(sync.status.value.revoked)
        val calls = fake.calls
        sync.syncOnce()
        assertEquals(calls, fake.calls, "no more calls once revoked")
    }

    @Test fun `server PIN hash from apps api checks on the booth`() {
        // Made by apps/api hashPin("418203") with a fixed salt.
        val stored = "pbkdf2\$1000\$AAAAAAAAAAAAAAAAAAAAAA==\$" + java.util.Base64.getEncoder().encodeToString(
            javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(javax.crypto.spec.PBEKeySpec("418203".toCharArray(), ByteArray(16), 1000, 256)).encoded)
        assertTrue(PinHash.check("418203", stored))
        assertTrue(!PinHash.check("418204", stored))
    }

    /** Just enough of apps/api to drive CloudSync. */
    private class FakeServer : Dispatcher() {
        var enrolCode: String? = null
        var lastAuth: String? = null
        var revoked = false
        var calls = 0
        var loseChunkAt = -1L
        val events = mutableListOf<String>()
        val sessions = mutableListOf<kotlinx.serialization.json.JsonObject>()
        val files = mutableMapOf<String, ByteArray>()
        private val partial = mutableMapOf<String, ByteArray>()
        private val json = Json

        override fun dispatch(request: RecordedRequest): MockResponse {
            calls++
            val path = request.path!!
            if (path != "/v1/enrol") {
                lastAuth = request.getHeader("Authorization")
                if (revoked) return MockResponse().setResponseCode(401).setBody("""{"error":"unauthorised"}""")
            }
            val body = request.body.readByteArray()
            return when {
                path == "/v1/enrol" -> {
                    enrolCode = json.parseToJsonElement(String(body)).jsonObject["code"]!!.jsonPrimitive.content
                    ok("""{"boothId":"bth_TEST000001","key":"secret-key","name":"Booth 2 · Holey Moley"}""")
                }
                path == "/v1/booth/heartbeat" -> ok("""{"configVersion":"v1","serverTime":"2027-01-15T00:00:00Z"}""")
                path == "/v1/booth/config" -> if (request.getHeader("If-None-Match") == "\"v1\"") MockResponse().setResponseCode(304)
                    else ok("""{"version":"v1","booth":{"id":"bth_TEST000001","name":"Booth 2 · Holey Moley"},"venue":null,"event":null,
                        "prices":{"twinCards":600,"postcard":800,"digitalOnly":300,"extraCopy":250},"maxExtraCopies":3,"templates":[],
                        "defaultTemplate":null,"operatorPin":null,"galleryBaseUrl":null,"heartbeatSeconds":60}""")
                path == "/v1/booth/events" -> {
                    val list = json.parseToJsonElement(String(body)).jsonObject["events"] as kotlinx.serialization.json.JsonArray
                    list.forEach { events += it.jsonObject["type"]!!.jsonPrimitive.content }
                    ok("""{"accepted":${list.size},"duplicates":0}""")
                }
                path.startsWith("/v1/booth/sessions/") -> { sessions += json.parseToJsonElement(String(body)).jsonObject; ok("""{"ok":true}""") }
                path == "/v1/booth/uploads" -> {
                    val o = json.parseToJsonElement(String(body)).jsonObject
                    val id = "pho_" + o["kind"]!!.jsonPrimitive.content + o["pose"]!!.jsonPrimitive.content
                    val total = o["bytes"]!!.jsonPrimitive.content.toLong()
                    ok(state(id, total))
                }
                path.startsWith("/v1/booth/uploads/") -> {
                    val id = path.substringAfterLast('/')
                    val have = partial[id] ?: ByteArray(0)
                    if (request.method == "GET") return ok(state(id, 3500))
                    val offset = request.getHeader("Upload-Offset")!!.toLong()
                    if (offset != have.size.toLong()) return MockResponse().setResponseCode(409).setBody("""{"error":"offset_mismatch"}""")
                    if (offset == loseChunkAt) { loseChunkAt = -1; partial[id] = have.copyOf(1000); return MockResponse().setResponseCode(409).setBody("""{"error":"offset_mismatch"}""") }
                    partial[id] = have + body
                    if (partial[id]!!.size == 3500) files[id] = partial[id]!!
                    ok(state(id, 3500))
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun state(id: String, total: Long): String {
            val have = partial[id]?.size ?: 0
            return """{"uploadId":"$id","offset":$have,"bytes":$total,"complete":${have.toLong() == total}}"""
        }

        private fun ok(b: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(b)
    }
}
