package familyhub.app.model

import familyhub.app.R
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.JobState
import familyhub.hubkit.models.JobStep
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleRelease
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.ReleaseRef
import familyhub.hubkit.models.ReleaseState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Locale

/**
 * The rules of the Admin screens that are not drawing: the cases of `AdminLogicTests` of
 * `fh:ios/FamilyHubTests/Admin/AdminLogicTests.swift` (family-hub v1.11.0).
 */
class AdminLogicTest {
    private val now = Instant.ofEpochSecond(1_800_000_000)

    private fun module(state: ModuleState, path: String = "", commit: String = "c") = AdminModule(
        id = "a", name = "A", version = "1", repo = "r", path = path, commit = commit, state = state,
        deployedAt = now, visibility = ModuleVisibility(all = true), enabledIn = 0,
    )

    // Alerts

    @Test
    fun alertsOfAModuleSplitIntoTheWholeAndItsFamilies() {
        val alerts = listOf(
            ModuleAlert("school", "acc_b", now),
            ModuleAlert("school", "acc_a", now),
            ModuleAlert("photos", since = now),
            ModuleAlert("school", since = now),
        )
        val school = ModuleAlerts.of(alerts, "school")
        assertEquals("school", school.whole?.module)
        assertEquals(listOf("acc_a", "acc_b"), school.accounts.map { it.account })
        assertTrue(ModuleAlerts.of(alerts, "photos").accounts.isEmpty())
        assertTrue(ModuleAlerts.of(alerts, "hello").isEmpty)
    }

    @Test
    fun theTabBadgeCountsFailedModulesAndAlerts() {
        val failed = module(ModuleState.Failed)
        val running = failed.copy(state = ModuleState.Running)
        assertEquals(2, Badges.admin(listOf(failed, running), listOf(ModuleAlert("a", since = now))))
    }

    // Releases

    private fun release(state: ReleaseState, update: Boolean, installed: ReleaseRef, latest: ReleaseRef?) =
        ModuleRelease(module = "school", state = state, update = update, installed = installed, latest = latest)

    @Test
    fun theUpdateRowFollowsTheReleaseCheck() {
        val installed = ReleaseRef(commit = "a".repeat(40), tag = "v1.0.0")
        val latest = ReleaseRef(commit = "b".repeat(40), tag = "v1.1.0", url = "https://example.com/r")
        assertEquals(UpdateLook.Plain, UpdateLook.of(null))
        assertEquals(UpdateLook.Plain, UpdateLook.of(release(ReleaseState.Unknown, false, installed, null)))
        assertEquals(
            UpdateLook.Update(from = "v1.0.0", to = "v1.1.0", url = "https://example.com/r"),
            UpdateLook.of(release(ReleaseState.Update, true, installed, latest)),
        )
        assertEquals(
            UpdateLook.Latest(tag = "v1.0.0", commit = "aaaaaaa"),
            UpdateLook.of(release(ReleaseState.Latest, false, installed, installed)),
        )
        // A release page that is not https is dropped; an untagged version is named by its commit.
        val odd = ReleaseRef(commit = "c".repeat(40), url = "javascript:alert(1)")
        assertEquals(
            UpdateLook.Update(from = "ddddddd", to = "ccccccc", url = null),
            UpdateLook.of(release(ReleaseState.Update, true, ReleaseRef(commit = "d".repeat(40)), odd)),
        )
    }

    @Test
    fun anUpdatePlansTheTagOrTheBranch() {
        val tagged = release(ReleaseState.Update, true, ReleaseRef(commit = "a"), ReleaseRef(commit = "b", tag = "v2.0.0"))
        val branch = release(ReleaseState.NoReleases, true, ReleaseRef(commit = "a"), ReleaseRef(commit = "b", branch = "main"))
        assertEquals("v2.0.0", updateRef(tagged))
        assertEquals("main", updateRef(branch))
        assertNull(updateRef(release(ReleaseState.Unknown, false, ReleaseRef(commit = "a"), null)))
        assertNull(updateRef(null))
    }

