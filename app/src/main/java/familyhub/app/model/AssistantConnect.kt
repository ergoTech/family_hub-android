package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.models.Passkey
import kotlinx.coroutines.CancellationException

// C4: «Connect in ChatGPT / Claude» (IA §1.6, C4; the gatekeeper UI's `ConnectPage` `copyAndOpen` and
// `features/connect/links.ts`; `fh:ios/FamilyHub/UI/Services/AssistantConnect.swift` and `BrowserKeyStep.swift`,
// family-hub v1.11.0). The service's address is copied (silently for Claude, whose link fills it in), then the
// assistant's page opens. ChatGPT opens in a Custom Tab: its app cannot add custom connectors, so the page must stay in
// the browser, where the connector window reaches the hub's /consent. Claude's link goes to the system (`ACTION_VIEW`),
// which hands it to the Claude app when that app claims the link, or else to the browser. The browser-key step before
// either still runs in a Custom Tab, since a passkey added there lives in Google Password Manager and serves Claude's
// sign-in too. When the person comes back from Claude, the service's connections are read once.

/** Where the assistant buttons go. */
object AssistantLinks {
    /** ChatGPT's Plugins page, where "+ → Add custom MCP server" takes the copied address. */
    const val CHATGPT = "https://chatgpt.com/plugins"

    /**
     * claude.ai's install link for a custom connector: its "Add custom connector" dialog with this name and address filled
     * in (the web's `claudeConnectorLink`).
     */
    fun claude(name: String, mcpUrl: String): String =
        "https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=" +
            encodeURIComponent(name) + "&connectorUrl=" + encodeURIComponent(mcpUrl)

    /** JavaScript's `encodeURIComponent`: everything but `A-Z a-z 0-9 - _ . ! ~ * ' ( )` is percent-encoded (UTF-8). */
    fun encodeURIComponent(s: String): String {
        val out = StringBuilder(s.length)
        for (byte in s.toByteArray(Charsets.UTF_8)) {
            val value = byte.toInt() and 0xFF
            val c = value.toChar()
            if (value < 0x80 && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in UNRESERVED)) {
                out.append(c)
            } else {
                out.append('%').append(HEX[value shr 4]).append(HEX[value and 0xF])
            }
        }
        return out.toString()
    }

    private const val UNRESERVED = "-_.!~*'()"
    private const val HEX = "0123456789ABCDEF"
}

/**
 * The browser over the app: a Custom Tab. [open] shows [url] and returns when the person is back in the app (the app
 * is resumed again), or at once when nothing could show it. It keeps the browser's own cookies and passkeys, which suits
 * ChatGPT and the browser-key step.
 */
interface InAppBrowser {
    /** [sensitive]: the link is a one-time secret (a device link), so the tab offers no sharing of it. */
    suspend fun open(url: String, sensitive: Boolean = false)
}

/** Hands a link to the system, which opens the app that claims it (the Claude app) or else the browser. */
interface UrlOpener {
    /** True when something took the link. */
    fun open(url: String): Boolean
}

/** The two assistants a service can be connected in. */
enum class AssistantKind(val id: String) {
    ChatGPT("chatgpt"),
    Claude("claude"),
    ;

    val displayName: String get() = Assistant.name(id)
}

/** What [AssistantConnector] says after an action, for the screen's snackbar; [AssistantConnector.consumeFlash] takes it. */
sealed interface AssistantFlash {
    /** The service's address was copied for ChatGPT, whose page needs it pasted. */
    data class Copied(val assistantName: String) : AssistantFlash
}

/**
 * The Connect buttons of a service page: copy, the browser-key step where it applies, then the assistant's page. Read
 * and changed on the main thread; Compose observes its fields. One per service page ([ActiveHub.kept]): a rotation keeps
 * the browser-key step and the hand-off to Claude, and another service's page does not inherit them.
 *
 * The screen sets [browser], [opener], [refresh] and [copy] while it is shown, and clears them when it is not.
 */
@Stable
class AssistantConnector(private val hub: ActiveHub) {
    /** A connection waiting for the browser-key step's answer. */
    data class Pending(val assistant: AssistantKind, val url: String)

    /** Writes the address to the clipboard. */
    var copy: (String) -> Unit = {}

    /** The browser every connector opens ([InAppBrowser]). */
    var browser: InAppBrowser = NoBrowser

    /** Opens Claude's link outside the app. */
    var opener: UrlOpener = NoOpener

    /** Reads the service's connections again (what pull-to-refresh does). */
    var refresh: suspend () -> Unit = {}

    /** A Claude hand-off is out: the next time the app is resumed again, [refresh] runs once. */
    var handedOff: Boolean = false
        private set

    /**
     * Grows each time the person comes back from an assistant (Claude's hand-off ended, or ChatGPT's Custom Tab closed):
     * the service page opens its connect section then.
     */
    var returns: Int by mutableIntStateOf(0)
        private set

    /** The browser-key step on screen ([familyhub.app.ui.services.BrowserKeySheet]), for this connection. */
    var pending: Pending? by mutableStateOf(null)

    /** The step's button is working. */
    var addingKey: Boolean by mutableStateOf(false)
        private set

    /** Checking whether the step is needed. */
    var checking: Boolean by mutableStateOf(false)
        private set

    /** An error for the screen's alert. */
    var error: Throwable? by mutableStateOf(null)

    /** What the last action said, for the screen's snackbar. */
    var flash: AssistantFlash? by mutableStateOf(null)
        private set

