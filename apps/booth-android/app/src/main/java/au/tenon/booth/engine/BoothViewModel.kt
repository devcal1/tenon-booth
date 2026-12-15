package au.tenon.booth.engine

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import au.tenon.booth.core.flow.FlowConfig
import au.tenon.booth.core.flow.FlowMachine
import au.tenon.booth.core.flow.SessionIds
import au.tenon.booth.core.flow.State
import au.tenon.booth.data.BoothDb
import au.tenon.booth.data.SessionStore
import android.graphics.BitmapFactory
import android.os.SystemClock
import au.tenon.booth.core.flow.Product
import au.tenon.booth.core.flow.Session
import au.tenon.booth.hw.Camera
import au.tenon.booth.hw.CameraXCamera
import au.tenon.booth.hw.FakeCamera
import au.tenon.booth.hw.FakeLights
import au.tenon.booth.hw.FakePayment
import au.tenon.booth.hw.FakePrinter
import au.tenon.booth.hw.AgentPrinter
import au.tenon.booth.hw.Hardware
import au.tenon.booth.hw.Printer
import au.tenon.booth.hw.PrinterHealth
import au.tenon.booth.hw.staffText
import au.tenon.booth.print.AndroidComposer
import au.tenon.booth.print.loadTemplate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import android.app.ActivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import au.tenon.booth.cloud.BeatInfo
import au.tenon.booth.cloud.CloudConfig
import au.tenon.booth.cloud.CloudStore
import au.tenon.booth.cloud.CloudSync
import au.tenon.booth.cloud.CrashReporter
import au.tenon.booth.cloud.DeviceInfo
import au.tenon.booth.cloud.PrinterBeat
import au.tenon.booth.data.SessionContext
import kotlinx.coroutines.flow.first

/**
 * Wires the booth together for the app. The camera is the tablet's front camera (or the fake one,
 * chosen in the operator menu); printer (Stage 3) and card reader (Stage 5) are still fakes.
 */
class BoothViewModel(app: Application) : AndroidViewModel(app) {
    private val db = BoothDb.open(app)
    private val cloudStore = CloudStore(app)
    /** The server's config as applied to the booth (changes wait until the booth is idle). */
    private var cloudConfig: CloudConfig? = cloudStore.config()
    val store = SessionStore(db, app.filesDir, context = { sessionContext() })

    /** Settings as set in the operator menu (saved on the tablet). */
    private val _local = MutableStateFlow(Settings.load(app))
    val localSettings: StateFlow<Settings> = _local.asStateFlow()
    /** What the booth runs with: the local settings plus the server's venue, prices, template and PIN. */
    private val _settings = MutableStateFlow(_local.value.withCloud(cloudConfig))
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val appVersion = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "dev"
    private val crashDir = File(app.filesDir, "crashes")

    private val fakeCamera = FakeCamera()
    /** The real camera. The activity binds it to its lifecycle; the mirror shows its preview. */
    val cameraX = CameraXCamera(app, _settings.value.cameraTuning)
    private var camera: Camera = fakeCamera
    private lateinit var composer: AndroidComposer
    private lateinit var printMode: (Session) -> String
    private var payment = FakePayment()
    private var printer: Printer = FakePrinter()
    private val lights = FakeLights()

    private val _controller = MutableStateFlow(build())
    val controller: StateFlow<BoothController> = _controller.asStateFlow()

    private var watch: Job? = null
    private var pendingConfig: CloudConfig? = null

    val cloud = CloudSync(
        store = cloudStore, db = db, sessions = store, crashDir = crashDir, appVersion = appVersion,
        device = DeviceInfo(Build.MODEL.take(100), Build.VERSION.RELEASE.take(20), appVersion.take(40)),
        beat = ::beat, isIdle = { isIdle }, onConfig = ::configArrived,
    )

    init {
        CrashReporter.install(crashDir, appVersion)
        viewModelScope.launch { _controller.value.recover() }
        watch = _controller.value.watchPrinter()
        cloud.start(viewModelScope)
    }

    /** New server config: apply now if idle, else when the guest's session is over. */
    private fun configArrived(c: CloudConfig) {
        viewModelScope.launch {
            pendingConfig = c
            _controller.value.state.first { it is State.Attract }
            pendingConfig?.let { applyCloud(it) }
        }
    }

    private fun sessionContext(): SessionContext {
        val local = _settings.value.template
        val c = cloudConfig ?: return SessionContext(templateId = local)
        return SessionContext(c.venue?.id, c.event?.id, c.templateFor(local), c.event?.freeEvent ?: false)
    }

    private fun applyCloud(c: CloudConfig) {
        pendingConfig = null
        val wasRunning = _settings.value
        cloudConfig = c
        val next = _local.value.withCloud(c)
        if (next != wasRunning) rebuild(next)
    }

    /** Forget the server: back to the operator menu's own venue, prices and PIN. */
    fun disconnectCloud() {
        viewModelScope.launch {
            cloud.disconnect()
            cloudConfig = null
            pendingConfig = null
            rebuild(_local.value)
        }
    }

