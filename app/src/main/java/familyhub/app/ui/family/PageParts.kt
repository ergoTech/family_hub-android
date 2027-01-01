package familyhub.app.ui.family

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.ui.BarTitle

/** The widest a page's column grows on a big screen. */
private val PageMaxWidth = 480.dp

/**
 * A page of the Family tab (what a sheet is on iOS): a top bar with «Back», the content scrolling, and the bar with its
 * buttons under it (`.pinnedBottomBar`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageScaffold(
    title: String,
    back: () -> Unit,
    modifier: Modifier = Modifier,
    buttons: (@Composable ColumnScope.() -> Unit)? = null,
    snackbar: SnackbarHostState? = null,
    sidePadding: Dp = 24.dp,
    /** False: a page that only its own button leaves. */
    arrow: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = { if (snackbar != null) SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { BarTitle(title) },
                navigationIcon = {
                    if (arrow) {
                        IconButton(onClick = back) {
                            Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (buttons != null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = PageMaxWidth).fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = buttons,
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = PageMaxWidth).fillMaxWidth().verticalScroll(rememberScrollState()).padding(PaddingValues(horizontal = sidePadding, vertical = 16.dp)),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }
    }
}

/**
 * What «Back» does instead of leaving a page of the tabs, while something covers them (a module's live screen); null: the
 * page's own. After a rotation the pages' handlers may be asked before the one of what covers them.
 */
val LocalBackOverPages = compositionLocalOf<(() -> Unit)?> { null }

/**
 * The pages of the tabs are in front: no module's live screen and no onboarding covers them (they stay composed under
 * those). What a page does only while it is seen, such as re-reading a waiting setup step, waits while this is false.
 */
val LocalPagesInFront = compositionLocalOf { true }

/** [BackHandler] for a page that is not the root: the same as the arrow. */
@Composable
fun PageBack(back: () -> Unit) {
    BackHandler(onBack = LocalBackOverPages.current ?: back)
}

/** [clickable] that does nothing while [blocked]. */
fun Modifier.clickableUnless(blocked: Boolean, onClick: () -> Unit): Modifier =
    clickable(enabled = !blocked, role = Role.Button, onClick = onClick)

/** The words a screen reader says for this element, in place of its own. */
fun Modifier.semanticsLabel(label: String): Modifier = semantics { contentDescription = label }
