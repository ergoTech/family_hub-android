package familyhub.app.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.ModuleVisibility
import kotlinx.coroutines.CancellationException
import java.util.Locale

/** One row of the free-form secrets form. */
data class SecretRow(val name: String = "", val value: String = "")

/** A job the module's page started, with the module's name as it was then (a removal takes the module away). */
data class ModuleJob(val job: DeployerJob, val moduleName: String)

/** What lies over the module's page: A7, A8 or A9. */
enum class ModuleSheet { Visibility, Secrets, Remove }

/**
 * The state of A6 and its sheets A7–A9, away from the view so it can be tested (the `@State` of `ModuleView`,
 * `VisibilitySheet`, `SecretsSheet` and `RemoveSheet` in `fh:ios/FamilyHub/UI/Admin/AdminModulePage.swift`, family-hub
 * v1.16.0). Read and changed on the main thread; Compose observes its fields.
 *
 * The page keeps it in [ActiveHub.kept], so a rotation loses neither an open sheet nor what was typed in it. Secrets
 * live only here, in memory, and are dropped with their sheet.
 */
@Stable
class ModulePageModel(val id: String, private val hub: ActiveHub, private val store: AdminStore) {
    /** The installed module; null while unread, or once it is gone. */
    val module: AdminModule? get() = store.module(id)

    /** The action that waits for «yes». */
    var confirming: AdminStore.Action? by mutableStateOf(null)

    var sheet: ModuleSheet? by mutableStateOf(null)
        private set

    /** A write is on its way: the page takes no second one. */
    var busy: Boolean by mutableStateOf(false)
        private set

    /** «Check again» is reading the repo. */
    var checking: Boolean by mutableStateOf(false)
        private set

    /** A write the hub refused. */
    var error: Throwable? by mutableStateOf(null)

    /** The job over the page; closing its sheet never stops the job. */
    var job: ModuleJob? by mutableStateOf(null)

    /** The module's name once it was removed: the page says so and leaves. */
    var removed: String? by mutableStateOf(null)
        private set

    /** Words for the page's snackbar. */
    @get:StringRes
    var flash: Int? by mutableStateOf(null)

    /** The sessions of a module that declares workers. */
    val sessions = WorkersModel(id, hub) { flash = it }

    // A7

    var visibleToAll: Boolean by mutableStateOf(false)

    var chosen: Set<String> by mutableStateOf(emptySet())
        private set

    /** Without the families read, a list of them cannot be saved: it would hide the module from everyone. */
    val canSaveVisibility: Boolean get() = visibleToAll || store.accounts != null

    // A8

    /** What was typed for the names the module's manifest declares. */
    var secretValues: Map<String, String> by mutableStateOf(emptyMap())

    /** The free-form rows of a module that declares no secrets. */
    var secretRows: List<SecretRow> by mutableStateOf(listOf(SecretRow()))
        private set

    var secretNameInvalid: Boolean by mutableStateOf(false)
        private set

    // A9

    /** Keep or erase the data; nothing until the person picks: the deployer needs an explicit choice. */
    var wipe: Boolean? by mutableStateOf(null)

    // Sheets

    fun openVisibility() {
        val visibility = module?.visibility ?: return
        visibleToAll = visibility.all
        chosen = visibility.accounts.toSet()
        sheet = ModuleSheet.Visibility
    }

    fun openSecrets() {
        clearSecrets()
        sheet = ModuleSheet.Secrets
    }

    fun openRemove() {
        wipe = null
        sheet = ModuleSheet.Remove
    }

    /** The person closes the sheet; not while its write is on its way. */
    fun dismissSheet() {
        if (!busy) closeSheet()
    }

    private fun closeSheet() {
        sheet = null
        clearSecrets()
    }

    private fun clearSecrets() {
        secretValues = emptyMap()
        secretRows = listOf(SecretRow())
        secretNameInvalid = false
    }

    fun toggle(account: String) {
        chosen = if (account in chosen) chosen - account else chosen + account
    }

    /** A name is typed in capitals, whatever the keyboard sends. */
    fun editSecretRow(index: Int, row: SecretRow) {
        val typed = row.copy(name = row.name.uppercase(Locale.ROOT))
        secretRows = secretRows.mapIndexed { i, old -> if (i == index) typed else old }
        secretNameInvalid = false
    }

    fun addSecretRow() {
        secretRows = secretRows + SecretRow()
    }

    // Writes

    /** Start, stop or roll back, after the person's «yes»: step-up, then the job. */
    suspend fun run(action: AdminStore.Action) {
        val module = module ?: return
        write { job = ModuleJob(store.run(action, module), module.name) }
    }

    /** A9: removes the module with the picked choice; with no choice it does nothing. */
    suspend fun remove() {
        val module = module ?: return
        val choice = wipe ?: return
        if (busy) return
        closeSheet()
        write {
            val started = store.remove(module, choice)
            if (started != null) {
                job = ModuleJob(started, module.name)
            } else {
                store.jobEnded()
                removed(module.name)
            }
        }
    }

    /** The module is gone: the page leaves. */
    fun removed(name: String) {
        removed = name
    }

    suspend fun saveVisibility() {
        val module = module ?: return
        if (!canSaveVisibility) return
        val accounts = if (visibleToAll) emptyList() else store.accounts.orEmpty().map { it.id }.filter { it in chosen }
        write {
            store.setVisibility(module, ModuleVisibility(visibleToAll, accounts))
            closeSheet()
            flash = R.string.common_saved
        }
    }

    /** A8: sends the filled fields only; with none there is nothing to save. */
    suspend fun saveSecrets() {
        val module = module ?: return
        if (busy) return
        secretNameInvalid = false
        val values = LinkedHashMap<String, String>()
        if (module.secrets.isEmpty()) {
            for (row in secretRows) {
                if (row.name.isEmpty() && row.value.isEmpty()) continue
                if (!SecretName.isValid(row.name)) {
                    secretNameInvalid = true
                    return
                }
                if (row.value.isNotEmpty()) values[row.name] = row.value
            }
        } else {
            module.secrets.forEach { name -> secretValues[name]?.takeIf { it.isNotEmpty() }?.let { values[name] = it } }
        }
        if (values.isEmpty()) {
            closeSheet()
            return
        }
        write {
            store.saveSecrets(module, values)
            closeSheet()
            flash = R.string.secrets_saved
        }
    }

    /** «Check again»: the deployer reads the repo. */
    suspend fun checkAgain() {
        if (checking) return
        checking = true
        try {
            store.refreshRelease(id, refresh = true)
        } catch (_: ActionDroppedException) {
            // The session ended or another hub took over.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
        } finally {
            checking = false
        }
    }

    private suspend fun write(body: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        try {
            body()
        } catch (_: ActionDroppedException) {
            // A cancelled prompt: the page says nothing.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
        } finally {
            busy = false
        }
    }
}
