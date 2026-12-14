package au.tenon.booth.hw

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

/** Captured stills come out upright and, when asked, mirrored. A red pixel marks the frame's top-left. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OrientTest {
    private fun frame(): Bitmap = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.BLUE); setPixel(0, 0, Color.RED)
    }

    private fun redAt(b: Bitmap): Pair<Int, Int> {
        for (y in 0 until b.height) for (x in 0 until b.width) if (b.getPixel(x, y) == Color.RED) return x to y
        error("no red pixel")
    }

    @Test fun noRotationKeepsFrame() {
        val f = frame()
        val out = orient(f, 0, mirror = false)
        assertEquals(f, out)
        assertEquals(0 to 0, redAt(out))
    }

    @Test fun rotates90Clockwise() {
        val out = orient(frame(), 90, mirror = false)
        assertEquals(3 to 4, out.width to out.height)
        assertEquals(2 to 0, redAt(out)) // top-left goes to top-right
    }

    @Test fun rotates180ForUpsideDownMount() {
        val out = orient(frame(), 180, mirror = false)
        assertEquals(3 to 2, redAt(out))
    }

    @Test fun mirrorsLeftRight() {
        val out = orient(frame(), 0, mirror = true)
        assertEquals(4 to 3, out.width to out.height)
        assertEquals(3 to 0, redAt(out))
    }

    @Test fun rotatesThenMirrors() {
        val out = orient(frame(), 90, mirror = true)
        assertEquals(0 to 0, redAt(out))
    }

    @Test fun antibandingDefaultsTo50HzForAustralia() {
        assertEquals(android.hardware.camera2.CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_50HZ, CameraTuning().antibanding)
        assertEquals(android.hardware.camera2.CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_60HZ, CameraTuning(mainsHz = 60).antibanding)
    }
}
