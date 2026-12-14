package au.tenon.booth

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import au.tenon.booth.engine.BoothViewModel
import au.tenon.booth.ui.BoothApp

/**
 * The booth. Full-screen, screen always on. Kiosk lockdown (Device Owner + Lock Task, boot-to-app)
 * comes over from the Stage 0 spike once the spike app is removed from the tablet.
 */
class MainActivity : ComponentActivity() {
    private val vm: BoothViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent { BoothApp(vm) }
    }
}
