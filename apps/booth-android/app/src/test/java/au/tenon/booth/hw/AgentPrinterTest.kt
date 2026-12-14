package au.tenon.booth.hw

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** AgentPrinter against a scripted print agent on localhost. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgentPrinterTest {
    private lateinit var server: MockWebServer
    private val puts = mutableListOf<String>()
    private var failPuts = 0
    /** What successive GETs of the job return. */
    private var polls = ArrayDeque<String>()
    private var status = """{"state":"ready","problem":null}"""

    private val url get() = server.url("/").toString()
    private lateinit var sheet: File

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val (code, body) = when {
                    request.getHeader("Authorization") != "Bearer tok" -> 401 to """{"error":"unauthorised"}"""
                    request.method == "PUT" -> {
                        puts += path
                        if (failPuts-- > 0) 500 to """{"error":"boom"}""" else 201 to """{"state":"queued","printed":0}"""
                    }
                    path == "/v1/status" -> 200 to status
                    else -> 200 to (polls.removeFirstOrNull() ?: """{"state":"done","printed":2}""")
                }
                return MockResponse().setResponseCode(code).setBody(body)
            }
        }
        server.start()
        val dir = Files.createTempDirectory("s").toFile().resolve("ABCD123456").apply { mkdirs() }
        sheet = File(dir, "sheet.png").apply { writeBytes(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())) }
    }

    @After fun tearDown() = server.shutdown()

    private fun printer(token: String = "tok") = AgentPrinter(url, token, pollMillis = 1, newJobId = { "a1" })

    @Test fun printsAllCopies() = runBlocking {
        polls = ArrayDeque(listOf("""{"state":"printing","printed":1}""", """{"state":"done","printed":2}"""))
        val p = printer()
        assertEquals(2, p.print(sheet, "4x6-div2", 2))
        assertNull(p.lastProblem)
        assertEquals(listOf("/v1/jobs/ABCD123456-a1?mode=4x6-div2&copies=2"), puts)
    }

    @Test fun stopsShortWithTheReason() = runBlocking {
        polls = ArrayDeque(listOf("""{"state":"stopped","printed":1,"error":"out_of_paper"}"""))
        val p = printer()
        assertEquals(1, p.print(sheet, "4x6", 3))
        assertEquals("out_of_paper", p.lastProblem)
    }

    @Test fun retriesUploadWithTheSameId() = runBlocking {
        failPuts = 1
        val p = printer()
        assertEquals(2, p.print(sheet, "4x6", 2))
        assertEquals(2, puts.size)
        assertEquals(puts[0], puts[1])
    }

    @Test fun healthMapsAgentStates() = runBlocking {
        val p = printer()
        assertEquals(PrinterHealth.Ready, p.health())
        status = """{"state":"busy"}"""; assertEquals(PrinterHealth.Ready, p.health())
        status = """{"state":"needs_staff","problem":"out_of_paper"}"""; assertEquals(PrinterHealth.OutOfMedia, p.health())
        status = """{"state":"needs_staff","problem":"cover_open"}"""; assertEquals(PrinterHealth.Fault, p.health())
        status = """{"state":"fault","problem":"hardware_fault"}"""; assertEquals(PrinterHealth.Fault, p.health())
        status = """{"state":"offline"}"""; assertEquals(PrinterHealth.Offline, p.health())
        assertEquals(PrinterHealth.Offline, printer("wrong").health())
    }

    @Test fun reportCarriesReasonAndMediaLeft() = runBlocking {
        val p = printer()
        // As the agent sent it from the real QW410.
        status = """{"state": "ready", "code": 0, "text": "Idle", "problem": null, "media_type": "4x6 (PC)", "media_width": 4.0, "remaining": 18, "capacity": 150, "lifetime": null, "low": true, "queue": 0, "printingJob": null}"""
        val r = p.report()
        assertEquals(PrinterReport(PrinterHealth.Ready, null, 18, 150, true), r)
        assertEquals("ready, 18 of 150 prints left", r.describe())
        status = """{"state":"needs_staff","problem":"cover_open","remaining":18,"capacity":150,"low":true}"""
        assertEquals("printer door open", p.report().describe())
        status = """{"state":"ready"}"""
        assertEquals(PrinterReport(PrinterHealth.Ready), p.report())
    }

    @Test fun unreachableAgentPrintsNothing() = runBlocking {
        server.shutdown()
        val p = AgentPrinter("http://127.0.0.1:1", "tok", pollMillis = 1)
        assertEquals(PrinterHealth.Offline, p.health())
    }
}
