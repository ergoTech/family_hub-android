package familyhub.app.ui.onboarding

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.ScanResult
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.theme.accentFilledButtonColors
import familyhub.app.ui.BarTitle
import java.util.concurrent.Executors

/**
 * The camera that reads QR codes (O2). The scanner screen owns the permission, the words and the result; this is only
 * the picture and the codes in it, so tests can put a source of strings in its place.
 */
interface QrCamera {
    /** The device has a camera at all (no camera: the screen says so without a Settings button). */
    fun isAvailable(context: Context): Boolean

    /**
     * Shows what the camera sees and calls [onCode] on the main thread with each QR code's text it reads. When no
     * camera can be started, [onUnavailable] is called (once, on the main thread) and nothing is shown.
     */
    @Composable
    fun Preview(modifier: Modifier, onUnavailable: () -> Unit, onCode: (String) -> Unit)
}

/** CameraX's preview and analysis, with ZXing's decoder, QR codes only (PLAN 6.1). */
object CameraXQrCamera : QrCamera {
    private const val TAG = "CameraXQrCamera"

    // The frames that are read. CameraX's default, 640 by 480, leaves a long link's code few pixels for each module.
    private val ANALYSIS_SIZE = Size(1280, 960)

    override fun isAvailable(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    @Composable
    override fun Preview(modifier: Modifier, onUnavailable: () -> Unit, onCode: (String) -> Unit) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val currentOnCode by rememberUpdatedState(onCode)
        val currentOnUnavailable by rememberUpdatedState(onUnavailable)
        val previewView = remember(context) {
            PreviewView(context).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                // A view like any other (a TextureView): a form's small viewfinder clips and scrolls it.
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }
        }
        DisposableEffect(lifecycleOwner, previewView) {
            val mainExecutor = ContextCompat.getMainExecutor(context)
            val analysisExecutor = Executors.newSingleThreadExecutor()
            val future = ProcessCameraProvider.getInstance(context)
            var provider: ProcessCameraProvider? = null
            var camera: Camera? = null
            var disposed = false
            future.addListener(
                {
                    if (disposed) return@addListener
                    try {
                        val cameraProvider = future.get()
                        provider = cameraProvider
                        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setResolutionSelector(
                                ResolutionSelector.Builder()
                                    .setResolutionStrategy(
                                        ResolutionStrategy(
                                            ANALYSIS_SIZE,
                                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                        ),
                                    )
                                    .build(),
                            )
                            .build()
                        // A code read after the screen went away (the callback is asynchronous) is dropped.
                        analysis.setAnalyzer(
                            analysisExecutor,
                            QrAnalyzer { code -> mainExecutor.execute { if (!disposed) currentOnCode(code) } },
                        )
                        // The back camera; a device that has only a front one (a tablet, a Chromebook) uses that.
                        val selector = when {
                            cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                            cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                            else -> {
                                currentOnUnavailable()
                                return@addListener
                            }
                        }
                        cameraProvider.unbindAll()
                        val bound = cameraProvider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                        camera = bound
                        // A camera that fails for good after it was bound (CameraX's CRITICAL errors: disabled by
                        // policy, a fatal error) says so instead of a black preview. One that another app holds is
                        // recoverable: CameraX opens it once it is free.
                        bound.cameraInfo.cameraState.observe(lifecycleOwner) { state ->
                            if (!disposed && state.error?.type == CameraState.ErrorType.CRITICAL) currentOnUnavailable()
                        }
                    } catch (e: Exception) {
                        // The camera cannot be bound (disabled by policy, none usable): the screen says so. Never log a
                        // code.
                        Log.w(TAG, "The camera could not start: ${e.javaClass.simpleName}")
                        currentOnUnavailable()
                    }
                },
                mainExecutor,
            )
            onDispose {
                disposed = true
                camera?.cameraInfo?.cameraState?.removeObservers(lifecycleOwner)
                provider?.unbindAll()
                analysisExecutor.shutdown()
            }
        }
        AndroidView(factory = { previewView }, modifier = modifier)
    }
}

/**
 * Hands over the text of a QR code in each frame that has one. Every frame is closed, whatever the decoder does with
 * it: CameraX sends no next one before that.
 */
internal class QrAnalyzer(
    private val decoder: QrDecoder = QrDecoder(),
    private val onCode: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    override fun analyze(image: ImageProxy) {
        val code = try {
            // The first plane of CameraX's default format, YUV_420_888, is the luminance.
            val plane = image.planes[0]
            val crop = image.cropRect
            decoder.decode(plane.buffer, plane.rowStride, plane.pixelStride, crop.left, crop.top, crop.width(), crop.height())
        } catch (e: Exception) {
            // ZXing's own failures are a null; anything else would take the app down from this thread. Never log a code.
            Log.w(TAG, "A frame could not be read: ${e.javaClass.simpleName}")
            null
        } finally {
            image.close()
        }
        code?.let(onCode)
    }

    private companion object {
        const val TAG = "QrAnalyzer"
    }
}

