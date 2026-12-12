package familyhub.hubkit.testing

import familyhub.hubkit.client.HubOrigin
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * A hub on MockWebServer, reached over real TLS at `https://<host>:<port>`, so the client sends exactly what it
 * would send to a hub: the https URL, the headers, the body.
 *
 * - The certificate is made once per test JVM by the JDK's own `keytool` (no test dependency), for the names in
 *   [NAMES]; [http] trusts it and nothing else.
 * - [http] resolves every name under `example.org` to the loopback address and fails any other name as an unknown
 *   host, so a test never reaches the network.
 * - Answers come from [answer], or from the queue ([enqueue]) when no answer is set.
 */
class TestHub(host: String = "hub.example.org") : Closeable {
    val server = MockWebServer()

    /** Every request, in order. */
    val requests: MutableList<RecordedRequest> = java.util.Collections.synchronizedList(mutableListOf())

    @Volatile
    private var answer: ((RecordedRequest) -> MockResponse)? = null
    private val queue = java.util.concurrent.LinkedBlockingQueue<MockResponse>()

    init {
        server.useHttps(Tls.server.socketFactory)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                answer?.let { return it(request) }
                return queue.poll(5, TimeUnit.SECONDS) ?: MockResponse.Builder().code(599).build()
            }
        }
        server.start(InetAddress.getLoopbackAddress(), 0)
    }

    /** The hub's origin: `https://<host>:<port>`. */
    val origin: HubOrigin = HubOrigin.parse("https://$host:${server.port}")
        ?: error("not an origin: $host")

    /** A base client that trusts this hub's certificate and resolves `*.example.org` to the loopback address. */
    val http: OkHttpClient = client()

    /** Answers every request with [respond]. */
    fun answer(respond: (RecordedRequest) -> MockResponse) {
        answer = respond
    }

    /** Queues one answer. */
    fun enqueue(response: MockResponse) {
        queue += response
    }

    /** The last request. */
    val last: RecordedRequest get() = synchronized(requests) { requests.last() }

    override fun close() = server.close()

    companion object {
        /** The names the certificate is for. */
        val NAMES = listOf("hub.example.org", "other.example.org")

        /** A JSON answer. */
        fun json(status: Int, body: String, vararg headers: Pair<String, String>): MockResponse =
            MockResponse.Builder().code(status).setHeader("Content-Type", "application/json").body(body)
                .apply { headers.forEach { (k, v) -> setHeader(k, v) } }
                .build()

        /** A proxy's or another site's page. */
        fun html(status: Int, body: String = "<html><body>Bad gateway</body></html>"): MockResponse =
            MockResponse.Builder().code(status).setHeader("Content-Type", "text/html").body(body).build()

        /** `204` without a body. */
        fun noContent(): MockResponse = MockResponse.Builder().code(204).build()

        /** A base client like [http], for a test that needs one without a hub. */
        fun client(): OkHttpClient = OkHttpClient.Builder()
            .sslSocketFactory(Tls.client.socketFactory, Tls.trust)
            .dns(LoopbackDns)
            .build()
    }

    /** `*.example.org` is the loopback address; any other name does not exist. */
    private object LoopbackDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (hostname == "example.org" || hostname.endsWith(".example.org")) {
                return listOf(InetAddress.getLoopbackAddress())
            }
            throw UnknownHostException(hostname)
        }
    }

    /** The test certificate: one self-signed P-256 key for [NAMES], made by `keytool`. */
    private object Tls {
        private const val PASSWORD = "test-only"
        private val keyStore: KeyStore by lazy { generate() }

        val server: SSLContext by lazy {
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(keyStore, PASSWORD.toCharArray())
            SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        }

        val trust: X509TrustManager by lazy {
            val anchors = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("hub", keyStore.getCertificate("hub") as X509Certificate)
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(anchors)
            tmf.trustManagers.filterIsInstance<X509TrustManager>().single()
        }

        val client: SSLContext by lazy {
            SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        }

        private fun generate(): KeyStore {
            val dir = Files.createTempDirectory("testhub").toFile()
            val file = File(dir, "hub.p12")
            try {
                val keytool = File(System.getProperty("java.home"), "bin/keytool").path
                val process = ProcessBuilder(
                    keytool, "-genkeypair", "-alias", "hub", "-keyalg", "EC", "-groupname", "secp256r1",
                    "-sigalg", "SHA256withECDSA", "-dname", "CN=${NAMES.first()}",
                    "-ext", "SAN=" + NAMES.joinToString(",") { "dns:$it" },
                    "-validity", "2", "-storetype", "PKCS12", "-keystore", file.path,
                    "-storepass", PASSWORD, "-keypass", PASSWORD,
                ).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                check(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0) { "keytool failed: $output" }
                return KeyStore.getInstance("PKCS12").apply {
                    file.inputStream().use { load(it, PASSWORD.toCharArray()) }
                }
            } finally {
                dir.deleteRecursively()
            }
        }
    }
}
