package familyhub.app.ui.admin

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.AlertsModel
import familyhub.app.model.AppModel
import familyhub.app.model.AuditModel
import familyhub.app.model.AuditScope
import familyhub.app.model.CreateFamilyModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.ModuleIconStore
import familyhub.app.model.RecoveryModel
import familyhub.app.ui.family.AuditContent
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.models.PersonRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.util.Random

/** The administrator's pages as the large-type, right-to-left and accessibility tests draw them, on a `FakeHub`. */
internal enum class AdminPage(val scenario: Scenario = Scenario.Default) {
    Root,
    Alerts(Scenario.Trouble),
    Telegram,
    TelegramFilled(Scenario.Trouble),
    Allowlist,
    CreateFamily,
    CreatedFamily,
    Family,
    KeptData,
    OwnerRecovery,
    OwnerRecoveryLink,
    HubLog,
}

/**
 * A page ready to draw. [shown] is a text of its loaded state, what the hub answered where the page reads anything, so a
 * page still on placeholders does not pass.
 */
internal class DrawnPage(val shown: String, val content: @Composable () -> Unit)

private const val FAMILY_ID = "acc_kowalscy"
private const val OWNER_ID = "per_marek"
private const val OWNER_NAME = "Marek"

private const val SEED = 1L
private val CLOCK = Instant.parse("2026-12-12T12:00:00Z")

/** For a link that must still be live, with its date written under it: the same words on every run. */
private val FAR_AHEAD = Instant.parse("2126-12-12T12:00:00Z")

internal fun drawnPage(page: AdminPage, scope: CoroutineScope): DrawnPage {
    val context: Context = ApplicationProvider.getApplicationContext()
    // The fake hub's clock. The pages of a link count what is left of it from the real time, so theirs is the real time or
    // far ahead of it; the other pages keep [CLOCK], whose dates are the same on every run.
    var time = when (page) {
        AdminPage.CreatedFamily -> FAR_AHEAD
        AdminPage.OwnerRecoveryLink -> Instant.now()
        else -> CLOCK
    }
    val fake = FakeHub(page.scenario, now = { time }, stepUpFresh = true, random = Random(SEED))
    val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
    model.start()
    idle()
    val hub: ActiveHub = model.active!!
    val store = AdminStore(hub)
    // A live recovery link, so the family and the recovery page show their revoke buttons.
    if (page == AdminPage.Family || page == AdminPage.OwnerRecovery) {
        time = Instant.now()
        fake.issueRecoveryLink(OWNER_ID, "per_alice")
        time = CLOCK
    }
    runBlocking {
        store.refreshAll()
        store.refreshTelegram()
        store.refreshAllowlist()
        val icons = ModuleIconStore.of(hub)
        icons.loadList()
        icons.hashes.orEmpty().keys.forEach { icons.loadIcon(it) }
    }
    return when (page) {
        AdminPage.Root -> DrawnPage("Our Family") { AdminScreen(store, goHome = {}, open = {}) }

        AdminPage.Alerts -> {
            val alerts = AlertsModel(hub)
            DrawnPage("acc_kowalscy") {
                AlertsContent(hub, store, alerts, openTelegram = {}, openModule = {}, back = {})
            }
        }

        // The hub has no settings yet: the label is there before the read too, so the read is checked here.
        AdminPage.Telegram -> {
            checkNotNull(store.telegram)
            DrawnPage(context.getString(R.string.telegram_chat)) { TelegramScreen(hub, store, saved = {}, back = {}) }
        }

        AdminPage.TelegramFilled -> DrawnPage("-1001234567890") { TelegramScreen(hub, store, saved = {}, back = {}) }

        AdminPage.Allowlist -> DrawnPage("github.com/example/hello") { AllowlistContent(store, back = {}) }

        AdminPage.CreateFamily -> DrawnPage(context.getString(R.string.admin_family_create_button)) { CreateFamilyScreen(hub, store, close = {}) }

        AdminPage.CreatedFamily -> {
            val create = hub.kept(CREATE_FAMILY_PAGE_KEY) { CreateFamilyModel(hub, store) }
            create.editName("Rivera")
            create.editOwner("Dana")
            create.submit()
            idle()
            checkNotNull(create.created)
            DrawnPage(context.getString(R.string.common_done)) { CreateFamilyScreen(hub, store, close = {}) }
        }

        AdminPage.Family -> DrawnPage(context.getString(R.string.admin_family_delete)) {
            FamilySheetScreen(hub, store, FAMILY_ID, openRecovery = {}, close = {})
        }

        AdminPage.KeptData -> DrawnPage(context.getString(R.string.admin_kept_wipe_button)) {
            KeptSheetScreen(hub, store, "weather", install = {}, close = {})
        }

        AdminPage.OwnerRecovery -> DrawnPage(context.getString(R.string.recovery_replace)) {
            OwnerRecoveryScreen(hub, store, OWNER_ID, OWNER_NAME, close = {})
        }

        AdminPage.OwnerRecoveryLink -> {
            val recovery = hub.kept(ownerRecoveryKey(OWNER_ID)) {
                RecoveryModel(hub, PersonRef(OWNER_ID, OWNER_NAME), RecoveryModel.Route.Hub, null)
            }
            recovery.submitCreate()
            idle()
            check(recovery.phase is RecoveryModel.Phase.Link)
            DrawnPage(context.getString(R.string.common_done)) { OwnerRecoveryScreen(hub, store, OWNER_ID, OWNER_NAME, close = {}) }
        }

        AdminPage.HubLog -> {
            val audit = AuditModel(hub, AuditScope.Hub)
            runBlocking { audit.load() }
            DrawnPage(context.getString(R.string.audit_action_account_create)) { AuditContent(audit, back = {}) }
        }
    }
}

private fun idle() = shadowOf(Looper.getMainLooper()).idle()
