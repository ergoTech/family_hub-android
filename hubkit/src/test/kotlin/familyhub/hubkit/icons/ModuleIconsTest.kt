package familyhub.hubkit.icons

import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.CreatedLink
import familyhub.hubkit.models.CreatedRecoveryLink
import familyhub.hubkit.models.DeviceLink
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleStatus
import familyhub.hubkit.models.Passkey
import familyhub.hubkit.models.SessionInfo
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.models.StepUp
import familyhub.hubkit.models.TokenInfo
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** `moduleIconsFromAHub` of `IconTests.swift` (family-hub v1.11.0), over a hub that answers what it is told. */
class ModuleIconsTest {
    private val school = TestPngs.school
    private val schoolHash = "98f7e2d3ca0c09d2"

    /** A hub that has icons only; counts the downloads. */
    private class IconHub(
        private val hashes: Map<String, String>,
        private val bytes: (String) -> ByteArray,
    ) : HubApi {
        val downloads = mutableListOf<Pair<String, String>>()

        override suspend fun moduleIcons() = hashes

        override suspend fun moduleIcon(id: String, hash: String): ByteArray {
            downloads += id to hash
            return bytes(id)
        }

        override suspend fun discovery(): DiscoveryFetch = error("not used")
        override suspend fun tokenInfo(token: String): TokenInfo = error("not used")
        override suspend fun registerBegin(token: String, name: String?, accountName: String?): WebAuthnOptions =
            error("not used")
        override suspend fun registerFinish(credential: ByteArray): SignedIn = error("not used")
        override suspend fun loginBegin(): WebAuthnOptions = error("not used")
        override suspend fun loginFinish(credential: ByteArray): SignedIn = error("not used")
        override suspend fun stepUpBegin(): WebAuthnOptions = error("not used")
        override suspend fun stepUpFinish(credential: ByteArray): StepUp = error("not used")
        override suspend fun logout() = error("not used")
        override suspend fun me(): Me = error("not used")
        override suspend fun account(): Account = error("not used")
        override suspend fun deleteInvite(id: String) = error("not used")
        override suspend fun acknowledgeRecoveryNotice() = error("not used")
        override suspend fun createInvite(name: String): CreatedLink = error("not used")
        override suspend fun removeMember(id: String) = error("not used")
        override suspend fun createMemberRecovery(personId: String): CreatedRecoveryLink = error("not used")
        override suspend fun deleteMemberRecovery(personId: String) = error("not used")
        override suspend fun createOwnerRecovery(personId: String): CreatedRecoveryLink = error("not used")
        override suspend fun deleteOwnerRecovery(personId: String) = error("not used")
        override suspend fun connections(): List<AccountConnection> = error("not used")
        override suspend fun revokeConnection(id: String) = error("not used")
        override suspend fun passkeys(): List<Passkey> = error("not used")
        override suspend fun passkeyBegin(): WebAuthnOptions = error("not used")
        override suspend fun passkeyFinish(credential: ByteArray, name: String?): Passkey = error("not used")
        override suspend fun renamePasskey(id: String, name: String): Passkey = error("not used")
        override suspend fun deletePasskey(id: String) = error("not used")
        override suspend fun deviceLinks(): List<DeviceLink> = error("not used")
        override suspend fun createDeviceLink(): CreatedLink = error("not used")
        override suspend fun deleteDeviceLink(id: String) = error("not used")
        override suspend fun sessions(): List<SessionInfo> = error("not used")
        override suspend fun setModuleEnabled(id: String, enabled: Boolean) = error("not used")
        override suspend fun setModuleAccess(id: String, access: ModuleAccess): ModuleAccess = error("not used")
        override suspend fun setup(moduleId: String): SetupState = error("not used")
        override suspend fun putSetup(moduleId: String, values: Map<String, String>): SetupState = error("not used")
        override suspend fun moduleStatus(id: String): ModuleStatus = error("not used")
    }

    @Test
    fun hashesLeaveOutTheMalformedOnes() = runBlocking {
        val hub = IconHub(mapOf("school" to schoolHash, "bad" to "xyz", "upper" to "98F7E2D3CA0C09D2")) { school }
        assertEquals(mapOf("school" to schoolHash), ModuleIcons(hub, IconCache(null)).hashes())
    }

    @Test
    fun anIconIsFetchedCheckedCachedAndNotFetchedAgain() = runBlocking {
        val hub = IconHub(mapOf("school" to schoolHash)) { school }
        val icons = ModuleIcons(hub, IconCache(null))
        assertArrayEquals(school, icons.icon("school", schoolHash))
        assertArrayEquals(school, icons.icon("school", schoolHash))
        assertEquals(1, hub.downloads.size)
    }

    @Test
    fun aHashThatDoesNotMatchTheBytesIsRefusedAndNotAskedAgain() = runBlocking {
        val hub = IconHub(emptyMap()) { school }
        val icons = ModuleIcons(hub, IconCache(null))
        assertNull(icons.icon("school", "0123456789abcdef"))
        assertNull(icons.icon("school", "0123456789abcdef"))
        assertEquals(1, hub.downloads.size)
    }

    @Test
    fun anIconThatFailsTheCheckIsRefused() = runBlocking {
        val bad = ByteArray(50) { 1 }
        val hub = IconHub(emptyMap()) { bad }
        assertNull(ModuleIcons(hub, IconCache(null)).icon("school", PngCheck.hash(bad)))
    }

    @Test
    fun aMalformedHashIsNotEvenAsked() = runBlocking {
        val hub = IconHub(emptyMap()) { school }
        assertNull(ModuleIcons(hub, IconCache(null)).icon("photos", "not-a-hash"))
        assertEquals(0, hub.downloads.size)
    }

    @Test
    fun aFailureOfTheFetchComesThrough() {
        val hub = IconHub(emptyMap()) { throw HubError(HubErrorCode.Offline) }
        val e = runCatching { runBlocking { ModuleIcons(hub, IconCache(null)).icon("photos", "1111111111111111") } }
            .exceptionOrNull()
        assertEquals(HubErrorCode.Offline, (e as HubError).code)
    }
}
