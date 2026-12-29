package familyhub.app.ui.shell

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.AlertsModel
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.AuditScope
import familyhub.app.model.CreateFamilyModel
import familyhub.app.model.DeleteModel
import familyhub.app.model.DeployStart
import familyhub.app.model.FamilyModel
import familyhub.app.model.HubConnection
import familyhub.app.model.LeaveModel
import familyhub.app.model.ServicesModel
import familyhub.app.model.TunnelModel
import familyhub.app.ui.BAR_TEXT_SCALE
import familyhub.app.ui.BarTitle
import familyhub.app.ui.CappedText
import familyhub.app.ui.ConfirmBannerHost
import familyhub.app.ui.ConfirmSheet
import familyhub.app.ui.ConnectionBanner
import familyhub.app.ui.Placeholder
import familyhub.app.ui.admin.ALERTS_PAGE_KEY
import familyhub.app.ui.admin.AdminDestination
import familyhub.app.ui.admin.AdminRoot
import familyhub.app.ui.admin.AlertsScreen
import familyhub.app.ui.admin.AllowlistScreen
import familyhub.app.ui.admin.CREATE_FAMILY_PAGE_KEY
import familyhub.app.ui.admin.CreateFamilyScreen
import familyhub.app.ui.admin.DeployScreen
import familyhub.app.ui.admin.FamilySheetScreen
import familyhub.app.ui.admin.KeptSheetScreen
import familyhub.app.ui.admin.ModulePage
import familyhub.app.ui.admin.OwnerRecoveryScreen
import familyhub.app.ui.admin.TELEGRAM_PAGE_KEY
import familyhub.app.ui.admin.TelegramScreen
import familyhub.app.ui.admin.deployPageKey
import familyhub.app.ui.admin.familySheetKey
import familyhub.app.ui.admin.keptSheetKey
import familyhub.app.ui.admin.modulePageKey
import familyhub.app.ui.admin.ownerRecoveryKey
import familyhub.app.ui.blockTouches
import familyhub.app.ui.family.AppearanceScreen
import familyhub.app.ui.family.AuditScreen
import familyhub.app.ui.family.DELETE_PAGE_KEY
import familyhub.app.ui.family.DEVICE_LINK_PAGE_KEY
import familyhub.app.ui.family.DeleteScreen
import familyhub.app.ui.family.DeviceLinkScreen
import familyhub.app.ui.family.FamilyDestination
import familyhub.app.ui.family.FamilyPage
import familyhub.app.ui.family.FamilyRoot
import familyhub.app.ui.family.INVITE_PAGE_KEY
import familyhub.app.ui.family.InviteScreen
import familyhub.app.ui.family.LEAVE_PAGE_KEY
import familyhub.app.ui.family.LeaveScreen
import familyhub.app.ui.family.NOTIFY_PAGE_KEY
import familyhub.app.ui.family.NotifySettingsScreen
import familyhub.app.ui.family.PASSKEYS_PAGE_KEY
import familyhub.app.ui.family.PasskeyScreen
import familyhub.app.ui.family.PasskeysScreen
import familyhub.app.ui.family.PersonScreen
import familyhub.app.ui.family.RecoveryScreen
import familyhub.app.ui.family.SessionsScreen
import familyhub.app.ui.family.recoveryPageKey
import familyhub.app.ui.hubs.HubSettingsScreen
import familyhub.app.ui.onboarding.CameraXQrCamera
import familyhub.app.ui.onboarding.QrCamera
import familyhub.app.ui.services.BundleScreen
import familyhub.app.ui.services.ServiceScreen
import familyhub.app.ui.services.ServicesRoot
import familyhub.app.ui.services.SetupScreen
import familyhub.app.ui.services.assistantsKey
import familyhub.app.ui.services.setupPageKey
import familyhub.app.ui.tabs.ModuleOverPage
import familyhub.app.ui.tabs.ModulePageLink
import familyhub.app.ui.tabs.ModuleScreenPage
import familyhub.app.ui.tabs.ModuleTabRoot
import familyhub.app.ui.tabs.TabIconRes
import familyhub.app.ui.tabs.moduleTabKey
import familyhub.app.ui.tabs.rowPageKey
import familyhub.app.ui.tunnel.TunnelEventsScreen
import familyhub.app.ui.tunnel.TunnelLinks
import familyhub.app.ui.tunnel.TunnelModuleScreen
import familyhub.app.ui.tunnel.TunnelProfileScreen
import familyhub.app.ui.tunnel.TunnelScanScreen
import familyhub.app.ui.tunnel.TunnelScreen
import familyhub.app.ui.warning
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.RecoveryLinkInfo
import familyhub.hubkit.models.RecoveryState
import familyhub.hubkit.models.TunnelScope
import java.text.NumberFormat

/** How dim the content is while the device has no network (`ShellView`'s `.opacity(0.55)`). */
private const val OFFLINE_ALPHA = 0.55f

/** The narrowest window that has the rail: Material's medium width. */
private val RAIL_MIN_WIDTH = 600.dp

