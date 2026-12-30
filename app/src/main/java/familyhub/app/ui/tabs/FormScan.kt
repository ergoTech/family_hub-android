package familyhub.app.ui.tabs

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import familyhub.app.R
import familyhub.app.model.ModuleFormModel
import familyhub.app.ui.BarTitle
import familyhub.app.ui.onboarding.CameraAccess
import familyhub.app.ui.onboarding.CameraXQrCamera
import familyhub.app.ui.onboarding.GreyCircleIcon
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.onboarding.QrCamera
import familyhub.app.ui.ownDirection
import familyhub.hubkit.tabs.FormField
import kotlinx.coroutines.delay

// The camera of a module form's `scan: qr` field (`fh:docs/CONTRACT.md`, "Scan and pins"; `fh:docs/DESIGN.md` 8.9):
// the scan layout of a form that is that one field (`ScanFormView.swift`), and the scanner a field's button opens in
// any other form (`FieldScan.swift`), family-hub v1.23.0. The camera is the onboarding's (ZXing). What a receiver's
// code (`pins: receiver`) adds to the scanner on iOS (a hint for another QR, grouping, paste) is not here yet.

/** The camera of the forms; tests put a source of strings in its place. */
val LocalQrCamera = staticCompositionLocalOf<QrCamera> { CameraXQrCamera }

/** How long a refusal stays over the camera before it reads again. */
private const val REFUSAL_MS = 2_000L

/** The guide over the viewfinder: four corner brackets on a centred square. */
private val BRACKET_SIDE = 220.dp
private val BRACKET_LENGTH = 32.dp
private val BRACKET_RADIUS = 12.dp
private val BRACKET_STROKE = 4.dp

/** The camera permission as one screen sees it. */
private class CameraGate(
    val access: CameraAccess,
    /** The system still shows its question after a «no». */
    val canAsk: Boolean,
    val request: () -> Unit,
    val unavailable: () -> Unit,
)

@Composable
private fun rememberCameraGate(camera: QrCamera): CameraGate {
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun rationale() = activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true
    var access by remember {
        mutableStateOf(
            when {
                !camera.isAvailable(context) -> CameraAccess.Unavailable
                hasCameraPermission(context) -> CameraAccess.Allowed
                // Refused once already: the form does not ask again by itself.
                rationale() -> CameraAccess.Denied
                else -> CameraAccess.NotDetermined
            },
        )
    }
    var canAsk by remember { mutableStateOf(access == CameraAccess.Denied) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canAsk = !granted && rationale()
        access = if (granted) CameraAccess.Allowed else CameraAccess.Denied
    }
    // Back from the system's Settings: the person may have allowed the camera there.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (access != CameraAccess.Unavailable && hasCameraPermission(context)) access = CameraAccess.Allowed
    }
    return CameraGate(
        access,
        canAsk,
        request = { launcher.launch(Manifest.permission.CAMERA) },
        unavailable = { access = CameraAccess.Unavailable },
    )
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

/**
 * A form that is one `scan: qr` field. It opens on the camera; with no camera to use (none, or not allowed) or with a
 * screen reader that explores by touch (TalkBack) it opens on the field. [entry] draws the form's field with what goes
 * under it.
 */
@Composable
internal fun ScanLayout(
    form: ModuleFormModel,
    field: FormField,
    submit: () -> Unit,
    entry: @Composable (footer: @Composable () -> Unit) -> Unit,
) {
    val camera = LocalQrCamera.current
    val context = LocalContext.current
    val gate = rememberCameraGate(camera)
    val usable = !form.cameraFailed && gate.access != CameraAccess.Unavailable
    LaunchedEffect(form, field.key) {
        if (form.scanMode != null) return@LaunchedEffect
        val explores = context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        if (gate.access == CameraAccess.Denied) form.cameraDenied = true
        form.scanMode = if (explores || !usable || gate.access == CameraAccess.Denied) {
            ModuleFormModel.ScanMode.Code
        } else {
            ModuleFormModel.ScanMode.Camera
        }
    }
    when (form.scanMode) {
        null -> Unit
        ModuleFormModel.ScanMode.Camera -> ScanCamera(form, field, camera, gate, submit)
        ModuleFormModel.ScanMode.Code -> entry {
            if (usable) CodeFooter(form, gate)
        }
    }
}

