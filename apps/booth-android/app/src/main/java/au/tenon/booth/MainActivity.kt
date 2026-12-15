package au.tenon.booth

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import au.tenon.booth.engine.BoothViewModel
import au.tenon.booth.kiosk.Kiosk
import au.tenon.booth.kiosk.StayAwake
import au.tenon.booth.ui.BoothApp
import au.tenon.booth.ui.KioskControls

/**
 * The booth. Full-screen, screen always on, locked to the tablet as a kiosk when Device Owner
 * (see kiosk/Kiosk.kt), front camera bound to this activity's lifecycle.
 */
class MainActivity : ComponentActivity() {
    private val vm: BoothViewModel by viewModels()
    private val kiosk by lazy { Kiosk(this) }
    private val stayAwake by lazy { StayAwake(this) { kiosk.isOwner && Kiosk.wanted(this) } }

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) bindCamera() }

    private val displays = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) { display?.let { vm.cameraX.setRotation(it.rotation) } }
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        kiosk.onStart() // as Device Owner this also grants the camera permission
        stayAwake.start()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) bindCamera()
        else askCamera.launch(Manifest.permission.CAMERA)
        getSystemService(DisplayManager::class.java).registerDisplayListener(displays, null)

        val controls = object : KioskControls {
            override fun status() = kiosk.status
            override fun enter() = kiosk.enter()
            override fun exit() = kiosk.exit()
            override fun removeOwner() = kiosk.removeOwner()
            override fun cameraProblem() = vm.cameraX.problem
        }
        setContent { BoothApp(vm, controls) }
    }

    private fun bindCamera() = vm.cameraX.bind(this, display?.rotation ?: 0)

    override fun onDestroy() {
        stayAwake.stop()
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displays)
        super.onDestroy()
    }
}
