package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.push.PushDeviceEntry
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The device key records in files, one JSON file per device entry named by its id: the counterpart of
 * `KeychainDeviceKeyStore` in `fh:ios/HubKit/Sources/HubKit/Confirm/DeviceKeys.swift` (family-hub v1.22.0). They hold
 * public keys, a proof and the name of the private keys in the key store, so they are not sealed.
 *
 * One store per [directory] (on Android in `noBackupFilesDir`: a backup would carry records whose keys stay behind).
 */
class FileDeviceKeyStore(private val directory: File) : DeviceKeyStore {
    private val lock = Any()

    override fun record(deviceId: String): DeviceKeyRecord? = synchronized(lock) {
        val file = file(deviceId) ?: return null
        val bytes = refusing { if (file.exists()) file.readBytes() else null } ?: return null
        decode(bytes)?.takeIf { it.deviceId == deviceId }
    }

    override fun save(record: DeviceKeyRecord): Unit = synchronized(lock) {
        val file = file(record.deviceId) ?: throw DeviceKeyException(DeviceKeyError.KEY_STORE)
        refusing {
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("no directory")
            val temp = File.createTempFile(file.name, ".tmp", directory)
            try {
                FileOutputStream(temp).use { out ->
                    out.write(encode(record))
                    out.fd.sync()
                }
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }
    }

    override fun delete(deviceId: String): Unit = synchronized(lock) {
        val file = file(deviceId) ?: return
        if (!file.delete() && file.exists()) throw DeviceKeyException(DeviceKeyError.KEY_STORE)
    }

    /** The file of a device entry; null for what is no device id, so nothing else can name a path. */
    private fun file(deviceId: String): File? =
        if (PushDeviceEntry.isDeviceId(deviceId)) File(directory, "$deviceId$SUFFIX") else null

    private fun <T> refusing(work: () -> T): T = try {
        work()
    } catch (e: IOException) {
        throw DeviceKeyException(DeviceKeyError.KEY_STORE, e)
    }

    private companion object {
        const val SUFFIX = ".json"
        const val VERSION = 1

        fun encode(r: DeviceKeyRecord): ByteArray {
            val members = sortedMapOf<String, JsonElement>(
                "v" to JsonPrimitive(VERSION),
                "device_id" to JsonPrimitive(r.deviceId),
                "origin" to JsonPrimitive(r.origin.string),
                "keystore_alias" to JsonPrimitive(r.alias),
                "sign_pub" to JsonPrimitive(ConfirmFormat.encode(r.signPublic)),
                "agree_pub" to JsonPrimitive(ConfirmFormat.encode(r.agreePublic)),
                "bundle_pub" to JsonPrimitive(ConfirmFormat.encode(r.bundlePublic)),
                "created_at" to JsonPrimitive(HubJson.formatTime(r.createdAt)),
            )
            r.proof?.let { members["proof"] = JsonPrimitive(ConfirmFormat.encode(it)) }
            return HubJson.json.encodeToString(JsonElement.serializer(), JsonObject(members)).encodeToByteArray()
        }

        /** The record of [bytes]; null when they hold none this version reads. */
        fun decode(bytes: ByteArray): DeviceKeyRecord? {
            val root = try {
                HubJson.parse(bytes) as? JsonObject
            } catch (_: IllegalArgumentException) {
                null
            } ?: return null
            fun string(key: String): String? = (root[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            fun key(name: String): ByteArray? = try {
                string(name)?.let(ConfirmFormat::decodeKey)
            } catch (_: ConfirmException) {
                null
            }
            if ((root["v"] as? JsonPrimitive)?.content != VERSION.toString()) return null
            return DeviceKeyRecord(
                deviceId = string("device_id") ?: return null,
                origin = string("origin")?.let(HubOrigin::parse) ?: return null,
                alias = string("keystore_alias")?.takeIf { it.isNotEmpty() } ?: return null,
                signPublic = key("sign_pub") ?: return null,
                agreePublic = key("agree_pub") ?: return null,
                bundlePublic = key("bundle_pub") ?: return null,
                createdAt = string("created_at")?.let(HubJson::parseTime) ?: return null,
                proof = string("proof")?.let(ConfirmFormat::decode)?.takeIf { it.size == ConfirmFormat.SIGNATURE_LENGTH },
            )
        }
    }
}
