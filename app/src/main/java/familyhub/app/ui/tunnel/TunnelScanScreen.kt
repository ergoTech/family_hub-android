package familyhub.app.ui.tunnel

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.TunnelModel
import familyhub.app.ui.BarTitle
import familyhub.app.ui.SecureWindow
import familyhub.app.ui.family.PageBack
import familyhub.app.ui.onboarding.CameraAccess
import familyhub.app.ui.onboarding.GreyCircleIcon
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.onboarding.QrCamera
import familyhub.hubkit.models.TunnelScope

/**
 * The scanner of «Upload profile» (`TunnelScanSheet` of `TunnelSheets.swift`, family-hub v1.23.0): the first QR code read
 * is the profile's text and goes to the hub, with the step-up. The code holds a private key: its text is in no state here,
 * and the window is in no screenshot or list of recent apps while the camera looks at it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TunnelScanScreen(hub: ActiveHub, scope: TunnelScope, camera: QrCamera, close: () -> Unit, modifier: Modifier = Modifier) {
    val model = remember(hub, scope) { TunnelModel.of(hub, scope) }
    val context = LocalContext.current
    val activity = LocalActivity.current
    val haptic = LocalHapticFeedback.current
    var access by remember {
        mutableStateOf(
            when {
                !camera.isAvailable(context) -> CameraAccess.Unavailable
                hasCameraPermission(context) -> CameraAccess.Allowed
                else -> CameraAccess.NotDetermined
            },
        )
    }
    // Whether the system still shows its question, read after each answer (as on the hub's scanner).
    var canAsk by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canAsk = !granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true
        access = if (granted) CameraAccess.Allowed else CameraAccess.Denied
    }
    LaunchedEffect(Unit) {
        if (access == CameraAccess.NotDetermined) request.launch(Manifest.permission.CAMERA)
    }
    // Back from the system's Settings: the person may have allowed the camera there.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (access == CameraAccess.Denied && hasCameraPermission(context)) access = CameraAccess.Allowed
    }
    val upload = rememberTunnelUpload(model, camera, openScan = {}, chosen = close)
    // The same code is seen in every frame: the first is the profile, the rest are not sent again.
    val done = remember { mutableStateOf(false) }
    SecureWindow()
    PageBack(close)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.tunnel_upload_scan)) },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when (access) {
                CameraAccess.Allowed -> {
                    camera.Preview(Modifier.fillMaxSize(), onUnavailable = { access = CameraAccess.Unavailable }) { code ->
                        if (done.value) return@Preview
                        done.value = true
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        model.upload(code)
                        close()
                    }
                    Hint(upload.chooseFile, Modifier.align(Alignment.BottomCenter))
                }
                CameraAccess.NotDetermined -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                CameraAccess.Denied, CameraAccess.Unavailable -> NoCamera(
                    button = when {
                        access == CameraAccess.Unavailable -> null
                        canAsk -> R.string.android_scan_allow_camera to { request.launch(Manifest.permission.CAMERA) }
                        else -> R.string.ios_scan_open_settings to { openAppSettings(context) }
                    },
                    chooseFile = upload.chooseFile,
                )
            }
        }
    }
}

/** What to point at, over the picture's lower edge, and the way to a file instead. */
@Composable
private fun Hint(chooseFile: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .navigationBarsPadding()
            .padding(20.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.ios_forms_scan_title),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(stringResource(R.string.tunnel_scan_hint), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        ChooseFile(chooseFile)
    }
}

@Composable
private fun ChooseFile(chooseFile: () -> Unit) {
    TextButton(onClick = chooseFile, modifier = Modifier.testTag("tunnel.scan.file")) {
        Icon(painterResource(R.drawable.ic_lucide_file_text), contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.tunnel_upload_file), modifier = Modifier.padding(start = 8.dp))
    }
}

/** «No access to the camera»: the system's question again while it still asks, else the app's page in its Settings. */
@Composable
private fun NoCamera(button: Pair<Int, () -> Unit>?, chooseFile: () -> Unit) {
    Column(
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
        button?.let { (title, action) -> PrimaryButton(stringResource(title), onClick = action) }
        ChooseFile(chooseFile)
    }
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
