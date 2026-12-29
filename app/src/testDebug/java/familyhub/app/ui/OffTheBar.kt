package familyhub.app.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText

/**
 * The words [label] anywhere but on the tab bar. A module with a tab goes by the tab's label on every screen, so its row
 * and its tab read the same.
 */
fun offTheBar(label: String): SemanticsMatcher =
    hasText(label) and SemanticsMatcher("is not a tab of the bar") { it.config.getOrNull(SemanticsProperties.Role) != Role.Tab }
