package familyhub.app.model

import familyhub.fakehub.FakeHub

/**
 * The hub's page in the browser, played by `FakeHub` (`FakeWebSheet` of `fh:ios/FamilyHub/Model/FakeEnvironment.swift`):
 * by default [person] approves at once, on the fake hub of the URL's origin, for the challenge in its fragment, and the
 * callback names that hub as its issuer, as the real page does; or it answers as [behavior] says. Records every URL.
 */
class FakeWebSheet(
    private val hubs: List<FakeHub>,
    var behavior: Behavior = Behavior.Approve,
    var person: String = "per_alice",
) : WebSheet {
    sealed interface Behavior {
        /** The page approves. */
        data object Approve : Behavior

        /** «Cancel» on the page. */
        data object Cancel : Behavior

        /** The person closes the tab. */
        data object Close : Behavior

        /** The callback is this text, whatever the attempt's state. */
        data class Answer(val callback: String) : Behavior

        /**
         * The tab was bounced to another hub's page, which the person approved there: a real code of that hub, and that
         * hub as the issuer (the mix-up).
         */
        data class Bounce(val to: String) : Behavior

        /** The page approves with this `iss` text, as it is; null leaves `iss` out. */
        data class ApproveWithIssuer(val issuer: String?) : Behavior
    }

    val opened = mutableListOf<String>()

    override suspend fun open(url: String): String? {
        opened += url
        val origin = "https://" + url.removePrefix("https://").substringBefore('/')
        val fragment = url.substringAfter('#').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val state = fragment.getValue("s")

        fun approved(by: String): String {
            val hub = hubs.first { it.origin == by }
            return hub.appConnectCallback(APP_SCHEME, state, hub.issueAppConnectGrant(fragment.getValue("c"), person))
        }
        return when (val behavior = behavior) {
            Behavior.Approve -> approved(origin)
            Behavior.Cancel -> hubs.first { it.origin == origin }.appConnectCallback(APP_SCHEME, state, code = null)
            Behavior.Close -> null
            is Behavior.Answer -> behavior.callback
            is Behavior.Bounce -> approved(behavior.to)
            is Behavior.ApproveWithIssuer ->
                approved(origin).substringBefore("&iss=") + behavior.issuer?.let { "&iss=$it" }.orEmpty()
        }
    }

    override fun receive(callback: String): Boolean = false
}