    /**
     * The screen is gone: what it set does nothing (and holds no activity). Only when [owner] is still the browser the
     * screen set: a screen that took over meanwhile keeps what it set.
     */
    fun detach(owner: InAppBrowser) {
        if (browser !== owner) return
        copy = {}
        browser = NoBrowser
        opener = NoOpener
        refresh = {}
    }

    /** Whatever [browser] is when it is needed: the activity may be made again while the step-up or the link is asked. */
    private val currentBrowser = object : InAppBrowser {
        override suspend fun open(url: String, sensitive: Boolean) = browser.open(url, sensitive)
    }

    /** The screen showed [shown]: it is not shown again. */
    fun consumeFlash(shown: AssistantFlash) {
        if (flash == shown) flash = null
    }

    /**
     * «Connect in ChatGPT / Claude»: copies the address (the capsule for ChatGPT only: Claude's link fills it in), then
     * opens the assistant's page, after the browser-key step when this hub needs it.
     */
    suspend fun connect(assistant: AssistantKind, card: ServiceCard) {
        if (checking) return
        // The demo's services are not real, and nothing of the demo leaves the device: the person is told instead.
        if (hub.model.isDemo) {
            hub.model.explainDemo(
                if (assistant == AssistantKind.Claude) R.string.demo_cant_claude else R.string.demo_cant_link,
            )
            return
        }
        val url = url(assistant, card) ?: return
        copy(card.mcpUrl)
        if (assistant == AssistantKind.ChatGPT) flash = AssistantFlash.Copied(assistant.displayName)
        checking = true
        val needsKey = try {
            BrowserKeyStep.isNeeded(hub)
        } finally {
            checking = false
        }
        if (needsKey) {
            pending = Pending(assistant, url)
            return
        }
        open(url, assistant)
    }

    /** ChatGPT's page in the Custom Tab; Claude's link to the system (the Claude app), noting the hand-off. */
    private suspend fun open(url: String, assistant: AssistantKind) {
        when (assistant) {
            AssistantKind.ChatGPT -> {
                browser.open(url)
                returns++
            }
            AssistantKind.Claude -> {
                handedOff = true
                // Nothing took the link: there is nobody to come back from.
                if (!opener.open(url)) handedOff = false
            }
        }
    }

    /** The app is resumed again: after a Claude hand-off, reads the service's connections once (no polling). */
    suspend fun becameActive() {
        if (!handedOff) return
        handedOff = false
        refresh()
        returns++
    }

    /** The browser-key step's button: adds the key, then continues to the assistant once the browser has one. */
    suspend fun addBrowserKey() {
        val waiting = pending ?: return
        if (addingKey) return
        addingKey = true
        try {
            val added = BrowserKeyStep.addKey(hub, currentBrowser)
            pending = null
            if (added) open(waiting.url, waiting.assistant)
        } catch (_: ActionDroppedException) {
            // The step-up was cancelled: the step stays on screen.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pending = null
            error = e
        } finally {
            addingKey = false
        }
    }

    private object NoBrowser : InAppBrowser {
        override suspend fun open(url: String, sensitive: Boolean) = Unit
    }

    private object NoOpener : UrlOpener {
        override fun open(url: String): Boolean = false
    }

    companion object {
        /** The assistant's page for a service. */
        fun url(assistant: AssistantKind, card: ServiceCard): String? = when (assistant) {
            AssistantKind.ChatGPT -> AssistantLinks.CHATGPT
            AssistantKind.Claude -> AssistantLinks.claude(card.name, card.mcpUrl)
        }
    }
}

/**
 * The browser-key step. An assistant's connector window reaches the hub's /consent in the browser, which has no hub
 * session: the person signs in there with a passkey the browser can use. A person who has only the app's own key has
 * none, so before opening the assistant the app offers «Add a key for the browser»: a device link
 * (`POST /api/me/device-links`, step-up) opened in a Custom Tab, where /join saves a passkey in Google Password Manager
 * for the same person. Then the connection goes on. Kept apart on purpose, so it can be swapped or removed in one place.
 */
object BrowserKeyStep {
    /**
     * The step applies: a hub that offers device links, whose person has no passkey besides the app's own (`app == null`
     * marks one a browser can use).
     */
    fun applies(deviceLinks: Boolean, passkeys: List<Passkey>): Boolean {
        if (!deviceLinks) return false
        return passkeys.none { it.app == null }
    }

    /**
     * Whether the active hub's person needs the step now. A failed read of the passkeys says no: the connection goes on as
     * it would without the step.
     */
    suspend fun isNeeded(hub: ActiveHub): Boolean {
        if (hub.document?.gatekeeper?.deviceLinks != true) return false
        val passkeys = attempt { hub.call { it.passkeys() } } ?: return false
        return applies(deviceLinks = true, passkeys = passkeys)
    }

    /**
     * Issues a device link (step-up) and opens it in the Custom Tab; when the person is back, the passkeys are read
     * again. True when the browser now has a key. A link left unused is withdrawn, so no stray one-time link stays behind.
     * Throws the hub's error (`device.link.too_many` is a `conflict`); [ActionDroppedException] when the step-up was
     * cancelled.
     */
    suspend fun addKey(hub: ActiveHub, browser: InAppBrowser): Boolean {
        val link = hub.call(stepUp = hub.text(R.string.stepup_action_device_link)) { it.createDeviceLink() }
        browser.open(link.url, sensitive = true)
        val passkeys = attempt { hub.call { it.passkeys() } }.orEmpty()
        if (passkeys.any { it.app == null }) return true
        attempt { hub.call { it.deleteDeviceLink(link.id) } }
        return false
    }

    /** `try?`: a failed call is null. A cancelled coroutine is not a failure: it goes on; a dropped action is one. */
    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (_: ActionDroppedException) {
        null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
