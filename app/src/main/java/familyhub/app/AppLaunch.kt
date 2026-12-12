package familyhub.app

import familyhub.app.model.AppEnvironment
import familyhub.app.model.AppTab

/**
 * What the app starts with: its environment, and the tab to open once the hub has answered (null: the app's own rule).
 * A normal launch is [LiveAppEnvironment]'s; the debug build builds another from the launch intent (`DebugLaunch`).
 */
class AppLaunch(val env: AppEnvironment, val tab: AppTab? = null)