/** The key under which the Admin tab's store survives a rotation ([ActiveHub.kept]). */
private const val ADMIN_STORE_KEY = "admin-store"

/** The key under which the Services tab's model survives a rotation. */
private const val SERVICES_MODEL_KEY = "services"

/** A screen in a tab's stack. */
private sealed interface TabRoute {
    data class Root(val tab: AppTab) : TabRoute

    /** S1 «Hub», in the Family tab. */
    data object Hub : TabRoute

    /** F10 «Appearance», in the Family tab. */
    data object Appearance : TabRoute

    /** F2 «Invite to the family», in the Family tab. */
    data object Invite : TabRoute

    /** F3, a person's page, in the Family tab. */
    data class Person(val id: String, val name: String) : TabRoute

    /** F4 over F3: «Restore access» for the person. */
    data class Recovery(val id: String, val name: String) : TabRoute

    /** C2, a service's page, in the Services tab. */
    data class Service(val id: String) : TabRoute

    /** The page of the "all in one" connector, in the Services tab. */
    data object Bundle : TabRoute

    /** C3 over C2: a service's setup page. */
    data class ServiceSetup(val id: String) : TabRoute

    /** A module's own screen, opened from C2's «Open» or a link for a tab that is not in the bar. */
    data class ModuleScreen(val id: String) : TabRoute

    /**
     * The page of a row or of a section over module [id]'s own tab, or over its [ModuleScreen] in Services ([pushed]).
     */
    data class ModuleOver(val id: String, val pushed: Boolean, val link: ModulePageLink) : TabRoute

    /** «Notifications and calls», in the Family tab. */
    data object Notify : TabRoute

    /** F5 «Passkeys», in the Family tab. */
    data object Passkeys : TabRoute

    /** F6 over F5: one passkey. */
    data class Passkey(val id: String) : TabRoute

    /**
     * F7 over F5: «Connect a device». A rotation keeps the page and its link (the model is [ActiveHub.kept]); the death of
     * the process opens a page that makes a new link, asking for the step-up again.
     */
    data object DeviceLink : TabRoute

    /** F8 «Where you're signed in», in the Family tab. */
    data object Sessions : TabRoute

    /** F11 «Family log» / «My activity», in the Family tab. */
    data object Audit : TabRoute

    /** «Delete my account», in the Family tab. */
    data object Leave : TabRoute

    /** F12 «Delete everything», in the Family tab. */
    data object Delete : TabRoute

    /** «Family internet» in the Family tab, «Hub tunnel» in the Admin tab. */
    data class Tunnel(val scope: TunnelScope) : TabRoute

    /** Over it: a module's own settings. */
    data class TunnelModule(val scope: TunnelScope, val id: String) : TabRoute

    /** Over it: the profile, with its removal. */
    data class TunnelProfile(val scope: TunnelScope) : TabRoute

    /** Over it: every event. */
    data class TunnelEvents(val scope: TunnelScope) : TabRoute

    /** Over it: the scanner of «Upload profile». */
    data class TunnelScan(val scope: TunnelScope) : TabRoute

    /** A page of the Family tab that a later task builds: a placeholder under its title. */
    data class Soon(val page: FamilyPage) : TabRoute

    /** A5, in the Admin tab: install a new module, or update [module]. */
    data class Deploy(val module: String? = null) : TabRoute

    /** A2 «Create a family», in the Admin tab. */
    data object CreateFamily : TabRoute

    /** A3, a family's page. */
    data class AdminFamily(val id: String) : TabRoute

    /** «Restore access» for an owner, over A3. */
    data class OwnerRecovery(val id: String, val name: String) : TabRoute

    /** A4, the kept data of a module that is not installed. */
    data class Kept(val id: String) : TabRoute

    /** A11 «Alerts», in the Admin tab. */
    data object AdminAlerts : TabRoute

    /** The Telegram settings over A11. A rotation keeps what was typed ([ActiveHub.kept]). */
    data object AdminTelegram : TabRoute

    /** A12 «Allowed repositories», in the Admin tab. */
    data object AdminAllowlist : TabRoute

    /** A13 «Hub log», in the Admin tab. */
    data object AdminAudit : TabRoute

    /** A6, in the Admin tab: an installed module's page. */
    data class AdminModule(val id: String) : TabRoute
}

/** Each tab's stack, its root first. */
private class TabStacks(private val stacks: MutableMap<AppTab, SnapshotStateList<TabRoute>> = HashMap()) {
    operator fun get(tab: AppTab): SnapshotStateList<TabRoute> =
        stacks.getOrPut(tab) { mutableStateListOf(TabRoute.Root(tab)) }

