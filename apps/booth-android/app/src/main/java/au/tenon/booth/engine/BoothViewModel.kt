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
import au.tenon.booth.hw.CameraXCamera
import au.tenon.booth.hw.FakeCamera
import au.tenon.booth.hw.FakeLights
import au.tenon.booth.hw.FakePayment
import au.tenon.booth.hw.FakePrinter
import au.tenon.booth.hw.Hardware
import au.tenon.booth.hw.PrinterHealth
import au.tenon.booth.print.AndroidComposer
import au.tenon.booth.print.loadTemplate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Wires the booth together for the app. The camera is the tablet's front camera (or the fake one,
 * chosen in the operator menu); printer (Stage 3) and card reader (Stage 5) are still fakes.
 */
class BoothViewModel(app: Application) : AndroidViewModel(app) {
    private val db = BoothDb.open(app)
    val store = SessionStore(db, app.filesDir)

    private val _settings = MutableStateFlow(Settings.load(app))
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val fakeCamera = FakeCamera()
    /** The real camera. The activity binds it to its lifecycle; the mirror shows its preview. */
    val cameraX = CameraXCamera(app, _settings.value.cameraTuning)
    private var payment = FakePayment()
    private var printer = FakePrinter()
    private val lights = FakeLights()

    private val _controller = MutableStateFlow(build())
    val controller: StateFlow<BoothController> = _controller.asStateFlow()

    private var watch: Job? = null

    init {
        viewModelScope.launch { _controller.value.recover() }
        watch = _controller.value.watchPrinter()
    }

    private fun build(): BoothController {
        val s = _settings.value
        val fast = s.fastDemo
        payment = FakePayment(decline = s.fakeDecline, millis = if (fast) 1_500 else 3_000)
        printer = FakePrinter(
            health = if (s.fakePrinterDown) PrinterHealth.OutOfMedia else PrinterHealth.Ready,
            stopAfter = s.fakeMediaRunsOutAfter.takeIf { it >= 0 },
            millisPerSheet = if (fast) 6_000 else 25_000,
        )
        fakeCamera.fail = s.fakeCameraFail
        cameraX.tuning = s.cameraTuning
        val camera = if (s.realCamera && !s.fakeCameraFail) cameraX else fakeCamera
        val config = FlowConfig(prices = s.prices, freeEvent = s.freeEvent, filterCount = au.tenon.booth.print.Looks.all.size)
        val template = loadTemplate(getApplication(), s.template)
        return BoothController(
            scope = viewModelScope,
            machine = FlowMachine(config) { SessionIds.new() },
            hw = Hardware(camera, payment, printer, lights),
            store = store,
            composer = AndroidComposer(getApplication(), store) { _settings.value },
            printMode = { template.format(au.tenon.booth.print.formatOf(it.product)).printMode },
        )
    }

    /** Save settings from the operator menu. The flow restarts at Attract with them. */
    fun update(s: Settings) {
        Settings.save(getApplication(), s)
        _settings.value = s
        watch?.cancel()
        _controller.value = build()
        cameraX.applyTuning()
        watch = _controller.value.watchPrinter()
    }

    fun storeDao() = db.sessions()

    val isIdle get() = _controller.value.state.value is State.Attract

    override fun onCleared() { db.close() }
}
