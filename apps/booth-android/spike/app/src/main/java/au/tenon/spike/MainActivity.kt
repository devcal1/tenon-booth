package au.tenon.spike

import android.Manifest
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Stage 0 spike app: device report, camera capture test and kiosk (Device Owner + Lock Task) test.
 * Output files land in /sdcard/Android/data/au.tenon.spike/files/ (pull with adb).
 */
class MainActivity : ComponentActivity() {

    private val dpm by lazy { getSystemService(DevicePolicyManager::class.java) }
    private val admin by lazy { ComponentName(this, AdminReceiver::class.java) }
    private val prefs by lazy { getSharedPreferences("spike", MODE_PRIVATE) }

    private var cameraGranted by mutableStateOf(false)
    private var status by mutableStateOf("")
    private var adminTaps = 0
    private var lastTap = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        writeDeviceReport()
        cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!cameraGranted) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { cameraGranted = it }
                .launch(Manifest.permission.CAMERA)
        }
        if (prefs.getBoolean("kiosk", false) && dpm.isDeviceOwnerApp(packageName)) enterKiosk()
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Screen() } }
    }

    // ---------------------------------------------------------------- kiosk

    private val isOwner get() = dpm.isDeviceOwnerApp(packageName)
    private val inLockTask
        get() = getSystemService(ActivityManager::class.java).lockTaskModeState !=
            ActivityManager.LOCK_TASK_MODE_NONE

    private fun enterKiosk() {
        if (!isOwner) { status = "Not Device Owner: see docs/spikes/kiosk.md"; return }
        dpm.setLockTaskPackages(admin, arrayOf(packageName))
        dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
        val home = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT)
        }
        setHomeAlias(true)
        dpm.addPersistentPreferredActivity(admin, home, kioskHome)
        dpm.setKeyguardDisabled(admin, true)
        dpm.setStatusBarDisabled(admin, true)
        // Screen stays on while powered (AC | USB | wireless).
        dpm.setGlobalSetting(admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN,
            (BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB or
                BatteryManager.BATTERY_PLUGGED_WIRELESS).toString())
        prefs.edit().putBoolean("kiosk", true).apply()
        startLockTask()
        status = "Kiosk on. Tap the top-left corner 5 times for the admin panel."
    }

    private fun exitKiosk() {
        prefs.edit().putBoolean("kiosk", false).apply()
        if (isOwner) {
            dpm.clearPackagePersistentPreferredActivities(admin, packageName)
            setHomeAlias(false)
            // Otherwise lockTaskMode="if_whitelisted" re-pins the app on its next launch.
            dpm.setLockTaskPackages(admin, emptyArray())
            dpm.setKeyguardDisabled(admin, false)
            dpm.setStatusBarDisabled(admin, false)
        }
        if (inLockTask) stopLockTask()
        status = "Kiosk off."
    }

    private val kioskHome by lazy { ComponentName(this, "$packageName.KioskHome") }

    /** Our HOME alias exists only in kiosk; disabling it makes the stock launcher home again. */
    private fun setHomeAlias(on: Boolean) {
        packageManager.setComponentEnabledSetting(
            kioskHome,
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    private fun removeOwner() {
        exitKiosk()
        if (isOwner) dpm.clearDeviceOwnerApp(packageName)
        status = "Device Owner removed. The tablet is back to normal."
    }

    private fun cornerTap(): Boolean {
        val now = SystemClock.elapsedRealtime()
        adminTaps = if (now - lastTap < 800) adminTaps + 1 else 1
        lastTap = now
        return adminTaps >= 5
    }

    // ---------------------------------------------------------------- report

    @OptIn(ExperimentalCamera2Interop::class)
    private fun cameraLines(): List<String> {
        val cm = getSystemService(CameraManager::class.java)
        return cm.cameraIdList.map { id ->
            val c = cm.getCameraCharacteristics(id)
            val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_FRONT -> "front"
                CameraCharacteristics.LENS_FACING_BACK -> "back"
                CameraCharacteristics.LENS_FACING_EXTERNAL -> "external/USB"
                else -> "?"
            }
            val jpeg = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(android.graphics.ImageFormat.JPEG)?.maxByOrNull { it.width * it.height }
            val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                else -> "?"
            }
            val mp = jpeg?.let { "%.1f MP".format(it.width * it.height / 1e6) } ?: "?"
            "camera $id: $facing, max JPEG ${jpeg?.width}x${jpeg?.height} ($mp), level $level, " +
                "sensor orientation ${c.get(CameraCharacteristics.SENSOR_ORIENTATION)}°"
        }
    }

    private fun reportText(): String {
        val pm = packageManager
        val gms = runCatching { pm.getPackageInfo("com.google.android.gms", 0).versionName }.getOrNull()
        val mem = ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val dm = resources.displayMetrics
        return buildString {
            appendLine("Tenon spike device report  ${Date()}")
            appendLine("manufacturer/brand/model: ${Build.MANUFACTURER} / ${Build.BRAND} / ${Build.MODEL}")
            appendLine("device/product/hardware: ${Build.DEVICE} / ${Build.PRODUCT} / ${Build.HARDWARE}")
            if (Build.VERSION.SDK_INT >= 31) appendLine("SoC: ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
            appendLine("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), patch ${Build.VERSION.SECURITY_PATCH}")
            appendLine("fingerprint: ${Build.FINGERPRINT}")
            appendLine("RAM: %.1f GB".format(mem.totalMem / 1e9))
            appendLine("screen: ${dm.widthPixels}x${dm.heightPixels} @ ${dm.densityDpi}dpi")
            appendLine("NFC: ${pm.hasSystemFeature(PackageManager.FEATURE_NFC)}  HCE: ${pm.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)}")
            appendLine("Google Play services: ${gms ?: "not installed"}")
            appendLine("USB host: ${pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST)}  Ethernet: ${pm.hasSystemFeature("android.hardware.ethernet")}")
            appendLine("Device Owner: $isOwner  lock task: $inLockTask")
            cameraLines().forEach { appendLine(it) }
        }
    }

    private fun writeDeviceReport() {
        val text = reportText()
        File(getExternalFilesDir(null), "device-report.txt").writeText(text)
        Log.i("TenonSpike", text)
    }

    // ---------------------------------------------------------------- UI

    @OptIn(ExperimentalCamera2Interop::class)
    @Composable
    private fun Screen() {
        val cams = remember { getSystemService(CameraManager::class.java).cameraIdList.toList() }
        var camId by remember { mutableStateOf(cams.firstOrNull { id ->
            getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        } ?: cams.firstOrNull()) }
        var showAdmin by remember { mutableStateOf(!inLockTask) }
        val capture = remember { mutableStateOf<ImageCapture?>(null) }

        Row(Modifier.fillMaxSize().background(Color.Black)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (cameraGranted && camId != null) {
                    key(camId) { CameraPreview(camId!!, capture) }
                } else {
                    Text("No camera / permission", color = Color.White, modifier = Modifier.padding(24.dp))
                }
                Box(Modifier.size(96.dp).clickable { if (cornerTap()) showAdmin = !showAdmin })
                Button(
                    onClick = { capture.value?.let { takePhoto(it, camId ?: "?") } },
                    modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(24.dp).height(72.dp),
                ) { Text("Capture (max res)", fontSize = 22.sp) }
            }
            if (showAdmin) {
                Column(
                    Modifier.width(420.dp).fillMaxHeight().background(Color(0xFF1C1B1F)).padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Tenon Stage 0 spike", style = MaterialTheme.typography.titleLarge)
                    Text(status, color = Color(0xFFFFD580))
                    Text("Camera", style = MaterialTheme.typography.titleMedium)
                    cams.forEach { id ->
                        FilterChip(selected = id == camId, onClick = { camId = id }, label = { Text("camera $id") })
                    }
                    Text("Kiosk (Device Owner: $isOwner)", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { enterKiosk(); showAdmin = false }) { Text("Enter kiosk (lock task + boot to app)") }
                    OutlinedButton(onClick = ::exitKiosk) { Text("Exit kiosk") }
                    OutlinedButton(onClick = ::removeOwner) { Text("Remove Device Owner") }
                    OutlinedButton(onClick = { writeDeviceReport(); status = "Report saved." }) { Text("Save device report") }
                    Text(reportText(), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color.LightGray)
                }
            }
        }
    }

    @Composable
    private fun CameraPreview(id: String, capture: MutableState<ImageCapture?>) {
        val owner = this
        AndroidView(factory = { ctx ->
            PreviewView(ctx).also { view -> bindCamera(ctx, view, id, capture, owner) }
        }, modifier = Modifier.fillMaxSize())
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bindCamera(ctx: Context, view: PreviewView, id: String, capture: MutableState<ImageCapture?>, owner: ComponentActivity) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
            val selector = CameraSelector.Builder()
                .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == id } }
                .build()
            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val ic = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build()
                ).build()
            provider.unbindAll()
            runCatching { provider.bindToLifecycle(owner, selector, preview, ic) }
                .onSuccess { capture.value = ic; status = "Camera $id ready" }
                .onFailure { status = "Camera $id failed: ${it.message}" }
        }, ContextCompat.getMainExecutor(ctx))
    }

    private fun takePhoto(ic: ImageCapture, camId: String) {
        val dir = File(getExternalFilesDir(null), "captures").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(dir, "cam$camId-$stamp.jpg")
        val t0 = SystemClock.elapsedRealtime()
        ic.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, o)
                    status = "Saved ${file.name}: ${o.outWidth}x${o.outHeight}, ${SystemClock.elapsedRealtime() - t0} ms"
                }
                override fun onError(e: ImageCaptureException) { status = "Capture failed: ${e.message}" }
            })
    }
}