    companion object {
        /**
         * Kept across a rotation and the death of the process: the screens shown over a tab's root that are more than a
         * placeholder, as `<screen>@<tab key>` (a placeholder page opens again from its row). A person's name may hold
         * any character, so the tab key is read from the last `@`.
         */
        val Saver: Saver<TabStacks, Any> = listSaver(
            save = { all ->
                all.stacks.flatMap { (tab, stack) -> stack.mapNotNull { route -> route.savedKey()?.let { "$it@${tab.key}" } } }
            },
            restore = { entries ->
                TabStacks().apply {
                    entries.forEach { entry ->
                        val tab = AppTab.of(entry.substringAfterLast('@')) ?: return@forEach
                        val parts = entry.substringBeforeLast('@').split('/', limit = 3)
                        when (parts[0]) {
                            "hub" -> this[tab] += TabRoute.Hub
                            "appearance" -> this[tab] += TabRoute.Appearance
                            "invite" -> this[tab] += TabRoute.Invite
                            "notify" -> this[tab] += TabRoute.Notify
                            "sessions" -> this[tab] += TabRoute.Sessions
                            "audit" -> this[tab] += TabRoute.Audit
                            "leave" -> this[tab] += TabRoute.Leave
                            "delete" -> this[tab] += TabRoute.Delete
                            "deploy" -> this[tab] += TabRoute.Deploy(parts.drop(1).joinToString("/").ifEmpty { null })
                            "module" -> if (parts.size >= 2) this[tab] += TabRoute.AdminModule(parts.drop(1).joinToString("/"))
                            "admin-alerts" -> this[tab] += TabRoute.AdminAlerts
                            "admin-telegram" -> this[tab] += TabRoute.AdminTelegram
                            "admin-allowlist" -> this[tab] += TabRoute.AdminAllowlist
                            "admin-audit" -> this[tab] += TabRoute.AdminAudit
                            "tunnel" -> tunnel(parts)?.let { this[tab] += TabRoute.Tunnel(it) }
                            "tunnel-module" -> if (parts.size == 3) tunnel(parts)?.let { this[tab] += TabRoute.TunnelModule(it, parts[2]) }
                            "tunnel-profile" -> tunnel(parts)?.let { this[tab] += TabRoute.TunnelProfile(it) }
                            "tunnel-events" -> tunnel(parts)?.let { this[tab] += TabRoute.TunnelEvents(it) }
                            "tunnel-scan" -> tunnel(parts)?.let { this[tab] += TabRoute.TunnelScan(it) }
                            "person" -> if (parts.size == 3) this[tab] += TabRoute.Person(parts[1], parts[2])
                            "recovery" -> if (parts.size == 3) this[tab] += TabRoute.Recovery(parts[1], parts[2])
                            "service" -> if (parts.size >= 2) this[tab] += TabRoute.Service(parts.drop(1).joinToString("/"))
                            "bundle" -> this[tab] += TabRoute.Bundle
                            "setup" -> if (parts.size >= 2) this[tab] += TabRoute.ServiceSetup(parts.drop(1).joinToString("/"))
                            "passkeys" -> this[tab] += TabRoute.Passkeys
                            "device-link" -> this[tab] += TabRoute.DeviceLink
                            "passkey" -> if (parts.size >= 2) this[tab] += TabRoute.Passkey(parts[1])
                            "create-family" -> this[tab] += TabRoute.CreateFamily
                            "family" -> if (parts.size >= 2) this[tab] += TabRoute.AdminFamily(parts.drop(1).joinToString("/"))
                            "owner-recovery" -> if (parts.size == 3) this[tab] += TabRoute.OwnerRecovery(parts[1], parts[2])
                            "kept" -> if (parts.size >= 2) this[tab] += TabRoute.Kept(parts.drop(1).joinToString("/"))
                            "module-screen" -> if (parts.size >= 2) this[tab] += TabRoute.ModuleScreen(parts.drop(1).joinToString("/"))
                            // The contract's ids of modules, sections and rows hold no «/» and no «@».
                            "module-section" -> if (parts.size == 3) {
                                this[tab] += TabRoute.ModuleOver(parts[1], tab !is AppTab.Module, ModulePageLink.Section(parts[2]))
                            }
                            "module-row" -> if (parts.size == 3) {
                                val row = ModulePageLink.Row(parts[2].substringBefore('/'), parts[2].substringAfter('/'))
                                this[tab] += TabRoute.ModuleOver(parts[1], tab !is AppTab.Module, row)
                            }
                        }
                    }
                }
            },
        )

        private fun tunnel(parts: List<String>): TunnelScope? = TunnelScope.entries.firstOrNull { it.wire == parts.getOrNull(1) }

        private fun TabRoute.savedKey(): String? = when (this) {
            TabRoute.Hub -> "hub"
            TabRoute.Appearance -> "appearance"
            TabRoute.Invite -> "invite"
            TabRoute.Notify -> "notify"
            TabRoute.Sessions -> "sessions"
            TabRoute.Audit -> "audit"
            TabRoute.Leave -> "leave"
            TabRoute.Delete -> "delete"
            is TabRoute.Deploy -> module?.let { "deploy/$it" } ?: "deploy"
            is TabRoute.AdminModule -> "module/$id"
            TabRoute.AdminAlerts -> "admin-alerts"
            TabRoute.AdminTelegram -> "admin-telegram"
            TabRoute.AdminAllowlist -> "admin-allowlist"
            TabRoute.AdminAudit -> "admin-audit"
            is TabRoute.Tunnel -> "tunnel/${scope.wire}"
            is TabRoute.TunnelModule -> "tunnel-module/${scope.wire}/$id"
            is TabRoute.TunnelProfile -> "tunnel-profile/${scope.wire}"
            is TabRoute.TunnelEvents -> "tunnel-events/${scope.wire}"
            is TabRoute.TunnelScan -> "tunnel-scan/${scope.wire}"
            is TabRoute.Person -> "person/$id/$name"
            is TabRoute.Recovery -> "recovery/$id/$name"
            is TabRoute.Service -> "service/$id"
            TabRoute.Bundle -> "bundle"
            is TabRoute.ModuleScreen -> "module-screen/$id"
            is TabRoute.ModuleOver -> when (link) {
                is ModulePageLink.Section -> "module-section/$id/${link.section}"
                is ModulePageLink.Row -> "module-row/$id/${link.section}/${link.row}"
            }
            is TabRoute.ServiceSetup -> "setup/$id"
            TabRoute.Passkeys -> "passkeys"
            is TabRoute.Passkey -> "passkey/$id"
            TabRoute.DeviceLink -> "device-link"
            TabRoute.CreateFamily -> "create-family"
            is TabRoute.AdminFamily -> "family/$id"
            is TabRoute.OwnerRecovery -> "owner-recovery/$id/$name"
            is TabRoute.Kept -> "kept/$id"
            else -> null
        }
    }
}

