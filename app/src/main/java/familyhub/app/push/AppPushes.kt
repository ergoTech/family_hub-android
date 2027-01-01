package familyhub.app.push

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.LocaleManagerCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import familyhub.app.BuildConfig
import familyhub.app.R
import familyhub.app.calls.CallCoordinator
import familyhub.app.calls.CallService
import familyhub.app.calls.CallWords
import familyhub.app.calls.SystemSpeaker
import familyhub.app.calls.TelecomCalls
import familyhub.app.model.LiveHubAccess
import familyhub.app.model.PhoneDevice
import familyhub.app.model.PushTaps
import familyhub.hubkit.android.AndroidClient
import familyhub.hubkit.android.DeviceKeySupport
import familyhub.hubkit.android.KeystorePushEntryStore
import familyhub.hubkit.android.KeystoreSessionStore
import familyhub.hubkit.android.OwnerPrompt
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.SessionStore
import familyhub.hubkit.confirm.FileReceiverPinStore
import familyhub.hubkit.confirm.FormLabels
import familyhub.hubkit.confirm.FormMasks
import familyhub.hubkit.confirm.FormPins
import familyhub.hubkit.confirm.KeptReceiverCodes
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.push.FilePushSeenStore
import familyhub.hubkit.push.PublicNotifyClient
import familyhub.hubkit.push.PushOpener
import familyhub.hubkit.push.PushSeenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * The parts of the pushes there is one of per process: the system may start the process for a push or a new token
 * ([PushService]) with no screen of the app, and the screens that open later must share the same loops.
 */
object AppPushes {
    @Volatile
    private var host = WeakReference<FragmentActivity>(null)

    /** The activity in front, for the owner's prompt; held weakly. */
    var promptHost: FragmentActivity?
        get() = host.get()
        set(value) {
            host = WeakReference(value)
        }

    /** The owner's prompt over [promptHost]. */
    val prompt = OwnerPrompt { promptHost }

    private var phone: PhoneDevice? = null

    /** This phone as a device of the hubs. */
    @Synchronized
    fun phone(context: Context): PhoneDevice = phone ?: make(context.applicationContext).also { phone = it }

    /** The pushes of the app, opened and handed to the one place that shows them. */
    fun inbox(context: Context): PushInbox {
        val app = context.applicationContext
        return PushInbox(
            opener(app),
            PushNotifications(app, seen(app, SHOWN)),
            // Holds Firebase's service, and with it the phone awake, until the call is on the screen.
            calls = { push, instead -> runBlocking { calls(app).coordinator.pushReceived(push, instead) } },
        )
    }

    /** The hubs' calls: what a push and the buttons do, and the call on the screen. */
    class Calls(val coordinator: CallCoordinator, val system: TelecomCalls)

    private var calls: Calls? = null

    @Synchronized
    fun calls(context: Context): Calls = calls ?: makeCalls(context.applicationContext).also { calls = it }

    /** For tests on a device: calls of a fake hub in place of the app's own. */
    @Synchronized
    @VisibleForTesting
    internal fun useCalls(made: Calls?) {
        calls = made
    }

    private fun makeCalls(context: Context): Calls {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val system = TelecomCalls(context, scope) { CallService.raise(context) }
        val coordinator = CallCoordinator(
            system = system,
            api = publicApi(context),
            speaker = SystemSpeaker(context) { Locale.forLanguageTag(language(context)) },
            words = {
                val words = ContextCompat.getContextForLanguage(context)
                CallWords(
                    generic = words.getString(R.string.app_name),
                    testHandle = words.getString(R.string.push_test_call),
                    testSpeech = words.getString(R.string.push_test_call_speech),
                )
            },
            seen = seen(context, RANG),
            scope = scope,
        )
        system.coordinator = coordinator
        return Calls(coordinator, system)
    }

    private fun publicApi(context: Context) =
        PublicNotifyClient(AndroidClient.identity(BuildConfig.VERSION_NAME), isOnline = AndroidClient.isOnline(context))

    /** What a tapped notification is checked with: the push opened again, and the list of the taps acted on. */
    fun taps(context: Context): PushTaps {
        val app = context.applicationContext
        return PushTaps(opener(app), seen(app, TAPPED))
    }

    private fun opener(app: Context) = PushOpener(KeystorePushEntryStore.of(app), app.packageName)

    /** One store per file in a process: two on the same file would not share a lock. */
    private val lists = HashMap<File, PushSeenStore>()

    @Synchronized
    private fun seen(app: Context, name: String): PushSeenStore {
        val file = File(app.noBackupFilesDir, "push/$name.json")
        return lists.getOrPut(file) { FilePushSeenStore(file) }
    }

    private const val SHOWN = "alerts-seen"
    private const val TAPPED = "taps-seen"
    private const val RANG = "calls-seen"

    /**
     * The app's language. In a process without an activity AppCompat knows none, and `Locale.getDefault()` is the
     * system's on Android 12 and older: the choice kept on the device says it there.
     */
    private fun language(context: Context): String {
        val chosen = AppCompatDelegate.getApplicationLocales()[0] ?: LocaleManagerCompat.getApplicationLocales(context)[0]
        return (chosen ?: Locale.getDefault()).toLanguageTag()
    }

    /** The keys may be in software in a debug build only, for an emulator. */
    private fun make(context: Context): PhoneDevice {
        val identity = AndroidClient.identity(BuildConfig.VERSION_NAME)
        val isOnline = AndroidClient.isOnline(context)
        val sessions = KeystoreSessionStore.of(context)
        // This device's own word: never in a backup.
        val confirms = File(context.noBackupFilesDir, "confirm")
        val access = LiveHubAccess(identity, sessions, isOnline = isOnline)
        return PhoneDevice(
            entries = KeystorePushEntryStore.of(context),
            keyring = DeviceKeySupport.keyring(context, prompt, softwareKeys = BuildConfig.DEBUG),
            publicApi = publicApi(context),
            bundle = context.packageName,
            language = { language(context) },
            tokens = FirebaseTokens(context),
            reach = { origin, person -> reach(access, sessions, origin, person) },
            receivers = FileReceiverPinStore(confirms.resolve("receivers.json")),
            codes = KeptReceiverCodes(confirms.resolve("codes.json")),
            labels = FormLabels(confirms.resolve("labels.json")),
            formPins = FormPins(confirms.resolve("form_pins.json")),
            formSeals = FormPins(confirms.resolve("form_seals.json")),
            formMasks = FormMasks(confirms.resolve("form_masks.json")),
            availability = { DeviceKeySupport.availability(context) },
            off = PreferencesPushOffStore(context),
        )
    }

    /**
     * The hub at [origin], with the saved session of [personId]. Without one, or when it cannot be read now (a locked phone
     * on some versions of Android), the hub's discovery is enough: a new token goes there with the device's own secret.
     */
    private suspend fun reach(
        access: LiveHubAccess,
        sessions: SessionStore,
        origin: HubOrigin,
        personId: String,
    ): PhoneDevice.Target? {
        val document = (access.check(origin) as? DiscoveryVerdict.Ok)?.document ?: return null
        val signedIn = withContext(Dispatchers.IO) {
            try {
                sessions.session(origin, personId) != null
            } catch (_: Exception) {
                false
            }
        }
        val api = if (signedIn) access.client(document, personId) ?: return null else null
        return PhoneDevice.Target(origin, personId, api, document.confirm, document.fcm)
    }
}
