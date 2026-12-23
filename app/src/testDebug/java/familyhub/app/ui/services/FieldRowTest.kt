package familyhub.app.ui.services

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.theme.FamilyHubTheme
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormDatetime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

/**
 * One field of a form (`FieldRow.swift`, family-hub v1.11.0): its label and badge, the input by type, the hint under it.
 * The `datetime` field is shown, picked and written in the person's time zone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-xhdpi")
class FieldRowTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun spec(
        type: SetupFieldType = SetupFieldType.Text,
        required: Boolean = true,
        autocomplete: String? = null,
        isSet: Boolean = false,
    ) = FieldSpec("f", "Label", type, required, autocomplete, isSet)

    /** Draws [field] with [initial] typed, and gives what the field holds after the test typed or picked. */
    private fun draw(field: FieldSpec, initial: String = "", error: String? = null, zone: ZoneId = ZoneId.of("Europe/Warsaw")): () -> String {
        var held by mutableStateOf(initial)
        compose.setContent {
            FamilyHubTheme(darkTheme = false) {
                FieldRow(field, value = held, onValueChange = { held = it }, error = error, zone = zone)
            }
        }
        return { held }
    }

    @Test
    fun anOptionalFieldWearsTheBadgeAndARequiredOneDoesNot() {
        draw(spec(required = false))
        compose.onNodeWithText("Label").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.common_optional)).assertIsDisplayed()
    }

    @Test
    fun aRequiredFieldHasNoBadge() {
        draw(spec(required = true))
        compose.onNodeWithText(text(R.string.common_optional)).assertDoesNotExist()
    }

    @Test
    fun aKeptValueSaysSoInThePlaceholder() {
        draw(spec(isSet = true))
        compose.onNodeWithText(text(R.string.setup_placeholder_set)).assertIsDisplayed()
    }

    @Test
    fun anAddressFieldPromptsWithTheShapeOfOne() {
        draw(spec(autocomplete = "url"))
        compose.onNodeWithText("https://example.com").assertIsDisplayed()
    }

    @Test
    fun aSealedFieldHasItsHintAndAProblemTakesItsPlace() {
        draw(spec(type = SetupFieldType.Sealed))
        compose.onNodeWithText(text(R.string.setup_sealed_hint)).assertIsDisplayed()
    }

    @Test
    fun aProblemReplacesTheHint() {
        draw(spec(type = SetupFieldType.Sealed), error = "Too long")
        compose.onNodeWithText("Too long").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.setup_sealed_hint)).assertDoesNotExist()
    }

    @Test
    fun aSecretIsTypedAsDotsAndTheEyeShowsIt() {
        val held = draw(spec(type = SetupFieldType.Secret))
        compose.onNodeWithTag("field.f").performTextInput("hunter2")
        assertEquals("hunter2", held())
        compose.onNodeWithContentDescription(text(R.string.common_show), substring = true).performClick()
        compose.onNodeWithContentDescription(text(R.string.common_hide), substring = true).assertIsDisplayed()
    }

    @Test
    fun aSavedValueIsSaidToBeKeptWhileTheFieldIsEmpty() {
        draw(spec(type = SetupFieldType.Secret, isSet = true))
        fun hint() = compose.onNodeWithTag("field.f").fetchSemanticsNode().config[SemanticsProperties.HintText]
        assertEquals("Label\n${text(R.string.setup_placeholder_set)}", hint())
        compose.onNodeWithTag("field.f").performTextInput("new")
        assertEquals("Label", hint())
    }

    @Test
    fun aSealedLoginWithAUsernameHintIsPlainText() {
        draw(spec(type = SetupFieldType.Sealed, autocomplete = "username"))
        compose.onNodeWithContentDescription(text(R.string.common_show), substring = true).assertDoesNotExist()
    }

    // datetime

    @Test
    fun chooseGivesTheNextFullHourInThePersonsZoneAsRfc3339() {
        val held = draw(spec(type = SetupFieldType.Datetime, required = false))
        compose.onNodeWithText(text(R.string.ios_tabs_form_datetime_choose)).performClick()

        val value = held()
        // "2026-12-19T14:00:00+01:00": on the hour, with Warsaw's offset of that moment.
        val moment = FormDatetime.parse(value)
        assertNotNull(value, moment)
        assertTrue(value, Regex("""\d{4}-\d\d-\d\dT\d\d:00:00[+-]\d\d:\d\d""").matches(value))
        val offset = ZoneId.of("Europe/Warsaw").rules.getOffset(moment!!).totalSeconds
        assertTrue(value, value.endsWith(String.format("%s%02d:%02d", if (offset < 0) "-" else "+", Math.abs(offset) / 3600, Math.abs(offset) % 3600 / 60)))
        assertTrue("in the future, within the next hour", moment.isAfter(Instant.now().minusSeconds(1)) && moment.isBefore(Instant.now().plusSeconds(3601)))
    }

    @Test
    fun theValueOfAnOptionalDatetimeCanBeClearedAndARequiredOneCannot() {
        val held = draw(spec(type = SetupFieldType.Datetime, required = false), initial = "2026-12-12T09:00:00+01:00")
        compose.onNodeWithContentDescription(text(R.string.ios_tabs_form_datetime_clear), substring = true).performClick()
        assertEquals("", held())
        compose.onNodeWithText(text(R.string.ios_tabs_form_datetime_choose)).assertIsDisplayed()
    }

    @Test
    fun aRequiredDatetimeHasNoClearButton() {
        draw(spec(type = SetupFieldType.Datetime, required = true), initial = "2026-12-12T09:00:00+01:00")
        compose.onNodeWithContentDescription(text(R.string.ios_tabs_form_datetime_clear), substring = true).assertDoesNotExist()
    }

    @Test
    fun theNextHourIsOnTheHourInTheZoneEvenWhereTheOffsetIsHalfAnHour() {
        val kolkata = ZoneId.of("Asia/Kolkata")
        // 10:20 UTC is 15:50 in Kolkata: the next full local hour is 16:00 there, which is 10:30 UTC.
        assertEquals(Instant.parse("2026-12-19T10:30:00Z"), nextHour(Instant.parse("2026-12-19T10:20:00Z"), kolkata))
        assertEquals(Instant.parse("2026-12-19T11:00:00Z"), nextHour(Instant.parse("2026-12-19T10:00:00Z"), ZoneId.of("UTC")))
    }

    @Test
    fun theAutofillHintsMapToTheContractsSixteenTokens() {
        val known = listOf(
            "address-level2", "bday", "country-name", "current-password", "email", "family-name", "given-name", "name",
            "new-password", "one-time-code", "postal-code", "street-address", "tel", "username",
        )
        // Fourteen of the sixteen have an Android content type; `organization` and `url` have none.
        known.forEach { assertNotNull(it, AutofillHint.contentType(it)) }
        assertEquals(null, AutofillHint.contentType("organization"))
        assertEquals(null, AutofillHint.contentType("url"))
        assertEquals(null, AutofillHint.contentType(null))
        assertEquals(null, AutofillHint.contentType("cc-number"))
    }
}