/** A tab of the bar. */
private data class ShellTab(val tab: AppTab, val label: String, @DrawableRes val icon: Int, val badge: Int = 0)

/**
 * The tabs' bar. Its words stop growing at [BAR_TEXT_SCALE], so five tabs stay readable side by side; TalkBack reads the
 * whole label.
 */
@Composable
private fun TabBar(tabs: List<ShellTab>, selected: AppTab, select: (AppTab) -> Unit, modifier: Modifier) {
    CappedText {
        NavigationBar(modifier) {
            tabs.forEach { item ->
                NavigationBarItem(
                    selected = item.tab == selected,
                    onClick = { select(item.tab) },
                    icon = { TabIcon(item) },
                    label = { TabLabel(item.label) },
                )
            }
        }
    }
}

/** The same tabs down the start edge of a wide window; they scroll where the window is too low for all of them. */
@Composable
private fun TabRail(tabs: List<ShellTab>, selected: AppTab, select: (AppTab) -> Unit, modifier: Modifier) {
    CappedText {
        NavigationRail(modifier) {
            // The rail's own column centres and spaces its items; this one, which adds the scrolling, does the same.
            Column(
                Modifier.verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                tabs.forEach { item ->
                    NavigationRailItem(
                        selected = item.tab == selected,
                        onClick = { select(item.tab) },
                        icon = { TabIcon(item) },
                        label = { TabLabel(item.label) },
                    )
                }
            }
        }
    }
}

/**
 * A tab's word on one line: a long one («Нагадування» among five tabs) gets smaller instead of breaking inside the word,
 * down to [TAB_LABEL_MIN]; what does not fit even then ends with an ellipsis.
 */
@Composable
private fun TabLabel(text: String) {
    val style = LocalTextStyle.current
    // At a text scale under 1 the style's own size can be the smaller one.
    val min = minOf(with(LocalDensity.current) { TAB_LABEL_MIN.toSp() }.value, style.fontSize.value).sp
    Text(
        text,
        // The style's spacing is a fixed size; as a share of the letters it shrinks with them.
        letterSpacing = (style.letterSpacing.value / style.fontSize.value).em,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = min, maxFontSize = style.fontSize, stepSize = 0.25.sp),
    )
}

/** The smallest letters of a tab's label, whatever the text scale. */
private val TAB_LABEL_MIN = 10.dp

@Composable
private fun TabIcon(item: ShellTab) {
    BadgedBox(badge = { if (item.badge > 0) Badge { Text(count(item.badge)) } }) {
        Icon(painterResource(item.icon), contentDescription = null)
    }
}

/**
 * The tabs (`fh:ios/FamilyHub/UI/Shell/ShellView.swift`): one per pinned module, then Services · Family · Admin
 * (the superadmin only), each with its own stack, and their badges.
 *
 * @param camera reads the QR code of a tunnel's profile and of a receiver to pair with.
 */
