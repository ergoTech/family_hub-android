package familyhub.app.ui.shell

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.HubConnection
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.ConnectionBanner
import familyhub.app.ui.Placeholder
import familyhub.app.ui.blockTouches
import familyhub.app.ui.hubs.HubSettingsScreen
import familyhub.app.ui.onboarding.HubRow
import java.text.NumberFormat

/** How dim the content is while the device has no network (`ShellView`'s `.opacity(0.55)`). */
private const val OFFLINE_ALPHA = 0.55f

/** A screen in a tab's stack. */
private sealed interface TabRoute {
    data class Root(val tab: AppTab) : TabRoute

    /** S1 «Hub», in the Family tab. */
    data object Hub : TabRoute
}

/** Each tab's stack, its root first. */
private class TabStacks(private val stacks: MutableMap<AppTab, SnapshotStateList<TabRoute>> = HashMap()) {
    operator fun get(tab: AppTab): SnapshotStateList<TabRoute> =
        stacks.getOrPut(tab) { mutableStateListOf(TabRoute.Root(tab)) }

    companion object {
        /** Kept across a rotation and the death of the process: which tabs show a screen over their root. */
        val Saver: Saver<TabStacks, Any> = listSaver(
            save = { all -> all.stacks.filterValues { TabRoute.Hub in it }.keys.map { it.key } },
            restore = { keys -> TabStacks().apply { keys.mapNotNull(AppTab::of).forEach { this[it] += TabRoute.Hub } } },
        )
    }
}

/** A tab of the bar. */
private data class ShellTab(val tab: AppTab, val label: String, @DrawableRes val icon: Int, val badge: Int = 0)

/**
 * The tabs (`fh:ios/FamilyHub/UI/Shell/ShellView.swift`): one per pinned module, then Services · Family · Admin
 * (the superadmin only), each with its own stack, and their badges.
 */
@Composable
fun Shell(model: AppModel, hub: ActiveHub) {
    // While the shell is in front, the hub is read again: now, on every return, and on a timer for the superadmin.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(hub, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> model.shellStarted(hub)
                Lifecycle.Event.ON_STOP -> model.shellStopped()
                else -> Unit
            }
        }
        // Delivers ON_START at once when the screen is already started.
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            model.shellStopped()
        }
    }
    // G2: the device's network, as the banner and the dimming read it. A change tells the hub's connection at once.
    val connection = hub.connection
    val online = model.env.network.isOnline
    LaunchedEffect(connection, online) { connection.networkChanged(online) }
    val problem = connection.problem
    // G2 leaves nothing to touch; G3 leaves the content alone: the next call may work, and the banner offers «Retry».
    val deviceOffline = problem == HubConnection.Problem.DeviceOffline
    val contentAlpha by animateFloatAsState(if (deviceOffline) OFFLINE_ALPHA else 1f, label = "contentAlpha")
    val tabs = buildList {
        hub.moduleTabs.orEmpty().forEach { add(ShellTab(AppTab.Module(it.id), it.label, R.drawable.ic_tab_module)) }
        add(ShellTab(AppTab.Services, stringResource(R.string.tab_connect), R.drawable.ic_tab_services, hub.badges.services))
        add(ShellTab(AppTab.Family, stringResource(R.string.tab_account), R.drawable.ic_tab_family))
        if (hub.isSuperadmin) {
            add(ShellTab(AppTab.Admin, stringResource(R.string.tab_admin), R.drawable.ic_tab_admin, hub.badges.admin))
        }
    }
    // Each tab keeps its own stack and its screens' saved state while another tab shows.
    val stacks = rememberSaveable(hub, saver = TabStacks.Saver) { TabStacks() }
    val saved = rememberSaveableStateHolder()
    val selected = model.tab
    val stack = stacks[selected]
    // Android: back on another tab's root goes to the leftmost tab first (Material's bottom navigation), then leaves the
    // app; iOS has no back there. Inside a tab NavDisplay pops; an onboarding over the tabs takes back itself.
    BackHandler(enabled = model.overlay == null && stack.size == 1 && selected != model.leftmostTab) {
        model.tab = model.leftmostTab
    }
    Scaffold(
        bottomBar = {
            Column {
                problem?.let { ConnectionBanner(it, connection.isRetrying, retry = connection::retryNow) }
                NavigationBar(Modifier.alpha(contentAlpha).then(if (deviceOffline) Modifier.blockTouches() else Modifier)) {
                    tabs.forEach { item ->
                        val isSelected = item.tab == selected
                        NavigationBarItem(
                            selected = isSelected,
                            onClick = {
                                if (isSelected) {
                                    // Tapping the current tab pops to its root (IA §1.2).
                                    stacks[item.tab].let { it.removeRange(1, it.size) }
                                } else {
                                    model.tab = item.tab
                                }
                            },
                            icon = {
                                BadgedBox(badge = { if (item.badge > 0) Badge { Text(count(item.badge)) } }) {
                                    Icon(painterResource(item.icon), contentDescription = null)
                                }
                            },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        saved.SaveableStateProvider(selected.key) {
            NavDisplay(
                backStack = stack,
                modifier = Modifier
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .alpha(contentAlpha)
                    .then(if (deviceOffline) Modifier.blockTouches() else Modifier),
                onBack = { pop(stack) },
                entryProvider = { route ->
                    NavEntry(route) {
                        when (route) {
                            is TabRoute.Root -> TabRoot(route.tab, hub, openHub = { push(stack, TabRoute.Hub) })
                            TabRoute.Hub -> HubSettingsScreen(model, hub, back = { pop(stack) })
                        }
                    }
                },
            )
        }
    }
}

/** A second tap during the transition must not stack the same screen twice. */
private fun push(stack: SnapshotStateList<TabRoute>, route: TabRoute) {
    if (stack.last() != route) stack += route
}

private fun pop(stack: SnapshotStateList<TabRoute>) {
    if (stack.size > 1) stack.removeAt(stack.lastIndex)
}

/** A tab's root. Every one is a placeholder until its screens are built; Family's has the hub's row over it, to S1. */
@Composable
private fun TabRoot(tab: AppTab, hub: ActiveHub, openHub: () -> Unit) {
    if (tab == AppTab.Family) {
        Column {
            HubRow(
                name = hub.document?.name ?: hub.saved.name,
                origin = hub.saved.origin,
                modifier = Modifier
                    .padding(16.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(FamilyHubTheme.colors.surface1)
                    .clickable(onClick = openHub),
            )
            RootPlaceholder(tab, Modifier.weight(1f))
        }
    } else {
        RootPlaceholder(tab)
    }
}

@Composable
private fun RootPlaceholder(tab: AppTab, modifier: Modifier = Modifier) {
    val icon = when (tab) {
        AppTab.Services -> R.drawable.ic_tab_services
        AppTab.Family -> R.drawable.ic_tab_family
        AppTab.Admin -> R.drawable.ic_tab_admin
        is AppTab.Module -> R.drawable.ic_tab_module
    }
    Placeholder(text = stringResource(R.string.ios_placeholder_text), modifier = modifier, icon = icon)
}

/** A badge's count in the app's language. */
@Composable
private fun count(value: Int): String =
    NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(value)
