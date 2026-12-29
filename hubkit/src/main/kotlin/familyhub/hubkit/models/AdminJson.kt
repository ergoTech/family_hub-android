package familyhub.hubkit.models

import familyhub.hubkit.client.HubJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant

/**
 * Reads and writes the models of `/api/admin/...` by the rules of the Swift `Codable` models
 * (`fh:ios/HubKit/Sources/HubKit/Models/AdminModels.swift`, `AccountModels.swift`, family-hub v1.11.0), for the reasons
 * [AccountJson] gives: a list Go may send as `null` reads as empty, a state of a newer contract is `Other`, a required
 * key that is missing, `null` or of another type is an error. The writers give the snapshot's copy of an answer (read
 * back by the same readers) and the bodies of the requests.
 */
internal object AdminJson {
    // Readers

    fun visibility(e: JsonElement): ModuleVisibility {
        val o = e.obj()
        return ModuleVisibility(all = o.required("all").bool(), accounts = o.list("accounts") { it.str() })
    }

    fun module(e: JsonElement): AdminModule {
        val o = e.obj()
        return AdminModule(
            id = o.string("id"),
            name = o.string("name"),
            version = o.string("version"),
            repo = o.string("repo"),
            path = o.optional("path")?.str() ?: "",
            commit = o.string("commit"),
            tag = o.optional("tag")?.str(),
            state = ModuleState.fromWire(o.string("state")),
            deployedAt = o.required("deployed_at").time(),
            visibility = visibility(o.required("visibility")),
            enabledIn = o.count("enabled_in"),
            secrets = o.list("secrets") { it.str() },
            title = o.optional("title")?.obj()?.mapValues { it.value.str() } ?: emptyMap(),
            workers = o.optional("workers")?.bool() ?: false,
        )
    }

    fun kept(e: JsonElement): KeptModule {
        val o = e.obj()
        return KeptModule(id = o.string("id"), keptIn = o.required("kept_in").int())
    }

    private fun releaseRef(e: JsonElement): ReleaseRef {
        val o = e.obj()
        return ReleaseRef(
            commit = o.string("commit"),
            tag = o.optional("tag")?.str(),
            version = o.optional("version")?.str(),
            branch = o.optional("branch")?.str(),
            url = o.optional("url")?.str(),
        )
    }

    fun release(e: JsonElement): ModuleRelease {
        val o = e.obj()
        return ModuleRelease(
            module = o.string("module"),
            state = ReleaseState.fromWire(o.string("state")),
            update = o.required("update").bool(),
            installed = releaseRef(o.required("installed")),
            latest = o.optional("latest")?.let(::releaseRef),
            message = o.optional("message")?.str(),
            checkedAt = o.optional("checked_at")?.time(),
        )
    }

    private fun jobStep(e: JsonElement): JobStep {
        val o = e.obj()
        return JobStep(
            name = o.string("name"),
            state = JobState.fromWire(o.string("state")),
            detail = o.optional("detail")?.str(),
        )
    }

    fun job(e: JsonElement): DeployerJob {
        val o = e.obj()
        return DeployerJob(
            id = o.string("id"),
            module = o.string("module"),
            kind = o.string("kind"),
            state = JobState.fromWire(o.string("state")),
            steps = o.list("steps", ::jobStep),
            logTail = o.optional("log_tail")?.str() ?: "",
            startedAt = o.required("started_at").time(),
            finishedAt = o.optional("finished_at")?.time(),
        )
    }

    private fun tool(e: JsonElement): ManifestTool {
        val o = e.obj()
        return ManifestTool(
            name = o.string("name"),
            title = o.string("title"),
            description = o.optional("description")?.str(),
            access = o.string("access"),
        )
    }

    private fun setupField(e: JsonElement): ManifestSetupField {
        val o = e.obj()
        return ManifestSetupField(
            key = o.string("key"),
            label = ModuleJson.localizedText(o.required("label")),
            type = SetupFieldType.fromWire(o.string("type")),
            required = o.optional("required")?.bool() ?: false,
            step = o.optional("step")?.str(),
        )
    }

    private fun http(e: JsonElement): ModuleManifest.Http {
        val o = e.obj()
        return ModuleManifest.Http(port = o.required("port").int(), health = o.string("health"), mcp = o.string("mcp"))
    }

    private fun storage(e: JsonElement): ModuleManifest.Storage {
        val o = e.obj()
        return ModuleManifest.Storage(volume = o.required("volume").bool(), database = o.optional("database")?.str())
    }

    private fun process(e: JsonElement): ModuleManifest.ProcessSpec =
        ModuleManifest.ProcessSpec(e.obj().required("command").arr().map { it.str() })

