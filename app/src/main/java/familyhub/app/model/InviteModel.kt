package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.CreatedLink
import kotlinx.coroutines.CancellationException
import java.text.BreakIterator

/** What stands under the name field of F2: the field is empty, or the hub refused. */
sealed interface InviteError {
    /** The web's «Fill in this field». */
    data object Required : InviteError

    /** The hub's refusal, or what failed on the way (the step-up's key). */
    data class Refused(val code: HubErrorCode) : InviteError
}

/**
 * F2's logic: the invitee's name (1–40 characters), then the one-time link (`InviteModel` of
 * `fh:ios/FamilyHub/UI/Family/InviteSheet.swift`, family-hub v1.11.0). Family Hub has no permission catalog and no
 * co-owners, so the web's sheet asks only for the name. Read and changed on the main thread; Compose observes its fields.
 *
 * The link is in [created] and nowhere else: it is answered once, never stored, never logged ([CreatedLink.toString]
 * leaves it out).
 */
@Stable
class InviteModel(private val hub: ActiveHub) {
    var name: String by mutableStateOf("")

    var created: CreatedLink? by mutableStateOf(null)
        private set

    var busy: Boolean by mutableStateOf(false)
        private set

    /** Shown under the name field. */
    var error: InviteError? by mutableStateOf(null)
        private set

    /** The name the link was made for (the field may change after). */
    var madeFor: String = ""
        private set

    /** The name without the spaces around it, cut at [MAX_LENGTH] characters. */
    val trimmed: String get() = name.trim().takeCharacters(MAX_LENGTH)

    /** [create] in the app's scope: a rotation or leaving the page must not drop the answer that holds the link. */
    fun submit() {
        hub.launch { create() }
    }

    /** Makes the invite (the owner's step-up first). A refusal stays under the name field. */
    suspend fun create() {
        // One at a time: a second tap or the keyboard's Done would make a second invite.
        if (busy) return
        val name = trimmed
        if (name.isEmpty()) {
            error = InviteError.Required
            return
        }
        busy = true
        error = null
        try {
            created = hub.call(stepUp = hub.text(R.string.stepup_action_invite)) { it.createInvite(name) }
            madeFor = name
        } catch (_: ActionDroppedException) {
            // Cancelled, or no longer wanted: nothing to say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            error = InviteError.Refused(e.code)
        } catch (_: Exception) {
            // A failed prompt or key: the generic words.
            error = InviteError.Refused(HubErrorCode.Other("unknown"))
        } finally {
            busy = false
        }
    }

    companion object {
        const val MAX_LENGTH = 40
    }
}

/** The first [count] characters as a person counts them (an emoji with its modifiers is one). */
fun String.takeCharacters(count: Int): String {
    val boundaries = BreakIterator.getCharacterInstance()
    boundaries.setText(this)
    var end = 0
    var taken = 0
    while (taken < count) {
        val next = boundaries.next()
        if (next == BreakIterator.DONE) return this
        end = next
        taken++
    }
    return substring(0, end)
}
