package familyhub.app.calls

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.theme.LightColors
import familyhub.app.ui.CappedText
import familyhub.app.ui.ownDirection

/** Who calls and what about, over «Decline» and «Answer», or «Hang up» once the call is answered. */
@Composable
fun CallScreen(call: ShownCall, answer: () -> Unit, hangUp: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(top = 48.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                call.caller,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
                style = MaterialTheme.typography.headlineLarge.ownDirection(),
                textAlign = TextAlign.Center,
            )
            if (call.handle != call.caller) {
                Text(
                    call.handle,
                    modifier = Modifier.fillMaxWidth(),
                    color = FamilyHubTheme.colors.label2,
                    style = MaterialTheme.typography.titleMedium.ownDirection(),
                    textAlign = TextAlign.Center,
                )
            }
        }
        Row(
            modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (call.phase == ShownCall.Phase.Ringing) {
                CallButton(R.string.android_call_decline, R.drawable.ic_call_end, LightColors.danger, hangUp, Modifier.weight(1f))
                CallButton(R.string.android_call_answer, R.drawable.ic_call, LightColors.successText, answer, Modifier.weight(1f))
            } else {
                CallButton(R.string.android_call_hang_up, R.drawable.ic_call_end, LightColors.danger, hangUp, Modifier.weight(1f))
            }
        }
    }
}

/** A round button over its word. The fills are the light theme's in both: the white sign has too little contrast on the dark ones. */
@Composable
private fun CallButton(@StringRes label: Int, @DrawableRes icon: Int, fill: Color, onClick: () -> Unit, modifier: Modifier) {
    val words = stringResource(label)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier.size(72.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = fill, contentColor = Color.White),
        ) {
            Icon(painterResource(icon), contentDescription = words, modifier = Modifier.size(32.dp))
        }
        CappedText {
            // The button says it already.
            Text(
                words,
                modifier = Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}
