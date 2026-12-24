package familyhub.app.ui.family

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import familyhub.app.BuildConfig
import familyhub.app.R
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.isLargeText
import familyhub.app.ui.leftToRight
import familyhub.hubkit.icons.TileColor

/**
 * What «About» on the Family tab shows (`fh:ios/FamilyHub/UI/Family/AboutLinks.swift`, family-hub v1.17.1): the app's
 * version, and its public pages. A page whose address the build does not have is null and has no row.
 */
data class About(val version: String, val privacyUrl: String?, val supportUrl: String?) {
    companion object {
        /** This build's: «0.1.0 (1)», and the addresses of `gradle.properties` (`fh.privacyUrl`, `fh.supportUrl`). */
        val app = About(
            version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            privacyUrl = BuildConfig.PRIVACY_URL.ifEmpty { null },
            supportUrl = BuildConfig.SUPPORT_URL.ifEmpty { null },
        )
    }
}

/** «About»: the privacy policy and the support page, which [open] shows in the browser, and the version. */
@Composable
internal fun AboutSection(about: About, open: (String) -> Unit) {
    Section(header = stringResource(R.string.ios_about_title)) {
        about.privacyUrl?.let { url ->
            LinkRow(R.drawable.ic_hand, TileColor.Blue.color(), stringResource(R.string.ios_about_privacy)) { open(url) }
        }
        about.supportUrl?.let { url ->
            LinkRow(R.drawable.ic_help, TileColor.Teal.color(), stringResource(R.string.ios_about_support)) { open(url) }
        }
        AdaptiveListItem(
            headlineContent = { Text(stringResource(R.string.ios_about_version)) },
            leadingContent = { IconTile(R.drawable.ic_info, TileColor.Gray.color()) },
            trailingContent = {
                Text(
                    about.version,
                    style = MaterialTheme.typography.bodyLarge.leftToRight(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
    }
}

/** A row that leaves the app for the browser. */
@Composable
private fun LinkRow(@DrawableRes icon: Int, color: Color, title: String, onClick: () -> Unit) {
    AdaptiveListItem(
        headlineContent = { Text(title) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        leadingContent = { IconTile(icon, color) },
        trailingContent = if (isLargeText()) {
            null
        } else {
            {
                Icon(
                    painterResource(R.drawable.ic_open_in_new),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}
