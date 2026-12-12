package familyhub.vectors.sealed

import java.io.File
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/** The copies of the sealed vectors, in vectors/sealed/ (the tests run with vectors/ as the working directory). */
object VectorFiles {
    val dir = File("sealed")

    fun file(name: String): File = File(dir, name)

    fun text(name: String): String = file(name).readText(Charsets.UTF_8)

    fun json(name: String): Map<String, Any?> = MiniJson.parseObject(text(name))
}

/**
 * The TEST-ONLY RSA 3072 key pair of fh:pkg/contract/sealed/testdata/test-key.json, the one the Go, WebCrypto and Swift
 * vectors use.
 */
class TestKey(val kid: String, val spki: String, val privateKey: PrivateKey) {
    companion object {
        fun load(): TestKey {
            val file = VectorFiles.json("test-key.json")
            val pkcs8 = Base64.getDecoder().decode(file.string("pkcs8"))
            val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
            return TestKey(file.string("kid"), file.string("spki"), privateKey)
        }
    }
}

fun Map<String, Any?>.string(name: String): String =
    this[name] as? String ?: throw IllegalStateException("no string \"$name\"")

/** A sealed value made by one implementation for another to open (webcrypto-vector.json, kotlin-vector.json). */
data class Vector(
    val module: String,
    val account: String,
    val person: String,
    val field: String,
    val kid: String,
    val plaintext: String,
    val value: String,
) {
    /**
     * The vector as webcrypto-seal.mjs and the Swift vector write it: JSON.stringify(vector, null, 2) and a newline.
     */
    fun json(): String {
        val fields = listOf(
            "module" to module, "account" to account, "person" to person, "field" to field, "kid" to kid,
            "plaintext" to plaintext, "value" to value,
        )
        return fields.joinToString(",\n", prefix = "{\n", postfix = "\n}\n") { (name, text) ->
            "  " + MiniJson.quote(name) + ": " + MiniJson.quote(text)
        }
    }

    companion object {
        fun load(name: String): Vector {
            val o = VectorFiles.json(name)
            return Vector(
                module = o.string("module"),
                account = o.string("account"),
                person = o.string("person"),
                field = o.string("field"),
                kid = o.string("kid"),
                plaintext = o.string("plaintext"),
                value = o.string("value"),
            )
        }
    }
}