/** The camera: the viewfinder, the guide, the words under it and the way to type the code. */
@Composable
private fun ScanCamera(form: ModuleFormModel, field: FormField, camera: QrCamera, gate: CameraGate, submit: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(gate.access) {
        when (gate.access) {
            CameraAccess.NotDetermined -> gate.request()
            CameraAccess.Denied -> {
                form.cameraDenied = true
                form.scanMode = ModuleFormModel.ScanMode.Code
            }
            CameraAccess.Unavailable -> {
                form.cameraFailed = true
                form.scanMode = ModuleFormModel.ScanMode.Code
            }
            CameraAccess.Allowed -> form.cameraDenied = false
        }
    }
    val problem = form.problem
    // The module refused the code: its sentence shows for a moment, then the camera reads again.
    // Counted once nothing is on its way: a form the hub refused is still being read again when the problem shows.
    LaunchedEffect(form.problemCount, form.saving) {
        if (form.saving || form.problem == null) return@LaunchedEffect
        delay(REFUSAL_MS)
        form.resumeScan()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp).semantics { testTag = "scan.page" }) {
        Box(
            Modifier
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .fillMaxWidth()
                .height(300.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black),
        ) {
            if (gate.access == CameraAccess.Allowed) {
                val words = stringResource(R.string.ios_forms_scan_viewfinder)
                Box(
                    Modifier.fillMaxSize().semantics {
                        testTag = "scan.viewfinder"
                        contentDescription = words
                    },
                ) {
                    camera.Preview(Modifier.fillMaxSize(), onUnavailable = gate.unavailable) { code ->
                        if (form.scanned(code, SystemClock.elapsedRealtime())) {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            submit()
                        }
                    }
                }
            }
            ScanBrackets()
            when {
                form.saving -> Shade("scan.checking") {
                    CircularProgressIndicator(color = Color.White)
                    Text(
                        form.values[field.key].orEmpty(),
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.ios_forms_scan_checking),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                    )
                }
                problem != null -> Shade("scan.refused") {
                    Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = Color.White)
                    Text(
                        problem.text,
                        style = MaterialTheme.typography.bodyMedium.ownDirection(),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        Text(
            stringResource(R.string.ios_forms_scan_title),
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        form.description?.let {
            Text(
                it,
                modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 6.dp),
                style = MaterialTheme.typography.bodyMedium.ownDirection(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        form.notice?.let { NoticeCard(R.drawable.ic_info, it, "form.notice") }
        TextButton(
            onClick = { form.scanMode = ModuleFormModel.ScanMode.Code },
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).semantics { testTag = "scan.manual" },
        ) {
            Icon(painterResource(R.drawable.ic_keyboard), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.ios_forms_scan_manual), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** What lies over the camera; it is read out when it appears. */
@Composable
private fun Shade(tag: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            // Dark enough for white words over a white wall.
            .background(Color.Black.copy(alpha = 0.65f))
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .semantics(mergeDescendants = true) {
                testTag = tag
                liveRegion = LiveRegionMode.Polite
            },
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun ScanBrackets() {
    Canvas(Modifier.fillMaxSize()) {
        val side = BRACKET_SIDE.toPx()
        val length = BRACKET_LENGTH.toPx()
        val radius = BRACKET_RADIUS.toPx()
        val x = (size.width - side) / 2
        val y = (size.height - side) / 2
        val path = Path()
        for ((corner, dx, dy) in listOf(
            Triple(Offset(x, y), 1f, 1f),
            Triple(Offset(x + side, y), -1f, 1f),
            Triple(Offset(x, y + side), 1f, -1f),
            Triple(Offset(x + side, y + side), -1f, -1f),
        )) {
            path.moveTo(corner.x, corner.y + dy * length)
            path.lineTo(corner.x, corner.y + dy * radius)
            path.quadraticTo(corner.x, corner.y, corner.x + dx * radius, corner.y)
            path.lineTo(corner.x + dx * length, corner.y)
        }
        drawPath(
            path,
            Color.White.copy(alpha = 0.9f),
            style = Stroke(BRACKET_STROKE.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** Under the field of the scan layout: back to the camera, or where to allow it. */
@Composable
private fun CodeFooter(form: ModuleFormModel, gate: CameraGate) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (form.cameraDenied && gate.access != CameraAccess.Allowed) {
            Text(
                stringResource(R.string.ios_tabs_field_scan_denied),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            TextButton(
                onClick = { if (gate.canAsk) gate.request() else openAppSettings(context) },
                modifier = Modifier.semantics { testTag = "scan.allow" },
            ) {
                Text(stringResource(if (gate.canAsk) R.string.android_scan_allow_camera else R.string.ios_scan_open_settings))
            }
        } else {
            TextButton(
                onClick = { form.scanMode = ModuleFormModel.ScanMode.Camera },
                modifier = Modifier.semantics { testTag = "scan.camera" },
            ) {
                Icon(painterResource(R.drawable.ic_qr_scan), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.ios_forms_scan_camera), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** The scanner of a field's button, over the form: the first code read fills the field and closes it. */
@Composable
internal fun FieldScanDialog(form: ModuleFormModel) {
    val key = form.scanningKey ?: return
    Dialog(
        onDismissRequest = { form.scanningKey = null },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        SystemBarIcons()
        FieldScanPage(form, key)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FieldScanPage(form: ModuleFormModel, key: String) {
    val camera = LocalQrCamera.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val gate = rememberCameraGate(camera)
    // Every frame has the code: the first fills the field.
    val done = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (gate.access == CameraAccess.NotDetermined) gate.request()
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.ios_scan_title)) },
                navigationIcon = {
                    IconButton(onClick = { form.scanningKey = null }, modifier = Modifier.semantics { testTag = "scan.close" }) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when (gate.access) {
                CameraAccess.Allowed -> {
                    camera.Preview(Modifier.fillMaxSize(), onUnavailable = gate.unavailable) { code ->
                        if (done.value) return@Preview
                        done.value = true
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        form.type(key, code)
                        form.scanningKey = null
                    }
                    Text(
                        stringResource(R.string.ios_tabs_field_scan_hint),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(20.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                            .padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
                CameraAccess.NotDetermined -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                CameraAccess.Denied, CameraAccess.Unavailable -> Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    GreyCircleIcon(R.drawable.ic_camera)
                    Text(
                        stringResource(R.string.ios_scan_camera_denied_title),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        stringResource(R.string.ios_tabs_field_scan_denied),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                    if (gate.access == CameraAccess.Denied) {
                        PrimaryButton(
                            title = stringResource(
                                if (gate.canAsk) R.string.android_scan_allow_camera else R.string.ios_scan_open_settings,
                            ),
                            onClick = { if (gate.canAsk) gate.request() else openAppSettings(context) },
                        )
                    }
                }
            }
        }
    }
}