@Composable
fun Shell(model: AppModel, hub: ActiveHub, camera: QrCamera = CameraXQrCamera) {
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
        hub.moduleTabs.orEmpty().forEach { add(ShellTab(AppTab.Module(it.id), it.label, TabIconRes.orNeutral(it.icon))) }
        add(ShellTab(AppTab.Services, stringResource(R.string.tab_connect), R.drawable.ic_tab_services, hub.badges.services))
        add(ShellTab(AppTab.Family, stringResource(R.string.tab_account), R.drawable.ic_tab_family))
        if (hub.isSuperadmin) {
            add(ShellTab(AppTab.Admin, stringResource(R.string.tab_admin), R.drawable.ic_tab_admin, hub.badges.admin))
        }
    }
    // Each tab keeps its own stack and its screens' saved state while another tab shows.
    val stacks = rememberSaveable(hub, saver = TabStacks.Saver) { TabStacks() }
    // F1's model outlives its screens (the pages over it, the other tabs), as a `@State` of the tab's stack does on iOS.
    val family = remember(hub) { FamilyModel(hub) }
    // The same for A1: its lists outlive the pages over it. Only the superadmin has the tab. Kept by the hub, so that a
    // page's model that survives a rotation (A5) and the screens made again read and write one store.
    val admin = remember(hub) { hub.kept(ADMIN_STORE_KEY) { AdminStore(hub) } }
    // The modules and the alerts are read again every minute while the Admin tab is on the front (A1, IA §1.3).
    val adminOnFront = hub.isSuperadmin && model.tab == AppTab.Admin
    LaunchedEffect(admin, adminOnFront, lifecycle) {
        if (adminOnFront) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { admin.poll() }
    }
    // C1 and C2 share one model, so the page opens on what the list read (`ServicesModel` is a `@State` of the tab on iOS).
    // Kept by the hub: a rotation must not drop a switch that waits for the hub, nor the cards that were read.
    val services = remember(hub) { hub.kept(SERVICES_MODEL_KEY) { ServicesModel(hub) } }
    val saved = rememberSaveableStateHolder()
    val selected = model.tab
    val stack = stacks[selected]
    // A module whose tab is not in the bar (`AppModel.openModule`): its screen, or its page, over the Services list.
    val opensScreen = model.opensScreen
    LaunchedEffect(opensScreen) {
        if (opensScreen != null) {
            stacks[AppTab.Services].let { it.drop(hub, 1); push(it, TabRoute.ModuleScreen(opensScreen)) }
            model.consumeOpensScreen(opensScreen)
        }
    }
    val opensService = model.opensService
    LaunchedEffect(opensService) {
        if (opensService != null) {
            stacks[AppTab.Services].let { it.drop(hub, 1); push(it, TabRoute.Service(opensService)) }
            model.consumeOpensService(opensService)
        }
    }
    // Android: back on another tab's root goes to the leftmost tab first (Material's bottom navigation), then leaves the
    // app; iOS has no back there. Inside a tab NavDisplay pops; an onboarding over the tabs takes back itself.
    BackHandler(enabled = model.overlay == null && model.live == null && stack.size == 1 && selected != model.leftmostTab) {
        model.tab = model.leftmostTab
    }
    // A window as wide as a tablet or an unfolded phone has the tabs in a rail at the start (Material's medium width).
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= RAIL_MIN_WIDTH
    val dimmed = Modifier.alpha(contentAlpha).then(if (deviceOffline) Modifier.blockTouches() else Modifier)
    val select = { tab: AppTab ->
        if (tab == selected) {
            // Tapping the current tab pops to its root (IA §1.2).
            popToRoot(hub, admin, stacks[tab])
        } else {
            model.tab = tab
        }
    }
    val haptic = LocalHapticFeedback.current
    var lastProblem by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(problem) {
        if (problem != null && lastProblem == null) haptic.warning()
        lastProblem = problem?.name
    }
    // The rail stays in place in the tree whether it shows or not, so the screens keep their state across widths.
    Row(Modifier.fillMaxSize()) {
        if (wide) TabRail(tabs, selected, select, dimmed)
        Scaffold(
            modifier = Modifier
                .weight(1f)
                .then(if (wide) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)) else Modifier),
            // A confirmation waits for the person: a tap opens its sheet. Not while the device has no network, as nothing
            // else here takes a touch then.
            topBar = { ConfirmBannerHost(hub.confirms.items, open = if (deviceOffline) null else hub.confirms::open) },
            bottomBar = {
                Column {
                    problem?.let {
                        val insets = if (wide) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier
                        CappedText { ConnectionBanner(it, connection.isRetrying, retry = connection::retryNow, modifier = insets) }
                    }
                    if (!wide) TabBar(tabs, selected, select, dimmed)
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
                    // Under a live screen «Back» is the screen's, whichever handler is asked first.
                    onBack = { if (model.live == null) pop(hub, stack) else model.backFromLive() },
                    entryProvider = { route ->
                        NavEntry(route) {
                            when (route) {
                                is TabRoute.Root -> TabRoot(
                                    route.tab, hub, family, admin, services,
                                    open = { push(stack, it.toRoute()) },
                                    openAdmin = { push(stack, it.toRoute()) },
                                    goHome = { model.tab = AppTab.Services },
                                    openService = { push(stack, TabRoute.Service(it)) },
                                    openBundle = { push(stack, TabRoute.Bundle) },
                                    openModulePage = { id, link -> push(stack, TabRoute.ModuleOver(id, pushed = false, link)) },
                                    install = {
                                        // The Admin tab lands on its install screen (`opensInstall` of the iOS `AppModel`).
                                        val admins = stacks[AppTab.Admin]
                                        popToRoot(hub, admin, admins)
                                        if (admins.size == 1) push(admins, TabRoute.Deploy())
                                        model.tab = AppTab.Admin
                                    },
                                )
                                is TabRoute.Service -> ServiceScreen(
                                    hub, services, route.id,
                                    openScreen = { push(stack, TabRoute.ModuleScreen(it)) },
                                    home = { stack.drop(hub, 1) },
                                    back = { pop(hub, stack) },
                                    openSetup = { push(stack, TabRoute.ServiceSetup(it)) },
                                )
                                TabRoute.Bundle -> BundleScreen(hub, services, back = { pop(hub, stack) })
                                is TabRoute.ServiceSetup -> SetupScreen(hub, services, route.id, back = { popIfTop(hub, stack, route) })
                                is TabRoute.ModuleScreen -> ModuleScreenPage(
                                    hub, route.id,
                                    open = { push(stack, TabRoute.ModuleOver(route.id, pushed = true, it)) },
                                    back = { popIfTop(hub, stack, route) },
                                )
                                is TabRoute.ModuleOver -> ModuleOverPage(
                                    hub, route.id, route.pushed, route.link,
                                    open = { push(stack, route.copy(link = it)) },
                                    back = { popIfTop(hub, stack, route) },
                                )
                                TabRoute.Hub -> HubSettingsScreen(model, hub, back = { pop(hub, stack) })
                                TabRoute.Appearance -> AppearanceScreen(back = { pop(hub, stack) })
                                TabRoute.Invite -> InviteScreen(hub, family, close = { pop(hub, stack) })
                                TabRoute.Notify -> NotifySettingsScreen(hub, back = { pop(hub, stack) })
                                is TabRoute.Person -> PersonScreen(
                                    family, route.id, route.name,
                                    openRecovery = { push(stack, TabRoute.Recovery(route.id, route.name)) },
                                    close = { pop(hub, stack) },
                                )
                                is TabRoute.Recovery -> RecoveryScreen(
                                    hub, family, route.id, route.name,
                                    live = family.account?.members?.firstOrNull { it.id == route.id }?.liveRecovery(),
                                    // F4 and F3 close together; the people are read again by whoever opened them.
                                    finish = { pop(hub, stack, 2) },
                                    back = { pop(hub, stack) },
                                )
                                TabRoute.Passkeys -> PasskeysScreen(
                                    hub, family,
                                    openPasskey = { push(stack, TabRoute.Passkey(it.id)) },
                                    openDeviceLink = { push(stack, TabRoute.DeviceLink) },
                                    back = { popIfTop(hub, stack, route) },
                                )
                                is TabRoute.Passkey -> PasskeyScreen(hub, family, route.id, back = { popIfTop(hub, stack, route) })
                                TabRoute.DeviceLink -> DeviceLinkScreen(hub, back = { popIfTop(hub, stack, route) })

                                TabRoute.Sessions -> SessionsScreen(hub, onChange = family::invalidate, back = { pop(hub, stack) })
                                TabRoute.Audit -> AuditScreen(hub, AuditScope.Family, back = { pop(hub, stack) })
                                // Both end in F13: the app forgets this hub and shows the farewell over everything.
                                TabRoute.Leave -> LeaveScreen(
                                    hub, family,
                                    onLeft = { model.personLeft(hub) },
                                    // F12 in this page's place: back leads to the root, not to the explanation.
                                    deleteEverything = {
                                        pop(hub, stack)
                                        stack += TabRoute.Delete
                                    },
                                    back = { popIfTop(hub, stack, route) },
                                )
                                TabRoute.Delete -> DeleteScreen(
                                    hub, family,
                                    onDeleted = { people -> model.accountDeleted(hub, people) },
                                    back = { popIfTop(hub, stack, route) },
                                )
                                is TabRoute.Soon -> SoonScreen(route.page, back = { pop(hub, stack) })
                                is TabRoute.Deploy -> DeployScreen(
                                    hub, admin, DeployStart(module = route.module),
                                    // «Open the module» takes the page's place: Back then leads to A1.
                                    openModule = {
                                        popIfTop(hub, stack, route)
                                        push(stack, TabRoute.AdminModule(it))
                                    },
                                    close = { stack.drop(hub, 1) },
                                    back = { popIfTop(hub, stack, route) },
                                )
                                TabRoute.CreateFamily -> CreateFamilyScreen(hub, admin, close = { popIfTop(hub, stack, route) })
                                is TabRoute.AdminFamily -> FamilySheetScreen(
                                    hub, admin, route.id,
                                    openRecovery = { push(stack, TabRoute.OwnerRecovery(it.id, it.name)) },
                                    close = { popIfTop(hub, stack, route) },
                                )
                                is TabRoute.OwnerRecovery -> OwnerRecoveryScreen(
                                    hub, admin, route.id, route.name, close = { popIfTop(hub, stack, route) },
                                )
                                is TabRoute.Kept -> KeptSheetScreen(
                                    hub, admin, route.id,
                                    install = {
                                        popIfTop(hub, stack, route)
                                        push(stack, TabRoute.Deploy(route.id))
                                    },
                                    close = { popIfTop(hub, stack, route) },
                                )
                                TabRoute.AdminAlerts -> AlertsScreen(
                                    hub, admin,
                                    openTelegram = { push(stack, TabRoute.AdminTelegram) },
                                    openModule = { push(stack, AdminDestination.Module(it).toRoute()) },
                                    back = { popIfTop(hub, stack, route) },
                                )
                                TabRoute.AdminTelegram -> TelegramScreen(
                                    hub, admin,
                                    saved = {
                                        hub.kept(ALERTS_PAGE_KEY) { AlertsModel(hub) }.telegramSaved()
                                        popIfTop(hub, stack, route)
                                    },
                                    back = { popIfTop(hub, stack, route) },
                                )
                                TabRoute.AdminAllowlist -> AllowlistScreen(hub, admin, back = { popIfTop(hub, stack, route) })
                                TabRoute.AdminAudit -> AuditScreen(hub, AuditScope.Hub, back = { popIfTop(hub, stack, route) })
                                is TabRoute.Tunnel -> TunnelScreen(
                                    hub, route.scope, camera,
                                    TunnelLinks(
                                        openModule = { push(stack, TabRoute.TunnelModule(route.scope, it)) },
                                        openProfile = { push(stack, TabRoute.TunnelProfile(route.scope)) },
                                        openEvents = { push(stack, TabRoute.TunnelEvents(route.scope)) },
                                        openScan = { push(stack, TabRoute.TunnelScan(route.scope)) },
                                        back = { popIfTop(hub, stack, route) },
                                    ),
                                )
                                is TabRoute.TunnelModule ->
                                    TunnelModuleScreen(hub, route.scope, route.id, back = { popIfTop(hub, stack, route) })
                                is TabRoute.TunnelProfile -> TunnelProfileScreen(
                                    hub, route.scope, camera,
                                    // In the page's place: what the hub says of the new profile is on the tunnel's page.
                                    openScan = {
                                        popIfTop(hub, stack, route)
                                        push(stack, TabRoute.TunnelScan(route.scope))
                                    },
                                    close = { popIfTop(hub, stack, route) },
                                )
                                is TabRoute.TunnelEvents -> TunnelEventsScreen(hub, route.scope, back = { popIfTop(hub, stack, route) })
                                is TabRoute.TunnelScan -> TunnelScanScreen(hub, route.scope, camera, close = { popIfTop(hub, stack, route) })
                                is TabRoute.AdminModule -> ModulePage(
                                    hub, admin, route.id,
                                    update = { push(stack, TabRoute.Deploy(route.id)) },
                                    home = { stack.drop(hub, 1) },
                                    back = { popIfTop(hub, stack, route) },
                                )
                            }
                        }
                    },
                )
            }
        }
    }
    hub.confirms.sheet?.let {
        ConfirmSheet(it, launch = { block -> hub.launch(block) }, close = hub.confirms::closeSheet, camera = camera)
    }
}

