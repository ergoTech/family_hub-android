package familyhub.vectors.sealed

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The copies in vectors/sealed/ are byte for byte the files of family-hub v1.17.1 listed in vectors/README.md: a
 * changed copy fails here, before any test trusts it.
 */
class VectorCopiesTest {
    private val pinned = mapOf(
        "oaep-known-answers.json" to "4a948e80fc77882b131bcb204181bb0ec76e3eec8e241b18b0bfdb78f9412f51",
        "sealed-form-vector.json" to "9c50b944d38f51f223ee40d578c461f11293ff69c040aa73c87d967db1a45c27",
        "webcrypto-vector.json" to "23e70314a81100a6654ccbb653d970162568831394f993b00ccdfffead8137e2",
        "test-key.json" to "58dd033dff020bf21699b1970b3fc0eaccdbad8da7523faf6f6579fdb9e857b1",
    )

    @Test
    fun everyCopyHasItsPinnedSha256() {
        for ((name, sha256) in pinned) {
            val digest = MessageDigest.getInstance("SHA-256").digest(VectorFiles.file(name).readBytes())
            assertEquals(name, sha256, digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) })
        }
    }

    @Test
    fun theReadmeListsEveryPinnedHash() {
        val readme = java.io.File("README.md").readText(Charsets.UTF_8)
        for ((name, sha256) in pinned) {
            assertEquals(name, true, readme.lines().any { name in it && sha256 in it })
        }
    }
}
