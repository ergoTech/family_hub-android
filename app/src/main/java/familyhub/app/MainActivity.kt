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
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import familyhub.app.appearance.AppearanceStore
import familyhub.app.model.AppModel
import familyhub.app.model.LiveAppEnvironment
import familyhub.app.model.SavedStep
import familyhub.app.model.SavedUi
import familyhub.app.push.NotificationTap
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import kotlinx.coroutines.launch

/**
 * Keeps the app's state across configuration changes, and what it may keep of it across the death of its process
 * ([handle]: the tab, O1a's text, O7's hub; never a link's token); the hub's reads run in its scope.
 */
class AppViewModel(appLaunch: AppLaunch, handle: SavedStateHandle) : ViewModel() {
    val model = AppModel(
        appLaunch.env,
        viewModelScope,
        restored = handle.get<Bundle>(SAVED_UI)?.let(SavedUiBundle::read),
    ).also { model ->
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
        // Asked when the system saves the state: what the screens show then.
        handle.setSavedStateProvider(SAVED_UI) { SavedUiBundle.write(model.savedUi()) }
    }

    override fun onCleared() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(foreground)
        model.env.network.stop()
    }

    internal companion object {
        /** The [SavedStateHandle] key of what the app keeps across the death of its process. */
        const val SAVED_UI = "familyhub.savedUi"
    }
}

/** [SavedUi] in a [Bundle]: the tab's key, and O1's kept steps as two lists of kinds and values. */
internal object SavedUiBundle {
    private const val TAB = "tab"
    private const val KINDS = "kinds"
    private const val VALUES = "values"
    private const val ADDRESS = "address"
    private const val LINKED_ADDRESS = "linked-address"
    private const val SIGN_IN = "sign-in"

    fun write(ui: SavedUi): Bundle = Bundle().apply {
        ui.tab?.let { putString(TAB, it) }
        val kinds = ArrayList<String>()
        val values = ArrayList<String>()
        for (step in ui.steps) {
            when (step) {
                is SavedStep.Address -> {
                    kinds += if (step.linked) LINKED_ADDRESS else ADDRESS
                    values += step.text
                }
                is SavedStep.SignIn -> {
                    kinds += SIGN_IN
                    values += step.origin
                }
            }
        }
        putStringArrayList(KINDS, kinds)
        putStringArrayList(VALUES, values)
    }

    fun read(bundle: Bundle): SavedUi {
        val kinds = bundle.getStringArrayList(KINDS).orEmpty()
        val values = bundle.getStringArrayList(VALUES).orEmpty()
        val steps = kinds.zip(values).mapNotNull { (kind, value) ->
            when (kind) {
                ADDRESS -> SavedStep.Address(value)
                LINKED_ADDRESS -> SavedStep.Address(value, linked = true)
                SIGN_IN -> SavedStep.SignIn(value)
                else -> null
            }
        }
        return SavedUi(tab = bundle.getString(TAB), steps = steps)
    }
}

class MainActivity : AppCompatActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLink(intent)
    }

    /**
     * `familyhub://open?…` (a hub's page), `familyhub://connect?…` (its answer to app connect) and a link another app
     * shared as text (Chrome's «Share»). The token of a `familyhub://` link is never read: the scheme can be claimed by
     * any app. Nothing of the intent is logged.
     *
     * A tapped notification ([NotificationTap]) comes this way too. Any app can send such an intent, as the activity is
     * exported: it carries only a sealed push, which the model opens with this phone's key before it goes anywhere.
     */
    private fun handleLink(intent: Intent) {
        // The app brought back from the recents list gets its old launch intent again: not a new link.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            NotificationTap.ACTION -> NotificationTap.sealed(intent)?.let(app.model::tapNotification)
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
            initializer {
                val launch = DebugLaunch.from(intent, applicationContext) ?: AppLaunch(LiveAppEnvironment(applicationContext))
                AppViewModel(launch, createSavedStateHandle())
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        promptHost(this)
        // A recreated activity (rotation, theme) gets its first intent again: it was handled once already.
        if (savedInstanceState == null) handleLink(intent) else app.model.active?.languageMayHaveChanged()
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
