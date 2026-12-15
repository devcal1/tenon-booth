package au.tenon.owner

import android.app.Application
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import au.tenon.owner.ui.App
import au.tenon.owner.ui.Locked
import au.tenon.owner.ui.ScoochTheme

/** Survives rotation, so the app isn't locked again by turning the phone. */
class AdminHolder(app: Application) : AndroidViewModel(app) {
    val admin = Admin(Store(app))
    var unlocked by mutableStateOf(false)
    /** The prompt has been shown by itself once; after that the Unlock button asks. */
    var asked = false
    var leftAt = 0L
}

class MainActivity : ComponentActivity() {
    private val holder: AdminHolder by viewModels()
    private var asking = false

    /** A phone with no screen lock can't check who's holding it, so there is nothing to ask. */
    private val canLock get() = getSystemService(KeyguardManager::class.java).isDeviceSecure
    private val locked get() = canLock && holder.admin.lock && holder.admin.state.value.link != null && !holder.unlocked

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScoochTheme { if (locked) Locked(::ask) else App(holder.admin, canLock) }
        }
    }

    override fun onStart() {
        super.onStart()
        if (holder.unlocked && SystemClock.elapsedRealtime() - holder.leftAt > LOCK_AFTER_MS && holder.leftAt != 0L) {
            holder.unlocked = false
            holder.asked = false
        }
        // Keep booth names and guest photos out of the recent-apps picture.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!(canLock && holder.admin.lock))
    }

    override fun onResume() {
        super.onResume()
        if (!locked) holder.unlocked = true
        else if (!holder.asked) { holder.asked = true; ask() }
    }

    override fun onStop() {
        super.onStop()
        holder.leftAt = SystemClock.elapsedRealtime()
    }

    private fun ask() {
        if (asking) return
        asking = true
        BiometricPrompt.Builder(this).setTitle("Unlock Scooch Admin").setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL).build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { asking = false; holder.unlocked = true }
                override fun onAuthenticationError(code: Int, message: CharSequence?) { asking = false }
            })
    }

    private companion object { const val LOCK_AFTER_MS = 60_000L }
}