    @Test
    fun aPlanOfTheRunningCommitIsInstalledUnlessTheModuleRunsFromAFolder() {
        val running = module(ModuleState.Running, commit = "abc")
        assertTrue(planIsInstalled("abc", running))
        assertFalse(planIsInstalled("abd", running))
        assertFalse(planIsInstalled("", running))
        assertFalse(planIsInstalled("abc", null))
        assertFalse(planIsInstalled("abc", running.copy(path = "app")))
    }

    @Test
    fun commitsAreAbbreviatedTheWebsWay() {
        val commit = "0123456789abcdef0123456789abcdef01234567"
        assertEquals("0123456", abbrevCommit(commit))
        assertEquals("0123456789ab", shortCommit(commit))
    }

    @Test
    fun onlyHttpsLinksOpen() {
        assertEquals("https://example.com/r", webUrl("https://example.com/r"))
        assertNull(webUrl("http://example.com/r"))
        assertNull(webUrl("javascript:alert(1)"))
        assertNull(webUrl("https://"))
        assertNull(webUrl("https://exa mple.com"))
    }

    // Repositories

    @Test
    fun aRepoIsWrittenInTheDeployersForm() {
        val cases = listOf(
            "owner/repo" to "github.com/owner/repo",
            "github.com/owner/repo" to "github.com/owner/repo",
            "https://github.com/owner/repo.git" to "github.com/owner/repo",
            "  owner/re.po/ " to "github.com/owner/re.po",
            "https://github.com/owner/repo/" to "github.com/owner/repo",
        )
        for ((raw, expected) in cases) assertEquals(raw, expected, RepoInput.normalize(raw))
    }

    @Test
    fun aRepoThatIsNotGitHubIsRefused() {
        for (raw in listOf("", "owner", "owner/repo/extra", "http://example.com/owner/repo", "owner/re po", "https://gitlab.com/a/b")) {
            assertNull(raw, RepoInput.normalize(raw))
        }
    }

    @Test
    fun onlyAGitHubRepoHasAPage() {
        assertEquals("https://github.com/example/school-module", RepoInput.githubUrl("github.com/example/school-module"))
        assertNull(RepoInput.githubUrl("gitlab.com/example/x"))
        assertNull(RepoInput.githubUrl("github.com/example/x/y"))
    }

    // Jobs

    private fun job(state: JobState, steps: List<Pair<String, JobState>>) = DeployerJob(
        id = "job_1", module = "school", kind = "deploy", state = state,
        steps = steps.map { JobStep(it.first, it.second) }, startedAt = now,
    )

    @Test
    fun aRunningJobRunsItsFirstPendingStepWhenNoneSaysRunning() {
        val rows = job(JobState.Running, listOf("fetch" to JobState.Succeeded, "build" to JobState.Queued, "swap" to JobState.Queued)).stepRows
        assertEquals(listOf(StepLook.Done, StepLook.Running, StepLook.Pending), rows.map { it.look })
    }

    @Test
    fun aFailedJobFailsAtItsFirstUnfinishedStepAndLeavesTheRestPending() {
        val rows = job(JobState.Failed, listOf("fetch" to JobState.Succeeded, "build" to JobState.Queued, "swap" to JobState.Queued)).stepRows
        assertEquals(listOf(StepLook.Done, StepLook.Failed, StepLook.Pending), rows.map { it.look })
        val named = job(JobState.Failed, listOf("fetch" to JobState.Succeeded, "build" to JobState.Succeeded, "swap" to JobState.Failed)).stepRows
        assertEquals(listOf(StepLook.Done, StepLook.Done, StepLook.Failed), named.map { it.look })
    }

    @Test
    fun aSucceededJobIsDoneAndFreeFormStepWordsCountAsDone() {
        assertEquals(
            listOf(StepLook.Done, StepLook.Done),
            job(JobState.Succeeded, listOf("fetch" to JobState.Queued, "build" to JobState.Running)).stepRows.map { it.look },
        )
        assertEquals(
            listOf(StepLook.Done, StepLook.Done, StepLook.Running),
            job(
                JobState.Running,
                listOf("a" to JobState.Other("skipped"), "b" to JobState.Other("ok"), "c" to JobState.Other("weird")),
            ).stepRows.map { it.look },
        )
    }