/** Whether the app may use the camera (`CameraAccess`). */
enum class CameraAccess {
    Allowed,

    /**
     * The person said no. While the system still asks (`shouldShowRequestPermissionRationale`), the screen asks again;
     * after a second no it no longer does, and the Settings button is the way.
     */
    Denied,

    /** Not asked yet: the system's question is on its way. */
    NotDetermined,

    /** No camera: the same words without the Settings button. */
    Unavailable,
}

/** O2's words and buttons for the camera's state (`ScannerSheet`'s content). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerScreen(model: AppModel, camera: QrCamera, onCancel: () -> Unit) {
    val context = LocalContext.current
    var access by remember {
        mutableStateOf(
            when {
                !camera.isAvailable(context) -> CameraAccess.Unavailable
                hasCameraPermission(context) -> CameraAccess.Allowed
                else -> CameraAccess.NotDetermined
            },
        )
    }
    val activity = LocalActivity.current
    // Whether the system still shows its question: read after each answer, because a second «Denied» over the
    // first changes no state and would leave a button that the system no longer answers.
    var canAsk by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canAsk = !granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true
        access = if (granted) CameraAccess.Allowed else CameraAccess.Denied
    }
    // Not saved across a recreation: a saved «allowed» would outlive the permission when the process dies.
    LaunchedEffect(Unit) {
        if (access == CameraAccess.NotDetermined) request.launch(Manifest.permission.CAMERA)
    }
    // Back from the system's Settings: the person may have allowed the camera there.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (access == CameraAccess.Denied && hasCameraPermission(context)) access = CameraAccess.Allowed
    }
    Scaffold(
        topBar = {
            // A pushed screen: Up at the start, as Android's top app bars have it (iOS's sheet has «Cancel» at the end).
            TopAppBar(
                title = { BarTitle(stringResource(R.string.ios_scan_title)) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        // The bar's insets are taken here: the viewfinder's notes do not add the navigation bar a second time.
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when (access) {
                CameraAccess.Allowed -> Viewfinder(model, camera, onUnavailable = { access = CameraAccess.Unavailable })
                CameraAccess.NotDetermined -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                CameraAccess.Denied, CameraAccess.Unavailable -> {
                    CameraUnavailable(
                        showsSettings = access == CameraAccess.Denied,
                        askAgain = if (access == CameraAccess.Denied && canAsk) {
                            { request.launch(Manifest.permission.CAMERA) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** The live camera with the hint and the notes over its lower edge. */
@Composable
private fun Viewfinder(model: AppModel, camera: QrCamera, onUnavailable: () -> Unit) {
    var note: ScanResult? by remember { mutableStateOf(null) }
    // The same code is seen in every frame: it is read once, until another one is in front of the camera.
    var last: String? by remember { mutableStateOf(null) }
    val haptic = LocalHapticFeedback.current
    Box(Modifier.fillMaxSize()) {
        camera.Preview(Modifier.fillMaxSize(), onUnavailable) { payload ->
            if (payload == last) return@Preview
            last = payload
            when (val result = model.scan(payload)) {
                ScanResult.Opened -> haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                else -> note = result
            }
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(20.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ScanNote(note)
            Text(stringResource(R.string.ios_scan_hint), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
}

/** What the last code said, when it was not a hub link (`ScannerSheet.Note`). */
@Composable
private fun ScanNote(note: ScanResult?) {
    val context = LocalContext.current
    when (note) {
        ScanResult.NotHub -> Text(
            stringResource(R.string.ios_scan_not_hub),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = FamilyHubTheme.colors.warningText,
            textAlign = TextAlign.Center,
        )
        is ScanResult.Setup -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.ios_link_setup_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.ios_link_setup_text), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Button(onClick = { openInBrowser(context, note.url) }, colors = accentFilledButtonColors()) {
                Text(stringResource(R.string.ios_link_open_safari))
            }
        }
        ScanResult.Opened, null -> Unit
    }
}

/**
 * «No access to the camera»: the text, and the system's question again ([askAgain]) while it still asks, else the
 * app's page in the system Settings when the person can change it there.
 */
@Composable
private fun CameraUnavailable(showsSettings: Boolean, askAgain: (() -> Unit)?) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GreyCircleIcon(R.drawable.ic_camera)
        OnboardingHeading(
            title = stringResource(R.string.ios_scan_camera_denied_title),
            text = stringResource(if (askAgain != null) R.string.android_scan_camera_ask_text else R.string.ios_scan_camera_denied_text),
        )
        if (askAgain != null) {
            PrimaryButton(
                title = stringResource(R.string.android_scan_allow_camera),
                onClick = askAgain,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (showsSettings) {
            PrimaryButton(
                title = stringResource(R.string.ios_scan_open_settings),
                onClick = { openAppSettings(context) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

/**
 * Hands a setup link to the browser unchanged: the app neither parses it further nor keeps it. A device with no app
 * that opens it says so for a moment instead of doing nothing.
 */
internal fun openInBrowser(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.android_no_browser, Toast.LENGTH_LONG).show()
    }
}
