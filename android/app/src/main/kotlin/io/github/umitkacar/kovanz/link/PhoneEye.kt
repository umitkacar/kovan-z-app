package io.github.umitkacar.kovanz.link

import android.content.Context
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfoUnavailableException
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.AndroidExternalSurface
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/**
 * The camera of the phone, for looking and for reading codes. There is no part here that takes a photo or a film: a picture lives in
 * the memory until it has been read, and the next one takes its place.
 */
class PhoneEye(private val context: Context) : Eye {
    private var request by mutableStateOf<SurfaceRequest?>(null)
    override var reach by mutableStateOf(1f..1f); private set
    private var camera: Camera? = null
    private var turn = 0
    /** Takes away all that the last opening has made. */
    private var end: (() -> Unit)? = null

    override fun open(owner: LifecycleOwner, looks: () -> Unit, seen: (String) -> Unit, broken: () -> Unit) {
        close()
        val mine = turn
        val coming = ProcessCameraProvider.getInstance(context)
        // It may come after the person has gone: then nothing is opened.
        coming.addListener({ if (mine == turn && !starts({ coming.get() }, owner, looks, { if (mine == turn) seen(it) }) { if (mine == turn) broken() }) broken() }, context.mainExecutor)
    }

    private fun starts(come: () -> ProcessCameraProvider, owner: LifecycleOwner, looks: () -> Unit, seen: (String) -> Unit, broken: () -> Unit): Boolean = try {
        val cameras = come()
        val preview = Preview.Builder().build().apply { setSurfaceProvider { request = it } }
        val reads = ImageAnalysis.Builder().setResolutionSelector(sharp).build()
        val work = Executors.newSingleThreadExecutor()
        end = { reads.clearAnalyzer(); cameras.unbind(preview, reads); work.shutdown() }
        reads.setAnalyzer(work) { picture -> looks(); readAndDrop(picture)?.let { context.mainExecutor.execute { seen(it) } } }
        val back = CameraSelector.DEFAULT_BACK_CAMERA
        val here = cameras.bindToLifecycle(owner, if (cameras.hasCamera(back)) back else CameraSelector.DEFAULT_FRONT_CAMERA, preview, reads)
        camera = here
        val state = here.cameraInfo.cameraState
        // The first word comes at once and is still about the opening before this one.
        var isOld = true
        state.observe(owner) { if (!isOld && it.error?.type == CameraState.ErrorType.CRITICAL) broken() }
        isOld = false
        val zoom = here.cameraInfo.zoomState
        zoom.observe(owner) { reach = it.minZoomRatio..it.maxZoomRatio }
        end = { state.removeObservers(owner); zoom.removeObservers(owner); reads.clearAnalyzer(); cameras.unbind(preview, reads); work.shutdown() }
        true
    } catch (_: ExecutionException) { false } catch (_: CameraInfoUnavailableException) { false
    } catch (_: IllegalArgumentException) { false } catch (_: IllegalStateException) { false } catch (_: SecurityException) { false }

    override fun close() {
        turn++
        end?.invoke()
        end = null
        request = null
        camera = null
        reach = 1f..1f
    }

    override fun nears(to: Float) { camera?.cameraControl?.setZoomRatio(to) }

    @Composable override fun Picture(modifier: Modifier) = Box(modifier, Alignment.Center) { request?.let { key(it) { Seen(it) } } }

    private companion object {
        val sharp: ResolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
    }
}

/** The text of a code in one picture of the camera. The picture is given back whether there is one or not, and nothing else of it goes on. */
internal fun readAndDrop(picture: ImageProxy): String? = picture.use {
    val grey = it.planes[0]
    val bytes = ByteArray(grey.buffer.remaining()).also(grey.buffer::get)
    // The last line may end with the picture; the reader wants it whole.
    CodeReader.read(if (bytes.size < grey.rowStride * it.height) bytes.copyOf(grey.rowStride * it.height) else bytes, grey.rowStride, it.width, it.height)
}

/** The surface turns the picture upright by itself; only its shape has to be told. */
@Composable
private fun Seen(request: SurfaceRequest) {
    val context = LocalContext.current
    var turned by remember { mutableIntStateOf(0) }
    LaunchedEffect(request) { request.setTransformationInfoListener(context.mainExecutor) { turned = it.rotationDegrees } }
    val (width, height) = request.resolution.let { it.width to it.height }
    AndroidExternalSurface(Modifier.aspectRatio(if (turned % 180 == 0) width / height.toFloat() else height / width.toFloat()), surfaceSize = IntSize(width, height)) {
        onSurface { surface, _, _ ->
            surface.onDestroyed { request.invalidate() }
            request.provideSurface(surface, context.mainExecutor) {}
        }
    }
}
