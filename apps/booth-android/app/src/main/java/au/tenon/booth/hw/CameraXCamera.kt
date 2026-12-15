package au.tenon.booth.hw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CaptureRequest
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Camera tuning from the operator menu. Real values are set on the tablet under the cabinet light. */
data class CameraTuning(
    /** Exposure compensation in the camera's own steps (often 1/3 or 1/2 EV each); 0 = auto. */
    val exposureSteps: Int = 0,
    /** Lock exposure and white balance once they've settled, so every frame of a session matches. */
    val lockAeAwb: Boolean = false,
    /** Flip prints left-right so they match the mirror the guests saw. */
    val mirrorPrints: Boolean = false,
    /**
     * Mains frequency for anti-banding (50 in Australia), set explicitly rather than left to auto.
     * (The stripes seen on early prints were not flicker: see PrintRenderer.shrinkByAveraging.)
     */
    val mainsHz: Int = 50,
) {
    val antibanding get() = if (mainsHz == 60) CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_60HZ else CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_50HZ
}

/**
 * The tablet's front camera through CameraX (Stage 0 decision: 1600x1200, Camera2 LIMITED).
 *
 * [bind] is called by the activity (CameraX use cases follow its lifecycle); the live mirror shows
 * [preview] through a PreviewView. [capture] takes a full-resolution still, turns it upright for the
 * landscape tablet (and flips it if [CameraTuning.mirrorPrints]) and writes a JPEG.
 */
class CameraXCamera(private val context: Context, var tuning: CameraTuning = CameraTuning()) : Camera {
    val preview: Preview = Preview.Builder().build()
    private val still = ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build())
        .build()
    private var control: androidx.camera.core.CameraControl? = null
    private var info: androidx.camera.core.CameraInfo? = null

    /** Why the camera isn't running, or null when it is. Shown in the operator menu. */
    @Volatile var problem: String? = "not started"
        private set

    /** Keep stills upright when the tablet is turned the other way up (sensorLandscape). */
    fun setRotation(rotation: Int) {
        preview.targetRotation = rotation
        still.targetRotation = rotation
    }

    /** Bind to [owner]'s lifecycle. Safe to call again (rotation, settings change). */
    fun bind(owner: LifecycleOwner, rotation: Int = Surface.ROTATION_0) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            runCatching {
                val provider = future.get()
                if (!provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) error("no front camera")
                preview.targetRotation = rotation
                still.targetRotation = rotation
                provider.unbindAll()
                val cam = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, still)
                control = cam.cameraControl
                info = cam.cameraInfo
                applyTuning()
            }.onSuccess { problem = null }.onFailure { problem = it.message ?: it.javaClass.simpleName }
        }, ContextCompat.getMainExecutor(context))
    }

    /** Apply [tuning] to the running camera. Locking waits a moment so auto exposure/white balance settle first. */
    @OptIn(ExperimentalCamera2Interop::class)
    suspend fun applyTuningNow() {
        val c = control ?: return
        val c2 = Camera2CameraControl.from(c)
        withContext(Dispatchers.Main) {
            c2.captureRequestOptions = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, tuning.antibanding)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, false)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, false).build()
            val range = info?.exposureState?.takeIf { it.isExposureCompensationSupported }?.exposureCompensationRange
            if (range != null) c.setExposureCompensationIndex(tuning.exposureSteps.coerceIn(range.lower, range.upper))
        }
        if (!tuning.lockAeAwb) return
        delay(1_500)
        withContext(Dispatchers.Main) {
            c2.captureRequestOptions = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, tuning.antibanding)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true).build()
        }
    }

    private val scope = MainScope()
    private var tuningJob: Job? = null

    /** Apply [tuning] in the background, replacing any earlier apply still waiting to lock. */
    fun applyTuning() {
        tuningJob?.cancel()
        tuningJob = scope.launch { runCatching { applyTuningNow() } }
    }

    override suspend fun capture(out: File) {
        problem?.let { error("camera not ready: $it") }
        val image = stillWithRetry(isOpen = { info?.cameraState?.value?.type == CameraState.Type.OPEN }) { takeStill() }
        val bitmap = try { upright(image) } finally { image.close() }
        withContext(Dispatchers.IO) {
            out.parentFile?.mkdirs()
            val tmp = File(out.path + ".part")
            tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            if (!tmp.renameTo(out)) { out.delete(); tmp.renameTo(out) || error("could not save $out") }
        }
        bitmap.recycle()
    }

    private suspend fun takeStill(): ImageProxy = suspendCancellableCoroutine { k ->
        still.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                if (k.isActive) k.resume(image) else image.close()
            }
            override fun onError(e: ImageCaptureException) { if (k.isActive) k.resumeWithException(e) }
        })
    }

    private fun upright(image: ImageProxy): Bitmap = orient(image.toBitmap(), image.imageInfo.rotationDegrees, tuning.mirrorPrints)
}

/**
 * Take a still once the camera is open, and once more if that fails. A press of the tablet's power
 * button closes the camera for a second or two (kiosk/StayAwake.kt turns the screen back on); without
 * the second try that would refund the guest and put the booth out of order.
 * Throws an ordinary exception on a timeout, never a CancellationException, so the flow sees the failure.
 */
internal suspend fun <T : Any> stillWithRetry(isOpen: () -> Boolean, take: suspend () -> T): T {
    var last: Throwable? = null
    repeat(2) {
        withTimeoutOrNull(5_000) { while (!isOpen()) delay(50) }
        try {
            withTimeoutOrNull(8_000) { take() }?.let { return it }
            last = IllegalStateException("the camera took too long")
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            last = t
        }
        delay(500) // let a closing camera report that it's closed before waiting for it to open
    }
    throw last!!
}

/** Turn a camera frame upright ([rotationDegrees] clockwise) and optionally flip it left-right. Recycles [raw] if it makes a new bitmap. */
internal fun orient(raw: Bitmap, rotationDegrees: Int, mirror: Boolean): Bitmap {
    val m = Matrix().apply {
        postRotate(rotationDegrees.toFloat())
        if (mirror) postScale(-1f, 1f)
    }
    if (m.isIdentity) return raw
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
}
