package familyhub.hubkit.icons

import familyhub.hubkit.auth.AppConnectToken
import familyhub.hubkit.auth.KeyAttestation
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.confirm.ConfirmDocument
import familyhub.hubkit.confirm.PendingConfirm
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.AdminWorkers
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminAccountCreated
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.Allowlist
import familyhub.hubkit.models.AuditEntry
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.CreatedLink
import familyhub.hubkit.models.CreatedRecoveryLink
import familyhub.hubkit.models.DeviceLink
import familyhub.hubkit.models.DeviceRegistered
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.models.DeployRequest
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.KeptModule
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleDataChoice
import familyhub.hubkit.models.ModuleRelease
import familyhub.hubkit.models.ModuleStatus
import familyhub.hubkit.models.NotifySettings
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.Passkey
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.models.PlanResponse
import familyhub.hubkit.models.SessionInfo
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.models.StepUp
import familyhub.hubkit.models.TelegramSettings
import familyhub.hubkit.models.TelegramUpdate
import familyhub.hubkit.models.TokenInfo
import familyhub.hubkit.models.TunnelCheck
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelState
import familyhub.hubkit.models.WebAuthnOptions
import familyhub.hubkit.push.NotifyKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabPage
import familyhub.hubkit.tabs.TabPin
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

        override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest): ModuleForm =
            error("not used")
        override suspend fun submitForm(moduleId: String, formId: String, language: String, request: FormRequest): TabActionResult =
            error("not used")
        override suspend fun adminWorkers(moduleId: String): AdminWorkers = error("not used")
        override suspend fun setWorkerLimit(moduleId: String, limit: Int): AdminWorkers = error("not used")
        override suspend fun stopWorker(moduleId: String, id: String) = error("not used")
        override suspend fun pendingConfirms(): List<PendingConfirm> = error("not used")
        override suspend fun approveConfirm(id: String) = error("not used")
        override suspend fun denyConfirm(id: String) = error("not used")
        override suspend fun confirmDocument(id: String, device: String): ConfirmDocument = error("not used")
        override suspend fun tunnel(scope: TunnelScope): TunnelState = error("not used")
        override suspend fun uploadTunnelProfile(scope: TunnelScope, conf: String): TunnelState = error("not used")
        override suspend fun removeTunnel(scope: TunnelScope) = error("not used")
        override suspend fun setTunnelKillSwitch(scope: TunnelScope, on: Boolean): TunnelState = error("not used")
        override suspend fun setTunnelModule(scope: TunnelScope, moduleId: String, update: TunnelModuleUpdate): TunnelState =
            error("not used")
        override suspend fun checkTunnel(scope: TunnelScope): TunnelCheck = error("not used")
        override suspend fun removeBrokenTunnel(account: String) = error("not used")
        override suspend fun discovery(): DiscoveryFetch = error("not used")
        override suspend fun tokenInfo(token: String): TokenInfo = error("not used")

        override suspend fun exchangeAppConnect(code: String, verifier: String, attestation: KeyAttestation?): AppConnectToken =
            error("not used")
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
        override suspend fun notifySettings(): NotifySettings = error("not used")
        override suspend fun setNotify(moduleId: String, kind: NotifyKind, on: Boolean) = error("not used")
        override suspend fun setDeviceRing(deviceId: String, ring: Boolean) = error("not used")
        override suspend fun testDevice(deviceId: String, kind: NotifyKind) = error("not used")
        override suspend fun registerDevice(deviceId: String, registration: DeviceRegistration): DeviceRegistered = error("not used")
        override suspend fun deleteDevice(deviceId: String) = error("not used")
        override suspend fun deleteInvite(id: String) = error("not used")
        override suspend fun acknowledgeRecoveryNotice() = error("not used")
        override suspend fun setTabPin(moduleId: String, pinned: Boolean) = error("not used")
        override suspend fun tabPins(): List<TabPin> = error("not used")
        override suspend fun tab(moduleId: String, language: String): TabDocument = error("not used")
        override suspend fun tabPage(moduleId: String, language: String, section: String, row: String): TabPage = error("not used")
        override suspend fun openLive(moduleId: String, session: String): familyhub.hubkit.live.LiveConnection = error("not used")
        override suspend fun tabAction(moduleId: String, language: String, request: TabActionRequest): TabActionResult =
            error("not used")
        override suspend fun createInvite(name: String): CreatedLink = error("not used")
        override suspend fun removeMember(id: String) = error("not used")
        override suspend fun createMemberRecovery(personId: String): CreatedRecoveryLink = error("not used")
        override suspend fun deleteMemberRecovery(personId: String) = error("not used")
        override suspend fun createOwnerRecovery(personId: String): CreatedRecoveryLink = error("not used")
        override suspend fun deleteOwnerRecovery(personId: String) = error("not used")
        override suspend fun connections(): List<AccountConnection> = error("not used")
        override suspend fun revokeConnection(id: String) = error("not used")
        override suspend fun bundle(): BundleCard = error("not used")
        override suspend fun setBundle(modules: List<String>): BundleCard = error("not used")
        override suspend fun passkeys(): List<Passkey> = error("not used")
        override suspend fun passkeyBegin(): WebAuthnOptions = error("not used")
        override suspend fun passkeyFinish(credential: ByteArray, name: String?): Passkey = error("not used")
        override suspend fun renamePasskey(id: String, name: String): Passkey = error("not used")
        override suspend fun deletePasskey(id: String) = error("not used")
        override suspend fun deviceLinks(): List<DeviceLink> = error("not used")
        override suspend fun createDeviceLink(): CreatedLink = error("not used")
        override suspend fun deleteDeviceLink(id: String) = error("not used")
        override suspend fun sessions(): List<SessionInfo> = error("not used")
        override suspend fun deleteSession(id: String) = error("not used")
        override suspend fun revokeOtherSessions() = error("not used")
        override suspend fun accountAudit(before: String?, limit: Int): List<AuditEntry> = error("not used")
        override suspend fun adminAudit(before: String?, limit: Int): List<AuditEntry> = error("not used")
        override suspend fun deleteAccount(confirm: String) = error("not used")
        override suspend fun deleteMe(confirm: String) = error("not used")
        override suspend fun setModuleEnabled(id: String, enabled: Boolean) = error("not used")
        override suspend fun setModuleAccess(id: String, access: ModuleAccess): ModuleAccess = error("not used")
        override suspend fun setup(moduleId: String): SetupState = error("not used")
        override suspend fun putSetup(moduleId: String, values: Map<String, String>): SetupState = error("not used")
        override suspend fun moduleStatus(id: String): ModuleStatus = error("not used")
        override suspend fun adminAccounts(): List<AdminAccount> = error("not used")
        override suspend fun createAdminAccount(name: String, ownerName: String): AdminAccountCreated = error("not used")
        override suspend fun deleteAdminAccount(id: String, confirm: String) = error("not used")
        override suspend fun adminModules(): List<AdminModule> = error("not used")
        override suspend fun keptModules(): List<KeptModule> = error("not used")
        override suspend fun release(moduleId: String, refresh: Boolean): ModuleRelease = error("not used")
        override suspend fun plan(request: PlanRequest): PlanResponse = error("not used")
        override suspend fun deploy(moduleId: String, request: DeployRequest): DeployerJob = error("not used")
        override suspend fun rollback(moduleId: String): DeployerJob = error("not used")
        override suspend fun start(moduleId: String): DeployerJob = error("not used")
        override suspend fun stop(moduleId: String): DeployerJob = error("not used")
        override suspend fun removeModule(id: String, data: ModuleDataChoice, confirm: String?): DeployerJob? = error("not used")
        override suspend fun setSecrets(moduleId: String, values: Map<String, String>) = error("not used")
        override suspend fun setVisibility(moduleId: String, visibility: ModuleVisibility): AdminModule = error("not used")
        override suspend fun job(id: String): DeployerJob = error("not used")
        override suspend fun allowlist(): Allowlist = error("not used")
        override suspend fun alerts(): List<ModuleAlert> = error("not used")
        override suspend fun telegramSettings(): TelegramSettings = error("not used")
        override suspend fun updateTelegramSettings(update: TelegramUpdate): TelegramSettings = error("not used")
        override suspend fun testTelegram() = error("not used")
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
