package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.models.Passkey
import kotlinx.coroutines.CancellationException

// C4: «Connect in ChatGPT / Claude» (IA §1.6, C4; the gatekeeper UI's `ConnectPage`;
// `fh:ios/FamilyHub/UI/Services/AssistantConnect.swift`, `ChatGPTSheet.swift` and `BrowserKeyStep.swift`, family-hub
// v1.17.1). ChatGPT's button opens a sheet and nothing else: ChatGPT adds custom connectors only on its website, and a
// link to chatgpt.com would open the ChatGPT app, which cannot, so the sheet says where to go and gives the service's
// address to copy or share. Claude's link goes to the system (`ACTION_VIEW`), which hands it to the Claude app when that
// app claims the link, or else to the browser; the address is copied silently as a spare. The browser-key step before
// either runs in a Custom Tab, since a passkey added there lives in Google Password Manager and serves the assistant's
// sign-in too. When the person comes back from an assistant, the service's connections are read once.

/** Where the assistant buttons go. */
object AssistantLinks {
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
 * is resumed again), or at once when nothing could show it. It keeps the browser's own cookies and passkeys, which the
 * browser-key step needs.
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
}

/**
 * What ChatGPT's sheet holds and does: the address to paste into ChatGPT's «Add custom MCP server», and Copy with its
 * «Copied». It opens nothing.
 *
 * @param name the connector's name, for a sheet that asks to enter one (the "all in one" connector's «Family Hub»); null
 *   for a service, which ChatGPT names by itself.
 */
@Stable
class ChatGPTSheetModel(val address: String, val name: String? = null, private val write: (String) -> Unit) {
    /** Grows on each copy: it restarts the time «Copied» shows. */
    var copies: Int by mutableIntStateOf(0)
        private set

    /** What was copied last, the address or the name: its button says «Copied» until [resetCopied]. */
    var copied: String? by mutableStateOf(null)
        private set

    fun copy(value: String) {
        write(value)
        copies++
        copied = value
    }

    fun resetCopied() {
        copied = null
    }
}

/**
 * The Connect buttons of a service page: the browser-key step where it applies, then ChatGPT's sheet or Claude's app.
 * Read and changed on the main thread; Compose observes its fields. One per service page ([ActiveHub.kept]): a rotation
 * keeps the browser-key step, ChatGPT's sheet and the hand-off to Claude, and another service's page does not inherit
 * them.
 *
 * The screen sets [browser], [opener], [refresh] and [copy] while it is shown, and clears them when it is not.
 */
@Stable
class AssistantConnector(private val hub: ActiveHub) {
    /** A connection waiting for the browser-key step's answer. */
    data class Pending(val assistant: AssistantKind, val card: ServiceCard)

    /** Writes the address to the clipboard. */
    var copy: (String) -> Unit = {}

    /** Where the browser-key step's link opens ([InAppBrowser]). */
    var browser: InAppBrowser = NoBrowser

    /** Opens Claude's link outside the app. */
    var opener: UrlOpener = NoOpener

    /** Reads the service's connections again (what pull-to-refresh does). */
    var refresh: suspend () -> Unit = {}

    /**
     * An assistant's page is out of sight (Claude's hand-off, or ChatGPT's sheet closed): the next time the person leaves
     * the app and comes back, [refresh] runs once.
     */
    var handedOff: Boolean = false
        private set

    /** The person left the app after the hand-off ([leftApp]). */
    private var away = false

    /**
     * Grows each time the person comes back from an assistant (Claude's hand-off ended, or ChatGPT's sheet closed):
     * the service page opens its connect section then.
     */
    var returns: Int by mutableIntStateOf(0)
        private set

    /** The browser-key step on screen ([familyhub.app.ui.services.BrowserKeySheet]), for this connection. */
    var pending: Pending? by mutableStateOf(null)

    /** ChatGPT's sheet on screen ([familyhub.app.ui.services.ChatGPTSheet]). */
    var chatGPTSheet: ChatGPTSheetModel? by mutableStateOf(null)
        private set

    /** The step's button is working. */
    var addingKey: Boolean by mutableStateOf(false)
        private set

    /** Checking whether the step is needed. */
    var checking: Boolean by mutableStateOf(false)
        private set

    /** An error for the screen's alert. */
    var error: Throwable? by mutableStateOf(null)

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

    /**
     * «Connect in ChatGPT / Claude»: after the browser-key step when this hub needs it, ChatGPT's sheet or Claude's app.
     * ChatGPT's tap copies nothing, the sheet's Copy button does; Claude's link fills the address in, and the address is
     * copied silently as a spare.
     */
    suspend fun connect(assistant: AssistantKind, card: ServiceCard) {
        if (checking) return
        // The demo's services are not real: ChatGPT's sheet shows (nothing leaves the device), Claude is explained.
        if (hub.model.isDemo) {
            when (assistant) {
                AssistantKind.ChatGPT -> showChatGPT(card)
                AssistantKind.Claude -> hub.model.explainDemo(R.string.demo_cant_claude)
            }
            return
        }
        if (assistant == AssistantKind.Claude) copy(card.mcpUrl)
        checking = true
        val needsKey = try {
            BrowserKeyStep.isNeeded(hub)
        } finally {
            checking = false
        }
        if (needsKey) {
            pending = Pending(assistant, card)
            return
        }
        open(assistant, card)
    }

    /** ChatGPT's sheet; Claude's link to the system (the Claude app), noting the hand-off. */
    private fun open(assistant: AssistantKind, card: ServiceCard) {
        when (assistant) {
            AssistantKind.ChatGPT -> showChatGPT(card)
            AssistantKind.Claude -> {
                handedOff = true
                // Nothing took the link: there is nobody to come back from.
                if (!opener.open(AssistantLinks.claude(card.connectorName, card.mcpUrl))) handedOff = false
            }
        }
    }

    /** The sheet asks for [copy] when it is used: the activity may be made again while the sheet is open. */
    private fun showChatGPT(card: ServiceCard) {
        chatGPTSheet = ChatGPTSheetModel(card.mcpUrl, name = card.connectorName.takeIf { card.isBundle }) { copy(it) }
    }

    /**
     * ChatGPT's sheet was closed: the connect section opens, and the connections are read now and once more when the app is
     * next resumed (the person adds the connector on a computer, then comes back).
     */
    suspend fun chatGPTSheetClosed() {
        if (chatGPTSheet == null) return
        chatGPTSheet = null
        handedOff = true
        returns++
        refresh()
    }

    /** The app is no longer in front: to an assistant, or to the computer. An activity made again (a rotation) is not that. */
    fun leftApp() {
        away = handedOff
    }

    /** The app is resumed again: after a hand-off, reads the service's connections once (no polling). */
    suspend fun becameActive() {
        if (!away) return
        away = false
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
            if (added) open(waiting.assistant, waiting.card)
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
