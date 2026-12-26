package pl.adixlink.spectra.ui

import android.content.Context
import android.util.Size
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import pl.adixlink.spectra.core.Qr
import pl.adixlink.spectra.core.QrFound
import java.util.concurrent.Executors

class Sighting(val code: QrFound, val turn: Int)

class Lens(context: Context) {
    val controller = LifecycleCameraController(context).apply {
        setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        imageAnalysisResolutionSelector = ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
    }
    var live by mutableStateOf(false)
        internal set
    var hasLight by mutableStateOf(false)
        internal set
    var lit by mutableStateOf(false)
        internal set

    fun light(on: Boolean) {
        controller.enableTorch(on)
    }
}

@Composable
fun rememberLens(): Lens {
    val context = LocalContext.current
    return remember { Lens(context) }
}

@Composable
fun LensView(lens: Lens, modifier: Modifier, onSight: (Sighting) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val seen by rememberUpdatedState(onSight)
    val view = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            controller = lens.controller
        }
    }
    DisposableEffect(owner) {
        val worker = Executors.newSingleThreadExecutor()
        val stream = Observer<PreviewView.StreamState> {
            if (it == PreviewView.StreamState.STREAMING) {
                lens.live = true
                lens.hasLight = lens.controller.cameraInfo?.hasFlashUnit() == true
            }
        }
        val torch = Observer<Int> { lens.lit = it == TorchState.ON }
        lens.controller.setImageAnalysisAnalyzer(worker) { image ->
            image.use(::look)?.let { context.mainExecutor.execute { seen(it) } }
        }
        lens.controller.bindToLifecycle(owner)
        view.previewStreamState.observe(owner, stream)
        lens.controller.torchState.observe(owner, torch)
        onDispose {
            view.previewStreamState.removeObserver(stream)
            lens.controller.torchState.removeObserver(torch)
            lens.controller.clearImageAnalysisAnalyzer()
            lens.controller.unbind()
            worker.shutdown()
        }
    }
    AndroidView({ view }, modifier)
}

private fun look(image: ImageProxy): Sighting? {
    val plane = image.planes[0]
    val light = ByteArray(plane.rowStride * image.height)
    plane.buffer.run { get(light, 0, minOf(remaining(), light.size)) }
    val part = image.cropRect
    val code = Qr.find(light, plane.rowStride, image.height, part.left, part.top, part.width(), part.height()) ?: return null
    return Sighting(code, image.imageInfo.rotationDegrees)
}
