package familyhub.app.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Shows every token on the screenshots. Test only, so its words are not resources. */
@Composable
fun SampleScreen() {
    val colors = FamilyHubTheme.colors
    Surface(Modifier.fillMaxSize()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Family Hub", style = MaterialTheme.typography.headlineMedium)
                StatusLines("On the background")
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        StatusLines("On a card")
                        Text("Secondary text", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Accent text", color = colors.accent)
                    }
                }
                Button(onClick = {}, colors = accentFilledButtonColors()) { Text("Filled button") }
                TextButton(onClick = {}) { Text("Text button") }
            }
            NavigationBar {
                NavigationBarItem(selected = true, onClick = {}, icon = { Text("●") }, label = { Text("Services") })
                NavigationBarItem(selected = false, onClick = {}, icon = { Text("○") }, label = { Text("Family") })
            }
        }
    }
}

@Composable
private fun StatusLines(title: String) {
    Text(title)
    Text("Success: all is well", color = FamilyHubTheme.colors.successText)
    Text("Warning: needs a look", color = FamilyHubTheme.colors.warningText)
    Text("Danger: it failed", color = FamilyHubTheme.colors.dangerText)
}
