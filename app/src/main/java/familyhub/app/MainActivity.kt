package familyhub.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import familyhub.app.appearance.AppearanceStore
import familyhub.app.model.AppModel
import familyhub.app.model.LiveAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import kotlinx.coroutines.launch

/** Keeps the app's state across configuration changes; the hub's reads run in its scope. */
class AppViewModel(appLaunch: AppLaunch) : ViewModel() {
    val model = AppModel(appLaunch.env, viewModelScope).also { model ->
        val started = model.start()
        // The debug launch's `screen`: after the hub has answered, so the app's own launch rule does not undo it.
        appLaunch.tab?.let { tab -> viewModelScope.launch { started.join(); model.tab = tab } }
        appLaunch.afterStart?.let { run -> viewModelScope.launch { run(model) } }
    }

    /** The app's own foreground and background: the process's, not an activity's (a rotation changes no state of it). */
    private val foreground = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            model.appStarted()
        }

        override fun onStop(owner: LifecycleOwner) = model.appStopped()
    }

    init {
        ProcessLifecycleOwner.get().lifecycle.addObserver(foreground)
    }

    override fun onCleared() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(foreground)
        model.env.network.stop()
    }
}

class MainActivity : AppCompatActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLink(intent)
    }

    /**
     * `familyhub://open?…` (a hub's page) and a link another app shared as text (Chrome's «Share»). The token of a
     * `familyhub://` link is never read: the scheme can be claimed by any app. Nothing of the intent is logged.
     */
    private fun handleLink(intent: Intent) {
        // The app brought back from the recents list gets its old launch intent again: not a new link.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString?.let(app.model::openAppLink)
            Intent.ACTION_SEND -> if (intent.type == "text/plain") {
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let(app.model::receiveShared)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        promptHost(this)
    }

    override fun onDestroy() {
        if ((app.model.env as? LiveAppEnvironment)?.promptHost === this) promptHost(null)
        super.onDestroy()
    }

    /** The owner's prompt (BiometricPrompt) shows over this activity while it is the one in front. */
    private fun promptHost(activity: MainActivity?) {
        (app.model.env as? LiveAppEnvironment)?.promptHost = activity
    }

    // Debug builds may run on a fake hub, named by the launch intent's extras; a release build never does.
    // Internal: the activity tests read the app state.
    internal val app: AppViewModel by viewModels {
        viewModelFactory {
            initializer { AppViewModel(DebugLaunch.from(intent) ?: AppLaunch(LiveAppEnvironment(applicationContext))) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        promptHost(this)
        // A recreated activity (rotation, theme) gets its first intent again: it was handled once already.
        if (savedInstanceState == null) handleLink(intent)
        val appearance = AppearanceStore(this).appearance
        setContent {
            val setting by appearance.collectAsState(initial = null)
            // Until the choice is read, the launch background stays on screen.
            val dark = setting?.isDark(isSystemInDarkTheme()) ?: return@setContent
            // The bar icons must follow the chosen theme, not the system one.
            LaunchedEffect(dark) {
                // With minSdk 30 the `auto` style ignores its scrims: the system adds its own.
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            FamilyHubTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) { AppRoot(app.model) }
            }
        }
    }
}
