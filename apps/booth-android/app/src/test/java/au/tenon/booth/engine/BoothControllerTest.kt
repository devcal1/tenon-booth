package au.tenon.booth.engine

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import au.tenon.booth.core.flow.BoothMode
import au.tenon.booth.core.flow.Event
import au.tenon.booth.core.flow.FlowMachine
import au.tenon.booth.core.flow.Product
import au.tenon.booth.core.flow.Session
import au.tenon.booth.core.flow.State
import au.tenon.booth.data.BoothDb
import au.tenon.booth.data.SessionStore
import au.tenon.booth.hw.FakeCamera
import au.tenon.booth.hw.FakeLights
import au.tenon.booth.hw.FakePayment
import au.tenon.booth.hw.FakePrinter
import au.tenon.booth.hw.Hardware
import au.tenon.booth.hw.PrinterHealth
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The whole booth with fake hardware, on virtual time: a 2-minute session runs in milliseconds. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BoothControllerTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), BoothDb::class.java)
        .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    private val root = Files.createTempDirectory("booth").toFile()
    private val store = SessionStore(db, root)
    private val camera = FakeCamera()
    private val payment = FakePayment()
    private val printer = FakePrinter()
    private val lights = FakeLights()
    private val composed = mutableListOf<Session>()

    @After fun close() = db.close()

    private fun TestScope.controller(): BoothController {
        var n = 0
        return BoothController(
            scope = backgroundScope,
            machine = FlowMachine { "S${++n}" },
            hw = Hardware(camera, payment, printer, lights),
            store = store,
            composer = { s -> composed += s; if (s.product.prints) File(root, "sheet-${s.id}.png").apply { writeText("x") } else null },
            printMode = { if (it.product == Product.TwinCards) "4x6-div2" else "4x6" },
            now = { testScheduler.currentTime },
        )
    }

    private fun TestScope.settle(ms: Long = 1) { advanceTimeBy(ms); runCurrent() }

    @Test fun `a guest who pays and walks away still gets a print`() = runTest {
        val c = controller()
        c.send(Event.Tap)
        c.send(Event.ChooseProduct(Product.TwinCards))
        settle(2_001)                                     // card approved
        assertIs<State.GetReady>(c.state.value)
        assertTrue(lights.on)
        settle(5 * 60_000)                                // nobody touches anything for five minutes
        assertIs<State.Attract>(c.state.value)
        assertEquals(1, printer.printed.size)
        assertEquals("4x6-div2", printer.printed[0].second)
        val r = store.record("S1")!!
        assertEquals("ok", r.outcome)
        assertEquals("1,2,3", r.captured)
        assertTrue((1..3).all { store.photo("S1", it).length() > 0 })
        assertTrue(!lights.on)
    }

    @Test fun `retake replaces the photo`() = runTest {
        val c = controller()
        c.send(Event.Tap); c.send(Event.ChooseProduct(Product.Postcard)); settle(2_001)
        c.send(Event.Ready); settle(4_000 + 301)
        assertIs<State.Preview>(c.state.value)
        c.send(Event.Retake)
        assertTrue(!store.photo("S1", 1).exists())
        settle(5_000 + 301)
        assertTrue(store.photo("S1", 1).exists())
        assertEquals(false, (c.state.value as State.Preview).canRetake)
    }

    @Test fun `declined card goes to the declined screen and makes no session`() = runTest {
        payment.decline = true
        val c = controller()
        c.send(Event.Tap); c.send(Event.ChooseProduct(Product.TwinCards)); settle(2_001)
        assertIs<State.Declined>(c.state.value)
        assertEquals(emptyList(), store.unfinished())
    }

    @Test fun `walking away from the card reader cancels the charge`() = runTest {
        val c = controller()
        c.send(Event.Tap); c.send(Event.ChooseProduct(Product.TwinCards))
        c.send(Event.Back)
        settle(5_000)
        assertIs<State.Choose>(c.state.value)             // the cancelled charge never approved
    }

    @Test fun `camera failure refunds and closes the session`() = runTest {
        camera.fail = true
        val c = controller()
        c.send(Event.Tap); c.send(Event.ChooseProduct(Product.TwinCards)); settle(2_001)
        c.send(Event.Ready); settle(4_000 + 301)
        assertIs<State.CameraFailed>(c.state.value)
        settle(10)
        assertEquals(listOf<Pair<String?, Int>>("S1" to 500), payment.refunds)
        assertEquals("camera_failed", store.record("S1")!!.outcome)
        assertEquals(500, store.record("S1")!!.refundedCents)
        assertTrue(c.alerts.value.any { "camera" in it.reason })
    }

    @Test fun `running out of media mid-extras refunds the unprinted copies`() = runTest {
        printer.stopAfter = 2
        val c = controller()
        c.send(Event.Tap); c.send(Event.ChooseProduct(Product.TwinCards)); settle(2_001)
        c.send(Event.Ready)
        while (c.state.value !is State.Review) settle(1_000)
        c.send(Event.Print(extraCopies = 3)); settle(2_001)   // second card tap approved
        settle(2 * 25_000 + 10)
        val f = assertIs<State.PrintFailed>(c.state.value)
        assertEquals(600, f.refundedCents)
        assertEquals(listOf<Pair<String?, Int>>("S1" to 600), payment.refunds)
    }

    @Test fun `printer going down switches the booth to digital only`() = runTest {
        val c = controller()
        c.watchPrinter(everyMillis = 1_000)
        settle(10)
        printer.health = PrinterHealth.OutOfMedia
        settle(1_000)
        assertEquals(State.Attract(BoothMode.DigitalOnlyToday), c.state.value)
        printer.health = PrinterHealth.Ready
        settle(1_000)
        assertEquals(State.Attract(BoothMode.Normal), c.state.value)
    }

    @Test fun `printer alerts say why, once per change`() = runTest {
        val c = controller()
        c.watchPrinter(everyMillis = 1_000)
        settle(10)
        assertEquals(emptyList(), c.alerts.value)
        printer.health = PrinterHealth.OutOfMedia
        settle(5_000)                                      // five polls, one alert
        printer.health = PrinterHealth.Fault
        settle(1_000)
        printer.health = PrinterHealth.Ready
        settle(3_000)
        assertEquals(
            listOf(
                "printer: out of paper. Prints paused, booth is digital only",
                "printer: fault. Prints paused, booth is digital only",
                "printer ready. Prints back on",
            ),
            c.alerts.value.map { it.reason },
        )
        assertEquals(State.Attract(BoothMode.Normal), c.state.value)
    }

    @Test fun `low paper warns once per roll`() = runTest {
        printer.remaining = 22
        val c = controller()
        c.watchPrinter(everyMillis = 1_000)
        settle(10)
        printer.remaining = 20; settle(1_000)
        printer.remaining = 19; settle(1_000)
        printer.remaining = 150; settle(1_000)             // new roll
        printer.remaining = 20; settle(1_000)
        assertEquals(listOf("paper low: 20 prints left. Load a new roll soon", "paper low: 20 prints left. Load a new roll soon"), c.alerts.value.map { it.reason })
        assertEquals("ready, 20 of 150 prints left", c.printer.value!!.describe())
    }

    @Test fun `a print that stops short switches to digital only straight away`() = runTest {
        printer.stopAfter = 0
        val c = controller()
        c.send(Event.Tap); c.send(Event.ChooseProduct(Product.TwinCards)); settle(2_001)
        c.send(Event.Ready)
        while (c.state.value !is State.Review) settle(1_000)
        printer.health = PrinterHealth.OutOfMedia            // paper ran out; no watcher running
        c.send(Event.Print(extraCopies = 0)); settle(10)
        assertIs<State.PrintFailed>(c.state.value)
        assertTrue(c.alerts.value.any { it.reason == "printer: out of paper. Prints paused, booth is digital only" }, c.alerts.value.toString())
        while (c.state.value is State.PrintFailed) settle(1_000)
        assertEquals(State.Attract(BoothMode.DigitalOnlyToday), c.state.value)
    }

    @Test fun `after a power cut the paid session is finished first`() = runTest {
        store.save(Session("OLD", Product.TwinCards, 500, captured = setOf(1, 2, 3)))
        val c = controller()
        c.recover()
        assertIs<State.Printing>(c.state.value)
        settle(25_001)
        assertIs<State.ThankYou>(c.state.value)
        settle(1)
        assertEquals("ok", store.record("OLD")!!.outcome)
    }
}