/**
 * Back to the tab's root, unless the page on top is locked, as the iOS sheet covers the tab bar: the new family's one-time
 * link (A2) must not go with a tap on the tab, nor «Delete my account» and «Delete everything» while the hub works on it.
 */
private fun popToRoot(hub: ActiveHub, admin: AdminStore, stack: SnapshotStateList<TabRoute>) {
    val locked = when (stack.lastOrNull()) {
        TabRoute.CreateFamily -> hub.kept(CREATE_FAMILY_PAGE_KEY) { CreateFamilyModel(hub, admin) }.locked
        TabRoute.Leave -> (hub.keptOrNull(LEAVE_PAGE_KEY) as? LeaveModel)?.busy == true
        TabRoute.Delete -> (hub.keptOrNull(DELETE_PAGE_KEY) as? DeleteModel)?.busy == true
        else -> false
    }
    if (!locked) stack.drop(hub, 1)
}

/** A second tap during the transition must not stack the same screen twice. */
private fun push(stack: SnapshotStateList<TabRoute>, route: TabRoute) {
    if (stack.last() != route) stack += route
}

/** Leaves the top [count] screens (never the root): a one-time link they held is forgotten. */
private fun pop(hub: ActiveHub, stack: SnapshotStateList<TabRoute>, count: Int = 1) {
    stack.drop(hub, (stack.size - count).coerceAtLeast(1))
}

