package familyhub.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import familyhub.app.R
import familyhub.app.ui.onboarding.CameraAccess
import familyhub.app.ui.onboarding.GreyCircleIcon
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.onboarding.QrCamera

/** The camera of a pairing's code, over the confirmation's sheet: the first QR code read is handed to [onCode]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConfirmScanDialog(camera: QrCamera, close: () -> Unit, onCode: (String) -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { BarTitle(stringResource(R.string.ios_scan_title)) },
                    navigationIcon = {
                        IconButton(onClick = close) {
                            Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                        }
                    },
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), contentAlignment = Alignment.Center) {
                Viewfinder(camera, onCode)
            }
        }
    }
}

@Composable
private fun Viewfinder(camera: QrCamera, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val haptic = LocalHapticFeedback.current
    var access by remember {
        mutableStateOf(if (isAllowed(context)) CameraAccess.Allowed else CameraAccess.NotDetermined)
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
        if (access == CameraAccess.Denied && isAllowed(context)) access = CameraAccess.Allowed
    }
    // Every frame has the code: the first is taken.
    val done = remember { mutableStateOf(false) }
    when (access) {
        CameraAccess.Allowed -> camera.Preview(Modifier.fillMaxSize(), onUnavailable = { access = CameraAccess.Unavailable }) { code ->
            if (!done.value) {
                done.value = true
                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                onCode(code)
            }
        }
        CameraAccess.NotDetermined -> CircularProgressIndicator()
        CameraAccess.Denied, CameraAccess.Unavailable -> Column(
            Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            GreyCircleIcon(R.drawable.ic_camera)
            Text(
                stringResource(R.string.ios_scan_camera_denied_title),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            if (access == CameraAccess.Denied) {
                PrimaryButton(
                    stringResource(if (canAsk) R.string.android_scan_allow_camera else R.string.ios_scan_open_settings),
                    onClick = { if (canAsk) request.launch(Manifest.permission.CAMERA) else openAppSettings(context) },
                )
            }
        }
    }
}

private fun isAllowed(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
