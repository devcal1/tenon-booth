package au.tenon.booth.hw

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
class StillRetryTest {
    @Test fun `takes one still straight away when the camera is open`() = runTest {
        var tries = 0
        assertEquals("photo", stillWithRetry({ true }) { tries++; "photo" })
        assertEquals(1, tries)
        assertEquals(0, currentTime)
    }

    @Test fun `waits for the camera to open again after the screen went off`() = runTest {
        assertEquals("photo", stillWithRetry({ currentTime >= 1_500 }) { check(currentTime >= 1_500); "photo" })
    }

    @Test fun `tries again when the camera closes during the still`() = runTest {
        var tries = 0
        assertEquals("photo", stillWithRetry({ true }) { if (++tries == 1) error("camera closed"); "photo" })
        assertEquals(2, tries)
    }

    @Test fun `a camera that never answers is an ordinary failure, not a cancellation`() = runTest {
        val e = assertFailsWith<IllegalStateException> { stillWithRetry<String>({ true }) { awaitCancellation() } }
        assertFalse(e is CancellationException)
    }

    @Test fun `gives up after two failures`() = runTest {
        var tries = 0
        assertFailsWith<RuntimeException> { stillWithRetry<String>({ true }) { tries++; throw RuntimeException("broken") } }
        assertEquals(2, tries)
    }
}
