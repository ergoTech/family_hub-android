package familyhub.hubkit.sealed

/** RSA keys made once per test run: a 3072-bit key pair takes a while to generate. */
object TestKeys {
    /** The key the tests seal to, kid "fresh". */
    val main: FreshKey by lazy { freshKey(3072) }

    /** Another RSA 3072 key with the same kid. */
    val other: FreshKey by lazy { freshKey(3072) }

    /** An RSA 2048 key, which the app must refuse. */
    val rsa2048: FreshKey by lazy { freshKey(2048) }
}