    @Test
    fun stepNamesAreWordsOrHumanised() {
        val words = { id: Int -> "#$id" }
        assertEquals("#${R.string.job_step_fetch}", humanStepName("fetch", words))
        assertEquals("Pull images", humanStepName("pull_images", words))
        assertEquals("Wait for db", humanStepName("wait-for-db", words))
        assertEquals(JobKind.Deploy, JobKind.of("nonsense"))
        assertEquals(JobKind.Wipe, JobKind.of("wipe"))
    }

    // State, allowlist

    @Test
    fun aModuleIsRunningWhileItRunsOrDeploys() {
        assertTrue(ModuleState.Running.isRunning && ModuleState.Deploying.isRunning)
        assertFalse(ModuleState.Stopped.isRunning || ModuleState.Failed.isRunning)
    }

    @Test
    fun aModuleStateTheAppDoesNotKnowReadsAsStopped() {
        assertEquals(R.string.module_state_stopped, ModuleState.Other("paused").words)
        assertEquals(R.string.module_state_failed, ModuleState.Failed.words)
    }

    @Test
    fun anAllowlistEntryHasItsRefsAndAWildcardMark() {
        val plain = AllowEntry("github.com/example/hello")
        assertTrue(plain.repo == "github.com/example/hello" && plain.refs.isEmpty() && !plain.wildcard)
        assertEquals(listOf("main", "stable"), AllowEntry("github.com/example/school@main, stable").refs)
        assertTrue(AllowEntry("github.com/example/*@main").wildcard)
    }

    @Test
    fun aNameIsQuotedInTheLanguagesOwnQuotes() {
        val expected = mapOf(
            "en" to "“School”",
            "uk" to "«School»",
            "es" to "«School»",
            "it" to "«School»",
            "fr" to "«\u202FSchool\u202F»",
            "de" to "„School“",
            "pl" to "„School”",
            "nl" to "„School”",
            "ar" to "«School»",
            "ar-AE" to "«School»",
            "tr" to "“School”",
            "tr-TR" to "“School”",
            "pt" to "«School»",
            "pt-PT" to "«School»",
            "pt-BR" to "“School”",
            "zh" to "“School”",
            "zh-Hans" to "“School”",
            "zh-CN" to "“School”",
            "zh-Hant" to "「School」",
            "zh-TW" to "「School」",
            "zh-HK" to "「School」",
            "zh-MO" to "「School」",
        )
        for ((tag, quotes) in expected) {
            assertEquals(tag, quotes, quoted("School", Locale.forLanguageTag(tag)))
        }
    }

    @Test
    fun aSecretNameIsCapitalsDigitsAndUnderscoresButNeverTheHubsOwn() {
        assertTrue(SecretName.isValid("API_TOKEN") && SecretName.isValid("A1"))
        assertTrue(!SecretName.isValid("api") && !SecretName.isValid("1A") && !SecretName.isValid("A-B"))
        assertTrue(!SecretName.isValid("HUB_KEK") && !SecretName.isValid("HUB_DB_URL"))
        assertFalse(SecretName.isValid("A".repeat(65)))
    }

    @Test
    fun aSecretNameHasAtMostSixtyFourCharactersAndNothingAroundThem() {
        assertTrue(SecretName.isValid("A"))
        assertTrue(SecretName.isValid("A".repeat(64)))
        assertTrue(SecretName.isValid("A_"))
        // Only the hub's own two names are reserved, not what starts like them.
        assertTrue(SecretName.isValid("HUB_KEK_2") && SecretName.isValid("HUB_DB_URL_OLD") && SecretName.isValid("HUB_"))
        listOf("", "_A", "9", " API", "API ", "API\n", "API TOKEN", "API.TOKEN", "ÄPI", "АРІ", "Api").forEach {
            assertFalse("«$it»", SecretName.isValid(it))
        }
    }
}
