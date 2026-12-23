package familyhub.app.ui.family

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import familyhub.app.R
import familyhub.app.appearance.AppearanceSetting
import familyhub.app.appearance.AppearanceStore
import familyhub.app.ui.BarTitle
import kotlinx.coroutines.launch

/** The saved appearance as state, for the rows that name it; «Match system» until it is read. */
@Composable
fun rememberAppearance(): AppearanceSetting {
    val store = rememberAppearanceStore()
    val state: State<AppearanceSetting> = store.appearance.collectAsState(initial = AppearanceSetting.SYSTEM)
    return state.value
}

@Composable
private fun rememberAppearanceStore(): AppearanceStore {
    val context = LocalContext.current
    return remember(context) { AppearanceStore(context) }
}

/**
 * F10 «Appearance» (`fh:ios/FamilyHub/UI/Family/AppearanceView.swift`, family-hub v1.11.0): a list of radio rows that
 * applies at once and is kept on this phone. «Match system» is the default. The order is iOS's: dark, light, system.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(back: () -> Unit, modifier: Modifier = Modifier) {
    val store = rememberAppearanceStore()
    val scope = rememberCoroutineScope()
    val current = rememberAppearance()
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.appearance_title)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().selectableGroup()) {
            listOf(AppearanceSetting.DARK, AppearanceSetting.LIGHT, AppearanceSetting.SYSTEM).forEach { setting ->
                ListItem(
                    headlineContent = { Text(stringResource(appearanceTitle(setting))) },
                    modifier = Modifier.selectable(
                        selected = setting == current,
                        role = Role.RadioButton,
                        onClick = { scope.launch { store.setAppearance(setting) } },
                    ),
                    leadingContent = { RadioButton(selected = setting == current, onClick = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}
