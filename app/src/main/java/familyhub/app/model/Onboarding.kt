package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.links.HubAddress
import familyhub.hubkit.links.HubLink

/** A step of an onboarding's stack (`Onboarding.Step`, plus O1 and the scanner, which iOS keeps outside the path). */
sealed interface OnboardingStep {
    /** O1: the welcome screen, the root of an onboarding that has no other first step. */
    data object Welcome : OnboardingStep

    /** O2: the camera that reads a hub's QR code (a sheet on iOS). */
    data object Scanner : OnboardingStep

    /** O1a: the hub's address, typed or prefilled by `familyhub://open?hub=…&kind=connect`. */
    class Address(val flow: AddressFlow) : OnboardingStep

    /** O2b: paste the link a hub's page copied; only a link of [hub] is taken. */
    data class Paste(val hub: HubOrigin, val kind: HubLink.Kind?) : OnboardingStep

    /**
     * O3–O6, the one-time link's flow. Its link, token included, is in memory only: it is never logged, saved or put
     * in a state bundle.
     */
    class Link(val flow: LinkFlow) : OnboardingStep {
        val link: HubLink.Join get() = flow.link
    }

    /** O9: a setup link, which only the hub's website handles. The URL carries a token: it is never logged or kept. */
    class WebOnly(val url: String) : OnboardingStep

    /** O7: sign in to a hub. */
    class SignIn(val flow: SignInFlow) : OnboardingStep {
        val origin: HubOrigin get() = flow.origin
    }
}

/** Why a typed, pasted or scanned text was not taken; the screens give each its words. */
sealed interface InputProblem {
    /** `ios.paste.not_link`. */
    data object NotLink : InputProblem

    /** `ios.paste.other_hub`: a link of another hub than the one the screen was opened for. */
    data class OtherHub(val hub: HubOrigin) : InputProblem

    /** `ios.address.refused`. */
    data object AddressRefused : InputProblem
}

/**
 * One onboarding on screen: O1 at its root (when the app has no hub), or a link's step over the tabs
 * (`fh:ios/FamilyHub/Model/Onboarding.swift`). Its steps are a navigation stack.
 */
@Stable
class Onboarding internal constructor(private val model: AppModel, val root: OnboardingStep = OnboardingStep.Welcome) {
    /** The steps pushed over [root]. */
    val path = mutableStateListOf<OnboardingStep>()

    /** O1's red line under its buttons, after a paste or a shared text that was not a hub's link. */
    var problem: InputProblem? by mutableStateOf(null)

    /** The onboarding is over the tabs (it has a close button), not the app's first screen. */
    val isOverTabs: Boolean get() = model.rootOnboarding !== this

    /** Every step, the root's included. */
    val steps: List<OnboardingStep> get() = listOf(root) + path

    /**
     * O1 «I already have an account»: O1a, the hub's address, empty or prefilled. [linked]: a link prefilled it, and
     * the screen asks to confirm it.
     */
    fun enterAddress(text: String = "", linked: Boolean = text.isNotEmpty()) {
        path += OnboardingStep.Address(AddressFlow(text, this, model, linked))
    }

    /** O1a, «Your hubs»: O7 for a hub. */
    fun signIn(to: HubOrigin) {
        // A second tap during the transition must not stack the same step twice.
        if ((path.lastOrNull() as? OnboardingStep.SignIn)?.origin == to) return
        path += OnboardingStep.SignIn(model.signInFlow(to))
    }

    /** O1's «Scan QR Code». */
    fun openScanner() {
        if (path.lastOrNull() != OnboardingStep.Scanner) path += OnboardingStep.Scanner
    }

    /** Goes back one step; false when the root is already showing. */
    fun back(): Boolean {
        if (path.isEmpty()) return false
        model.stopFlow(path.removeAt(path.lastIndex))
        return true
    }

    /** Drops a step and every step after it (a flow that ended without a hub); the root's closes the onboarding. */
    fun drop(step: OnboardingStep) {
        val index = path.indexOfFirst { it === step }
        if (index >= 0) {
            while (path.size > index) model.stopFlow(path.removeAt(path.lastIndex))
        } else if (root === step) {
            model.close(this)
        }
    }
}

/**
 * O1a's field and its answer. The address is kept nowhere: the hub is saved only once a sign-in succeeds
 * (`fh:ios/FamilyHub/Model/HubAddress.swift`).
 */
@Stable
class AddressFlow internal constructor(
    text: String,
    private val onboarding: Onboarding,
    private val model: AppModel,
    linked: Boolean = text.isNotEmpty(),
) {
    var text: String by mutableStateOf(text)

    /** The words under the field after a refused address or a link that could not be used. */
    var problem: InputProblem? by mutableStateOf(null)
        private set

    /**
     * The address a link prefilled, while the field still holds it: the screen then asks the person to confirm it, and
     * shows it prominently.
     */
    private val linkedText: String? = text.ifEmpty { null }?.takeIf { linked }

    val asksToConfirmLink: Boolean get() = linkedText != null && text == linkedText

    /** «Continue» stays off while the field is blank. */
    val canGoOn: Boolean get() = text.isNotBlank()

    /** «Continue» and the keyboard's «Go». */
    fun goOn() {
        if (!canGoOn) return
        when (val outcome = HubAddress.read(text, APP_SCHEME)) {
            is HubAddress.Outcome.Origin -> {
                problem = null
                onboarding.signIn(outcome.origin)
            }
            // A link typed here is taken as a pasted one; the clipboard is not involved.
            is HubAddress.Outcome.Link -> problem = model.paste(outcome.text, expected = null)
            HubAddress.Outcome.Refused -> problem = InputProblem.AddressRefused
        }
    }
}
