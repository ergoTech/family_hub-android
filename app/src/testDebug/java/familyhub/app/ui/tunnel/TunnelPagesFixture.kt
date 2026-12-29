package familyhub.app.ui.tunnel

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.ModuleIconStore
import familyhub.app.model.TunnelModel
import familyhub.app.ui.family.Section
import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakeTunnelSample
import familyhub.hubkit.models.TunnelScope
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf

/** The tunnel's pages as the pictures and the accessibility checks draw them, on a `FakeHub` whose clock stands. */
internal enum class TunnelPageCase(val sample: FakeTunnelSample) {
    Working(FakeTunnelSample.Up),
    Empty(FakeTunnelSample.Empty),
    Refused(FakeTunnelSample.Empty),

    /** One reason, and a note of a line the hub only leaves out. */
    RefusedWithNote(FakeTunnelSample.Empty),
    Connecting(FakeTunnelSample.Connecting),
    DownDirect(FakeTunnelSample.DownDirect),
    Error(FakeTunnelSample.Error),

    /** A replacement the hub refused, over a tunnel that works. */
    RefusedReplacement(FakeTunnelSample.Up),
    Unavailable(FakeTunnelSample.Unavailable),
    Hub(FakeTunnelSample.Hub),
    HubDown(FakeTunnelSample.HubDown),
    Module(FakeTunnelSample.Up),
    Profile(FakeTunnelSample.Up),
    Events(FakeTunnelSample.Up),
    Scanner(FakeTunnelSample.Empty),
    ScannerWithoutCamera(FakeTunnelSample.Empty),

    /** The entry rows of the Family and the Admin tab. */
    Entries(FakeTunnelSample.Up),
}

private val CLOCK = Instant.parse("2026-12-21T11:20:00Z")

/** [shown] is a text of the page's loaded state, so one still on placeholders does not pass. */
internal class DrawnTunnelPage(val shown: String, val content: @Composable () -> Unit)

internal fun drawnTunnelPage(case: TunnelPageCase, scope: CoroutineScope): DrawnTunnelPage {
    val context: Context = ApplicationProvider.getApplicationContext()
    shadowOf(context as Application).grantPermissions(Manifest.permission.CAMERA)
    val fake = FakeHub(now = { CLOCK }, stepUpFresh = true)
    fake.offerTunnel(case.sample)
    if (case == TunnelPageCase.Entries) fake.offerTunnel(FakeTunnelSample.HubDown)
    val app = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
    app.start()
    shadowOf(Looper.getMainLooper()).idle()
    val hub: ActiveHub = app.active!!
    val model = TunnelModel.of(hub, case.sample.scope)
    // The icons come off the UI thread: read them all first, or a tile is a plain one on some runs.
    runBlocking {
        model.load()
        TunnelModel.of(hub, TunnelScope.Hub).load()
        val icons = ModuleIconStore.of(hub)
        icons.loadList()
        icons.hashes.orEmpty().keys.forEach { icons.loadIcon(it) }
    }
    val refused = when (case) {
        TunnelPageCase.Refused, TunnelPageCase.RefusedReplacement -> FakeHub.BAD_TUNNEL_CONF
        TunnelPageCase.RefusedWithNote -> NARROW_TUNNEL_CONF
        else -> null
    }
    if (refused != null) {
        model.upload(refused)
        shadowOf(Looper.getMainLooper()).idle()
        checkNotNull(model.problems)
    }
    val links = TunnelLinks({}, {}, {}, {}, {})
    val camera = FeedCamera()
    fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    fun page(shown: Int) = DrawnTunnelPage(text(shown)) { TunnelContent(hub, model, camera, links, CLOCK) }
    return when (case) {
        TunnelPageCase.Working -> page(R.string.tunnel_up)
        TunnelPageCase.Empty -> page(R.string.tunnel_upload)
        TunnelPageCase.Refused, TunnelPageCase.RefusedWithNote, TunnelPageCase.RefusedReplacement -> page(R.string.tunnel_problems_title)
        TunnelPageCase.Connecting -> page(R.string.tunnel_connecting)
        TunnelPageCase.DownDirect, TunnelPageCase.HubDown -> page(R.string.tunnel_down)
        TunnelPageCase.Error -> page(R.string.tunnel_error_title)
        TunnelPageCase.Unavailable -> page(R.string.tunnel_unavailable_title)
        TunnelPageCase.Hub -> page(R.string.tunnel_broken_header)
        TunnelPageCase.Module -> DrawnTunnelPage(text(R.string.tunnel_lan)) { TunnelModuleScreen(hub, TunnelScope.Family, "browser", back = {}) }
        TunnelPageCase.Profile -> DrawnTunnelPage(text(R.string.tunnel_remove)) {
            TunnelProfileContent(hub, model, camera, openScan = {}, close = {}, now = CLOCK)
        }
        TunnelPageCase.Events -> DrawnTunnelPage(text(R.string.tunnel_event_profile)) { TunnelEventsContent(hub, model, back = {}, now = CLOCK) }
        TunnelPageCase.Scanner -> DrawnTunnelPage(text(R.string.tunnel_scan_hint)) { TunnelScanScreen(hub, TunnelScope.Family, camera, close = {}) }
        TunnelPageCase.ScannerWithoutCamera -> DrawnTunnelPage(text(R.string.ios_scan_camera_denied_title)) {
            TunnelScanScreen(hub, TunnelScope.Family, FeedCamera(available = false), close = {})
        }
        TunnelPageCase.Entries -> DrawnTunnelPage(text(R.string.tunnel_family_title)) {
            Column {
                Section { TunnelEntryRow(model, open = {}) }
                Section { TunnelEntryRow(TunnelModel.of(hub, TunnelScope.Hub), open = {}) }
            }
        }
    }
}
