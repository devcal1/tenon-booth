package au.tenon.booth.ui

import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.fillMaxSize
import au.tenon.booth.hw.CameraXCamera

/**
 * The live mirror from the front camera. COMPATIBLE mode (a TextureView) so the Compose alpha that
 * dims the mirror for "eyes up" applies; the default SurfaceView would ignore it. PreviewView
 * mirrors the front camera, so guests see themselves as in a mirror.
 */
@Composable
fun CameraLive(camera: CameraXCamera) {
    AndroidView(
        factory = { ctx ->
            PreviewView(ctx).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
                camera.preview.surfaceProvider = surfaceProvider
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}
