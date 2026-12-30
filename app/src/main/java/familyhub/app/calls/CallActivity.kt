package familyhub.app.calls

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import familyhub.app.appearance.AppearanceStore
import familyhub.app.push.AppPushes
import familyhub.app.theme.FamilyHubTheme

/**
 * The call on the whole screen, also over a locked one: the system opens it from the call's notification while the phone is
 * locked or dark, and a tap on the notification does. It closes with its call and never unlocks anything.
 */
class CallActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val system = AppPushes.calls(this).system
        val appearance = AppearanceStore(this).appearance
        setContent {
            val call by system.shown.collectAsState()
            val shown = call?.takeIf { it.phase != ShownCall.Phase.Ending }
            LaunchedEffect(shown == null) { if (shown == null) finish() }
            val setting by appearance.collectAsState(initial = null)
            val dark = setting?.isDark(isSystemInDarkTheme()) ?: return@setContent
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            FamilyHubTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) {
                    shown?.let { CallScreen(it, answer = { system.answer(it.id) }, hangUp = { system.hangUp(it.id) }) }
                }
            }
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, CallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }
}