    private suspend fun beat(): BeatInfo {
        val c = _controller.value
        val p = c.printer.value
        val app = getApplication<Application>()
        val am = app.getSystemService(ActivityManager::class.java)
        val bm = app.getSystemService(BatteryManager::class.java)
        return BeatInfo(
            printer = PrinterBeat(
                state = when {
                    p == null -> "unknown"
                    p.ready -> "ready"
                    p.health == PrinterHealth.Offline -> "offline"
                    p.health == PrinterHealth.OutOfMedia -> "needs_staff"
                    else -> "fault"
                },
                problem = p?.problem?.take(60), mediaLeft = p?.remaining, mediaTotal = p?.capacity,
            ),
            mode = c.mode.name,
            kiosk = am?.lockTaskModeState?.let { it != ActivityManager.LOCK_TASK_MODE_NONE } ?: false,
            freeDiskMb = runCatching { (StatFs(app.filesDir.path).availableBytes / 1_048_576).toInt() }.getOrNull(),
            batteryPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 },
        )
    }

    private fun build(): BoothController {
        val s = _settings.value
        val fast = s.fastDemo
        payment = FakePayment(decline = s.fakeDecline, millis = if (fast) 1_500 else 3_000)
        printer = if (s.usePrintAgent && s.printAgentUrl.isNotBlank()) AgentPrinter(s.printAgentUrl, s.printAgentToken)
        else FakePrinter(
            health = if (s.fakePrinterDown) PrinterHealth.OutOfMedia else PrinterHealth.Ready,
            stopAfter = s.fakeMediaRunsOutAfter.takeIf { it >= 0 },
            millisPerSheet = if (fast) 6_000 else 25_000,
        )
        fakeCamera.fail = s.fakeCameraFail
        cameraX.tuning = s.cameraTuning
        camera = if (s.realCamera && !s.fakeCameraFail) cameraX else fakeCamera
        val config = FlowConfig(prices = s.prices, freeEvent = s.freeEvent, filterCount = au.tenon.booth.print.Looks.all.size)
        val template = loadTemplate(getApplication(), s.template)
        composer = AndroidComposer(getApplication(), store) { _settings.value }
        printMode = { template.format(au.tenon.booth.print.formatOf(it.product)).printMode }
        return BoothController(
            scope = viewModelScope,
            machine = FlowMachine(config) { SessionIds.new() },
            hw = Hardware(camera, payment, printer, lights),
            store = store,
            composer = composer,
            printMode = printMode,
            record = { type, sid, data -> viewModelScope.launch { cloud.record(type, sid, data) } },
        )
    }

    /** Save settings from the operator menu. The flow restarts at Attract with them. */
    fun update(s: Settings) {
        Settings.save(getApplication(), s)
        _local.value = s
        rebuild(s.withCloud(cloudConfig))
    }

    private fun rebuild(s: Settings) {
        _settings.value = s
        watch?.cancel()
        _controller.value = build()
        cameraX.applyTuning()
        watch = _controller.value.watchPrinter()
    }

    fun storeDao() = db.sessions()

    // ---------------------------------------------------------------- operator tests

    /** A still from the current camera, for tuning it under the cabinet light. */
    suspend fun testPhoto(): TestPhoto {
        val dir = File(getApplication<Application>().filesDir, "test").apply { mkdirs() }
        dir.listFiles { f -> f.name.startsWith("photo-") }?.sortedBy { it.name }?.dropLast(4)?.forEach { it.delete() }
        val out = File(dir, "photo-${System.currentTimeMillis()}.jpg")
        val t0 = SystemClock.elapsedRealtime()
        camera.capture(out)
        val ms = SystemClock.elapsedRealtime() - t0
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(out.path, o)
        return TestPhoto(out, o.outWidth, o.outHeight, ms)
    }

    /**
     * Print one sheet of [product] with the current template and venue text, using the last test
     * photo (or fake photos if there isn't one). Not saved as a session.
     */
    suspend fun testPrint(product: Product): String {
        val id = "test-${System.currentTimeMillis()}"
        val last = File(getApplication<Application>().filesDir, "test").listFiles { f -> f.name.startsWith("photo-") }?.maxByOrNull { it.name }
        for (pose in 1..product.poses) {
            val dest = store.photo(id, pose)
            if (last != null) last.copyTo(dest, overwrite = true) else FakeCamera(millis = 0).capture(dest)
        }
        val session = Session(id, product, paidCents = 0, captured = (1..product.poses).toSet())
        return try {
            val sheet = composer.compose(session) ?: return "Nothing to print for ${product.name}."
            val n = printer.print(sheet, printMode(session), 1)
            if (n >= 1) "Test print done (${printMode(session)})." else "The printer stopped: ${printer.lastProblem?.let { staffText(it) } ?: printer.report().describe()}."
        } finally {
            store.dir(id).deleteRecursively()
        }
    }

    val isIdle get() = _controller.value.state.value is State.Attract

    override fun onCleared() { db.close() }
}

data class TestPhoto(val file: File, val width: Int, val height: Int, val millis: Long)
