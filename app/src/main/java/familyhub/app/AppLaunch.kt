package familyhub.app

import familyhub.app.model.AppEnvironment
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab

/**
 * What the app starts with: its environment, the tab to open once the hub has answered (null: the app's own rule), and
 * what to do to the app once it has started (`afterStart`, run in the app's scope; the debug launch's `fakeBreak`). A
 * normal launch is [LiveAppEnvironment]'s; the debug build builds another from the launch intent (`DebugLaunch`).
 */
class AppLaunch(
    val env: AppEnvironment,
    val tab: AppTab? = null,
    val afterStart: (suspend (AppModel) -> Unit)? = null,
)
