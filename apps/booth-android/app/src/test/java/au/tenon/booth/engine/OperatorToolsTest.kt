package au.tenon.booth.engine

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import au.tenon.booth.core.flow.Product
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OperatorToolsTest {
    @Test fun pinRules() {
        assertTrue(Settings().defaultPin)
        assertFalse(Settings.validPin("2580"))
        assertFalse(Settings.validPin("123"))
        assertFalse(Settings.validPin("123456789"))
        assertFalse(Settings.validPin("12a4"))
        assertTrue(Settings.validPin("7391"))
        assertFalse(Settings(pin = "7391").defaultPin)
    }

    @Test fun testPhotoAndPrintUseTheFakeCameraAndLeaveNoSession() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Settings.save(app, Settings(realCamera = false, fastDemo = true))
        val vm = BoothViewModel(app)

        val photo = vm.testPhoto()
        assertEquals(1600 to 1200, photo.width to photo.height)
        assertTrue(photo.file.exists())

        // The fake printer takes 6 s a sheet in fast demo mode.
        val msg = vm.testPrint(Product.TwinCards)
        assertEquals("Test print done (4x6-div2).", msg)
        val left = File(app.filesDir, "sessions").listFiles().orEmpty().filter { it.name.startsWith("test-") }
        assertTrue(left.isEmpty(), "test session files left behind: ${left.map { d -> d.list()?.toList() }}")
    }
}