    private fun limits(e: JsonElement): ModuleManifest.Limits {
        val o = e.obj()
        return ModuleManifest.Limits(
            memory = o.optional("memory")?.str(),
            cpus = o.optional("cpus")?.let { (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.doubleOrNull ?: throw notNumber() },
            pids = o.optional("pids")?.int(),
        )
    }

    fun manifest(e: JsonElement): ModuleManifest {
        val o = e.obj()
        return ModuleManifest(
            contract = o.optional("contract")?.int() ?: 0,
            id = o.optional("id")?.str() ?: "",
            name = o.optional("name")?.str() ?: "",
            description = o.optional("description")?.str() ?: "",
            version = o.optional("version")?.str() ?: "",
            http = o.optional("http")?.let(::http) ?: ModuleManifest.Http(port = 0, health = "", mcp = ""),
            tools = o.list("tools", ::tool),
            processes = o.optional("processes")?.obj()?.mapValues { process(it.value) } ?: emptyMap(),
            storage = o.optional("storage")?.let(::storage) ?: ModuleManifest.Storage(volume = false),
            egress = o.list("egress") { it.str() },
            setup = o.list("setup", ::setupField),
            setupScope = o.optional("setup_scope")?.let(::setupScope) ?: SetupScope.Account,
            setupSteps = o.list("setup_steps", ModuleJson::setupStep),
            setupErrors = o.optional("setup_errors")?.obj()?.mapValues { ModuleJson.localizedText(it.value) } ?: emptyMap(),
            personDelete = o.optional("person_delete")?.bool() ?: false,
            secrets = o.list("secrets") { it.str() },
            limits = o.optional("limits")?.let(::limits),
        )
    }

    private fun setupScope(e: JsonElement): SetupScope = when (e.str()) {
        "account" -> SetupScope.Account
        "person" -> SetupScope.Person
        else -> throw SerializationException("an unknown setup scope")
    }

    private fun problem(e: JsonElement): PlanProblem {
        val o = e.obj()
        return PlanProblem(code = o.string("code"), message = o.string("message"), fatal = o.required("fatal").bool())
    }

    fun plan(e: JsonElement): PlanResponse {
        val o = e.obj()
        return PlanResponse(
            allowed = o.required("allowed").bool(),
            commit = o.optional("commit")?.str() ?: "",
            tag = o.optional("tag")?.str(),
            manifest = manifest(o.required("manifest")),
            problems = o.list("problems", ::problem),
        )
    }

    fun allowlist(e: JsonElement): Allowlist = Allowlist(e.obj().list("patterns") { it.str() })

    fun alert(e: JsonElement): ModuleAlert {
        val o = e.obj()
        return ModuleAlert(
            module = o.string("module"),
            account = o.optional("account")?.str(),
            since = o.required("since").time(),
        )
    }

    fun telegram(e: JsonElement): TelegramSettings {
        val o = e.obj()
        return TelegramSettings(
            chatId = o.optional("chat_id")?.str() ?: "",
            tokenSet = o.optional("token_set")?.bool() ?: false,
            watched = o.list("watched") { it.str() },
        )
    }

    private fun owner(e: JsonElement): AdminOwner {
        val o = e.obj()
        return AdminOwner(id = o.string("id"), name = o.string("name"), recovery = AccountJson.recovery(o))
    }

    fun account(e: JsonElement): AdminAccount {
        val o = e.obj()
        return AdminAccount(
            id = o.string("id"),
            name = o.string("name"),
            members = o.count("members"),
            modules = o.count("modules"),
            createdAt = o.required("created_at").time(),
            owners = o.optional("owners")?.arr()?.map(::owner),
        )
    }

    fun created(e: JsonElement): AdminAccountCreated {
        val o = e.obj()
        val account = o.required("account").obj()
        val invite = o.required("invite").obj()
        return AdminAccountCreated(
            account = AccountRef(id = account.string("id"), name = account.string("name")),
            invite = AdminAccountCreated.Invite(url = invite.string("url"), expiresAt = invite.required("expires_at").time()),
        )
    }

    /** A list Go may send as `null`: empty. */
    fun <T> list(root: JsonElement, item: (JsonElement) -> T): List<T> =
        if (root is JsonNull) emptyList() else root.arr().map(item)

    // Writers (the snapshot's copy of an answer, and the requests' bodies)

    private fun text(value: String): JsonPrimitive = JsonPrimitive(value)

    private fun time(value: Instant): JsonPrimitive = JsonPrimitive(HubJson.formatTime(value))

    private fun strings(values: List<String>): JsonArray = JsonArray(values.map(::text))

    fun writeVisibility(v: ModuleVisibility): JsonObject =
        JsonObject(mapOf("all" to JsonPrimitive(v.all), "accounts" to strings(v.accounts)))

    fun writeModule(m: AdminModule): JsonObject = JsonObject(
        buildMap {
            put("id", text(m.id))
            put("name", text(m.name))
            put("version", text(m.version))
            put("repo", text(m.repo))
            put("path", text(m.path))
            put("commit", text(m.commit))
            m.tag?.let { put("tag", text(it)) }
            put("state", text(m.state.wire))
            put("deployed_at", time(m.deployedAt))
            put("visibility", writeVisibility(m.visibility))
            put("enabled_in", JsonPrimitive(m.enabledIn))
            put("secrets", strings(m.secrets))
            if (m.title.isNotEmpty()) put("title", JsonObject(m.title.mapValues { text(it.value) }))
            if (m.workers) put("workers", JsonPrimitive(true))
        },
    )

    fun writeKept(k: KeptModule): JsonObject = JsonObject(mapOf("id" to text(k.id), "kept_in" to JsonPrimitive(k.keptIn)))

    fun writeAlert(a: ModuleAlert): JsonObject = JsonObject(
        buildMap {
            put("module", text(a.module))
            a.account?.let { put("account", text(it)) }
            put("since", time(a.since))
        },
    )

    fun writeAllowlist(a: Allowlist): JsonObject = JsonObject(mapOf("patterns" to strings(a.patterns)))

    fun writeAccount(a: AdminAccount): JsonObject = JsonObject(
        buildMap {
            put("id", text(a.id))
            put("name", text(a.name))
            put("members", JsonPrimitive(a.members))
            put("modules", JsonPrimitive(a.modules))
            put("created_at", time(a.createdAt))
            a.owners?.let { owners -> put("owners", JsonArray(owners.map(::writeOwner))) }
        },
    )

    private fun writeOwner(o: AdminOwner): JsonObject = JsonObject(
        buildMap {
            put("id", text(o.id))
            put("name", text(o.name))
            when (val r = o.recovery) {
                RecoveryState.NotAllowed -> Unit
                is RecoveryState.Allowed -> put("recovery", r.link?.let(AccountJson::writeRecoveryLink) ?: JsonNull)
            }
        },
    )

    fun planBody(r: PlanRequest): JsonObject =
        JsonObject(mapOf("repo" to text(r.repo), "ref" to text(r.ref), "path" to text(r.path)))

    fun deployBody(r: DeployRequest): JsonObject = JsonObject(
        buildMap {
            put("repo", text(r.repo))
            put("commit", text(r.commit))
            r.tag?.let { put("tag", text(it)) }
            put("path", text(r.path))
            r.secrets?.let { secrets -> put("secrets", JsonObject(secrets.mapValues { text(it.value) })) }
        },
    )

    fun telegramBody(u: TelegramUpdate): JsonObject = JsonObject(
        buildMap {
            u.chatId?.let { put("chat_id", text(it)) }
            u.token?.let { put("token", text(it)) }
            u.watched?.let { put("watched", strings(it)) }
        },
    )

    // Reading helpers

    private fun JsonObject.count(key: String): Int {
        val e = optional(key) ?: return 0
        // A count the hub sends either as a number or as the list itself.
        return if (e is JsonArray) e.size else e.int()
    }
}

// The answers, as the readers of the client's calls.

internal object AdminModulesJson : WireStrategy<List<AdminModule>>("familyhub.AdminModules") {
    override fun read(root: JsonElement) = AdminJson.list(root, AdminJson::module)
}

internal object AdminModuleJson : WireStrategy<AdminModule>("familyhub.AdminModule") {
    override fun read(root: JsonElement) = AdminJson.module(root)
}

internal object KeptModulesJson : WireStrategy<List<KeptModule>>("familyhub.KeptModules") {
    override fun read(root: JsonElement) = AdminJson.list(root, AdminJson::kept)
}

internal object ModuleReleaseJson : WireStrategy<ModuleRelease>("familyhub.ModuleRelease") {
    override fun read(root: JsonElement) = AdminJson.release(root)
}

internal object PlanResponseJson : WireStrategy<PlanResponse>("familyhub.PlanResponse") {
    override fun read(root: JsonElement) = AdminJson.plan(root)
}

internal object DeployerJobJson : WireStrategy<DeployerJob>("familyhub.DeployerJob") {
    override fun read(root: JsonElement) = AdminJson.job(root)
}

internal object AllowlistJson : WireStrategy<Allowlist>("familyhub.Allowlist") {
    override fun read(root: JsonElement) = AdminJson.allowlist(root)
}

internal object ModuleAlertsJson : WireStrategy<List<ModuleAlert>>("familyhub.ModuleAlerts") {
    override fun read(root: JsonElement) = AdminJson.list(root, AdminJson::alert)
}

internal object TelegramSettingsJson : WireStrategy<TelegramSettings>("familyhub.TelegramSettings") {
    override fun read(root: JsonElement) = AdminJson.telegram(root)
}

internal object AdminAccountsJson : WireStrategy<List<AdminAccount>>("familyhub.AdminAccounts") {
    override fun read(root: JsonElement) = AdminJson.list(root, AdminJson::account)
}

internal object AdminAccountCreatedJson : WireStrategy<AdminAccountCreated>("familyhub.AdminAccountCreated") {
    override fun read(root: JsonElement) = AdminJson.created(root)
}
