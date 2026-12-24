package familyhub.app.ui.admin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.theme.FamilyHubTheme

/** A filled destructive button (`DestructiveFilledButton` of `fh:ios/FamilyHub/UI/Admin/AdminViews.swift`). */
@Composable
fun DestructiveButton(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false) {
    Button(
        onClick = onClick,
        enabled = enabled && !busy,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
            // Material's own disabled words are too faint for the contrast check; these still read as switched off.
            disabledContainerColor = FamilyHubTheme.colors.surface3,
            disabledContentColor = FamilyHubTheme.colors.label.copy(alpha = DISABLED_WORDS_ALPHA),
        ),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            Box(Modifier.size(8.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

private const val DISABLED_WORDS_ALPHA = 0.65f
