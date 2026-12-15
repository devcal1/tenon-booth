package au.tenon.booth.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import au.tenon.booth.core.flow.Product
import au.tenon.booth.core.flow.Session
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionStoreTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), BoothDb::class.java)
        .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    private var clock = 1_000L
    private val store = SessionStore(db, Files.createTempDirectory("booth").toFile()) { clock }

    @After fun close() = db.close()

    @Test fun `open sessions survive and come back in order`() = runTest {
        store.save(Session("a", Product.TwinCards, 500, captured = setOf(1)))
        clock = 2_000
        store.save(Session("b", Product.Postcard, 700))
        store.close("b", "ok")
        clock = 3_000
        store.save(Session("c", Product.DigitalOnly, 300, captured = setOf(1, 2), retaken = setOf(2), filter = 3))

        val open = store.unfinished()
        assertEquals(listOf("a", "c"), open.map { it.id })
        assertEquals(Session("c", Product.DigitalOnly, 300, captured = setOf(1, 2), retaken = setOf(2), filter = 3), open[1])
    }

    @Test fun `saving again keeps created time and close outcome`() = runTest {
        store.save(Session("a", Product.TwinCards, 500))
        clock = 9_000
        store.save(Session("a", Product.TwinCards, 500, captured = setOf(1, 2, 3), extraCopies = 1, extrasPaidCents = 300))
        val r = store.record("a")!!
        assertEquals(1_000, r.createdAt)
        assertNull(r.closedAt)
        store.close("a", "print_failed", refundCents = 300)
        assertEquals("print_failed", store.record("a")!!.outcome)
        assertEquals(300, store.record("a")!!.refundedCents)
        assertEquals(500, db.sessions().takingsSince(0))
    }

    @Test fun `photos go a week after they were sent, the record stays`() = runTest {
        val week = SessionStore.KEEP_SENT_MS
        for (id in listOf("sent", "recent", "unsent", "open")) {
            store.save(Session(id, Product.TwinCards, 500, captured = setOf(1)))
            store.photo(id, 1).writeText("x")
        }
        for (id in listOf("sent", "recent", "unsent")) store.close(id, "ok")
        db.sessions().uploaded("sent", 10_000)
        db.sessions().uploaded("recent", 10_001)

        clock = 10_000 + week - 1
        assertEquals(0, store.tidyPhotos())
        clock = 10_000 + week
        assertEquals(1, store.tidyPhotos())
        assertEquals(listOf(false, true, true, true), listOf("sent", "recent", "unsent", "open").map { store.photo(it, 1).exists() })
        assertEquals("ok", store.record("sent")!!.outcome)

        clock = 10_000 + week * 50
        store.tidyPhotos()
        assertEquals(listOf(true, true), listOf("unsent", "open").map { store.photo(it, 1).exists() }, "never sent, never deleted")
    }

    @Test fun `left-over test prints go after a day, unknown folders stay`() = runTest {
        store.photo("test-1", 1).writeText("x")
        store.photo("mystery", 1).writeText("x")
        val made = store.dir("test-1").lastModified()
        clock = made + 3600_000
        assertEquals(0, store.tidyPhotos())
        clock = made + 25 * 3600_000
        assertEquals(1, store.tidyPhotos())
        assertEquals(true, store.photo("mystery", 1).exists())
    }

    @Test fun `photo paths are per session and pose`() {
        val f = store.photo("abc", 2)
        assertEquals("pose2.jpg", f.name)
        assertEquals("abc", f.parentFile!!.name)
    }
}