/**
 * Leaves [route] when it is still the top: a page that closes itself when something answers (a key removed, a step-up
 * cancelled) may do so while it is leaving already, and must not take the page under it along.
 */
private fun popIfTop(hub: ActiveHub, stack: SnapshotStateList<TabRoute>, route: TabRoute) {
    if (stack.lastOrNull() == route) pop(hub, stack)
}

/** Removes the screens from index [from] up, and what they kept for a rotation. */
private fun SnapshotStateList<TabRoute>.drop(hub: ActiveHub, from: Int) {
    if (size <= from) return
    subList(from, size).toList().forEach { route ->
        when (route) {
            TabRoute.Invite -> hub.forget(INVITE_PAGE_KEY)
            TabRoute.Notify -> hub.forget(NOTIFY_PAGE_KEY)
            is TabRoute.Recovery -> hub.forget(recoveryPageKey(route.id))
            TabRoute.Passkeys -> hub.forget(PASSKEYS_PAGE_KEY)
            TabRoute.DeviceLink -> hub.forget(DEVICE_LINK_PAGE_KEY)
            TabRoute.Leave -> hub.forget(LEAVE_PAGE_KEY)
            TabRoute.Delete -> hub.forget(DELETE_PAGE_KEY)
            is TabRoute.Deploy -> hub.forget(deployPageKey(route.module))
            is TabRoute.AdminModule -> hub.forget(modulePageKey(route.id))
            is TabRoute.ModuleScreen -> hub.forget(moduleTabKey(route.id, pushed = true))
            is TabRoute.ModuleOver -> (route.link as? ModulePageLink.Row)?.let { hub.forget(rowPageKey(route.id, route.pushed, it)) }
            is TabRoute.Service -> hub.forget(assistantsKey(route.id))
            TabRoute.Bundle -> hub.forget(assistantsKey(BundleCard.RESOURCE_ID))
            is TabRoute.ServiceSetup -> hub.forget(setupPageKey(route.id))
            TabRoute.CreateFamily -> hub.forget(CREATE_FAMILY_PAGE_KEY)
            is TabRoute.AdminFamily -> hub.forget(familySheetKey(route.id))
            is TabRoute.OwnerRecovery -> hub.forget(ownerRecoveryKey(route.id))
            is TabRoute.Kept -> hub.forget(keptSheetKey(route.id))
            TabRoute.AdminAlerts -> hub.forget(ALERTS_PAGE_KEY)
            TabRoute.AdminTelegram -> hub.forget(TELEGRAM_PAGE_KEY)
            // Its model stays for the entry row; what it said of the last upload goes.
            is TabRoute.Tunnel -> TunnelModel.of(hub, route.scope).left()
            else -> Unit
        }
    }
    removeRange(from, size)
}

