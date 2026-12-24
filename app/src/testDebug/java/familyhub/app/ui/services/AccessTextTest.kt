package familyhub.app.ui.services

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.Role
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * What the «Who can use it» row says, in the app's English (`theRowSaysWhoMayUseTheService` and
 * `aPersonTheFamilyNoLongerHasIsSkipped` of `fh:ios/FamilyHubTests/Services/ModuleAccessTests.swift`, family-hub v1.11.0),
 * and the names, dates and quotes of `ServicesFormat`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class AccessTextTest {
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private fun member(id: String, name: String, role: Role = Role.Member, you: Boolean = false) =
        Member(id, name, role, Instant.EPOCH, you)

    private val people = listOf(
        member("per_alice", "Alice", Role.Owner, you = true), member("per_bob", "Bob"), member("per_dana", "Dana"),
        member("per_eve", "Eve"), member("per_fay", "Fay"),
    )

    private fun text(access: ModuleAccess, members: List<Member> = people) = accessText(resources, access, members)

    @Test
    fun theRowSaysWhoMayUseTheService() {
        assertEquals("Whole family", text(ModuleAccess.All))
        assertEquals("Only you", text(ModuleAccess.selected(emptyList())))
        assertEquals("You, Bob", text(ModuleAccess.selected(listOf("per_bob"))))
        assertEquals("You, Bob, Dana", text(ModuleAccess.selected(listOf("per_bob", "per_dana"))))
        assertEquals("You and 3 more", text(ModuleAccess.selected(listOf("per_bob", "per_dana", "per_eve"))))
        assertEquals("You and 4 more", text(ModuleAccess.selected(listOf("per_bob", "per_dana", "per_eve", "per_fay"))))
    }

    @Test
    fun aPersonTheFamilyNoLongerHasIsSkipped() {
        val two = people.filter { it.id in setOf("per_bob", "per_dana") }
        assertEquals("Only you", text(ModuleAccess.selected(listOf("per_gone")), two))
        assertEquals("You, Bob", text(ModuleAccess.selected(listOf("per_bob", "per_gone")), two))
        assertEquals("You, Bob, Dana", text(ModuleAccess.selected(listOf("per_bob", "per_gone", "per_dana")), two))
    }

    // Formatting

    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-18T12:00:00Z")

    @Test
    fun aNameIsQuotedInTheLanguagesMarks() {
        assertEquals("“School”", ServicesFormat.quote("School", "en"))
        assertEquals("«Щоденник»", ServicesFormat.quote("Щоденник", "uk"))
        assertEquals("„Schule“", ServicesFormat.quote("Schule", "de"))
    }

    @Test
    fun aDateHasTheYearOnlyWhenItIsNotThisYears() {
        assertEquals("December 3", ServicesFormat.date(Instant.parse("2026-12-03T10:00:00Z"), now, Locale.US, zone))
        assertEquals("December 3, 2025", ServicesFormat.date(Instant.parse("2025-12-03T10:00:00Z"), now, Locale.US, zone))
    }

    @Test
    fun aRelativeTimeNamesYesterdayAndFallsBackToTheDateAfterAWeek() {
        fun rel(time: String) = ServicesFormat.relative(Instant.parse(time), now, Locale.US, zone)
        assertEquals("now", rel("2026-12-18T11:59:50Z"))
        assertEquals("5 min. ago", rel("2026-12-18T11:55:00Z"))
        assertEquals("yesterday", rel("2026-12-17T08:00:00Z"))
        assertEquals("3 days ago", rel("2026-12-15T12:00:00Z"))
        assertEquals("December 1", rel("2026-12-01T12:00:00Z"))
    }
}
