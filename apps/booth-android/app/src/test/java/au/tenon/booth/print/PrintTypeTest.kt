package au.tenon.booth.print

import android.content.Context
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import au.tenon.booth.core.template.Role
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The bundled Fredoka loads and its weight and width axes really change the text (no silent fallback). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PrintTypeTest {
    private val type = PrintType.fredoka(ApplicationProvider.getApplicationContext<Context>().assets)

    private fun width(weight: Int, wd: Float = 100f, text: String = "The Lark Wine Bar") =
        Paint().apply { typeface = type.typeface(weight, wd); textSize = 100f }.measureText(text)

    @Test fun fredokaIsNotTheSystemFont() {
        val system = Paint().apply { typeface = PrintType.system.typeface(700); textSize = 100f }.measureText("The Lark Wine Bar")
        assertNotEquals(system, width(700), "Fredoka should measure differently from the system sans")
    }

    @Test fun weightAndWidthAxesApply() {
        assertTrue(width(700) > width(300), "bold is wider than light")
        assertTrue(width(700, 75f) < width(700, 87.5f), "width 75 is narrower than 87.5")
        assertTrue(width(700, 87.5f) < width(700, 100f), "width 87.5 is narrower than 100")
    }

    @Test fun rolesFollowTheDecision() {
        assertEquals(TextStyle(700, sizeMult = 1.05f, tracking = -0.01f, narrow = true), type.style(Role.NAME, "door"))
        assertEquals(600, type.style(Role.NAME, "gallery").weight)
        assertEquals(0.85f, type.style(Role.NAME, "gallery").sizeMult)
        assertTrue(type.style(Role.TAGLINE, "door").upper)
        assertEquals(0.82f, type.style(Role.BYLINE, "gallery").alpha)
    }
}