private fun FamilyDestination.toRoute(): TabRoute = when (this) {
    FamilyDestination.Hub -> TabRoute.Hub
    FamilyDestination.Appearance -> TabRoute.Appearance
    FamilyDestination.Invite -> TabRoute.Invite
    FamilyDestination.Sessions -> TabRoute.Sessions
    FamilyDestination.Audit -> TabRoute.Audit
    FamilyDestination.Leave -> TabRoute.Leave
    FamilyDestination.Delete -> TabRoute.Delete
    FamilyDestination.Tunnel -> TabRoute.Tunnel(TunnelScope.Family)
    is FamilyDestination.Person -> TabRoute.Person(id, name)
    is FamilyDestination.Page -> when (page) {
        FamilyPage.Notify -> TabRoute.Notify
        FamilyPage.Passkeys -> TabRoute.Passkeys
    }
}

private fun AdminDestination.toRoute(): TabRoute = when (this) {
    AdminDestination.CreateFamily -> TabRoute.CreateFamily
    is AdminDestination.Family -> TabRoute.AdminFamily(id)
    is AdminDestination.Kept -> TabRoute.Kept(id)
    AdminDestination.Install -> TabRoute.Deploy()
    AdminDestination.Alerts -> TabRoute.AdminAlerts
    AdminDestination.Allowlist -> TabRoute.AdminAllowlist
    AdminDestination.Audit -> TabRoute.AdminAudit
    AdminDestination.Tunnel -> TabRoute.Tunnel(TunnelScope.Hub)
    is AdminDestination.Module -> TabRoute.AdminModule(id)
}

/** The live recovery link of a person the viewer may recover. */
private fun Member.liveRecovery(): RecoveryLinkInfo? = (recovery as? RecoveryState.Allowed)?.link

/** A tab's root. Family's is F1, Services' is C1, Admin's A1; the others are placeholders until their screens are built. */
@Composable
private fun TabRoot(
    tab: AppTab,
    hub: ActiveHub,
    family: FamilyModel,
    admin: AdminStore,
    services: ServicesModel,
    open: (FamilyDestination) -> Unit,
    openAdmin: (AdminDestination) -> Unit,
    goHome: () -> Unit,
    openService: (String) -> Unit,
    openBundle: () -> Unit,
    openModulePage: (String, ModulePageLink) -> Unit,
    install: () -> Unit,
) {
    when (tab) {
        AppTab.Family -> FamilyRoot(hub, family, open)
        AppTab.Admin -> AdminRoot(hub, admin, goHome, openAdmin)
        AppTab.Services -> ServicesRoot(hub, services, openService, openBundle, install)
        is AppTab.Module -> ModuleTabRoot(hub, tab.id, open = { openModulePage(tab.id, it) })
    }
}

/** A badge's count in the app's language. */
@Composable
private fun count(value: Int): String =
    NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(value)

/** A page of the Family tab that a later task builds, under its own title. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoonScreen(page: FamilyPage, back: () -> Unit) {
    val title = when (page) {
        FamilyPage.Notify -> stringResource(R.string.push_title)
        FamilyPage.Passkeys -> stringResource(R.string.passkeys_title)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { BarTitle(title) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        Placeholder(text = stringResource(R.string.ios_placeholder_text), modifier = Modifier.padding(padding))
    }
}
