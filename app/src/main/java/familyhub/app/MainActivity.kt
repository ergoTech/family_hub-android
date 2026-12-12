package familyhub.app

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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import familyhub.app.appearance.AppearanceStore
import familyhub.app.model.AppModel
import familyhub.app.model.LiveAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot

/** Keeps the app's state across configuration changes; the hub's reads run in its scope. */
class AppViewModel : ViewModel() {
    val model = AppModel(LiveAppEnvironment, viewModelScope).also { it.start() }
}

class MainActivity : AppCompatActivity() {
    private val app: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
