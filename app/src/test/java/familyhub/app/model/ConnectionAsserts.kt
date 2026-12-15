package familyhub.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** [connection] is a hub that does not answer, with the hub's connectivity error the banner reads. */
fun assertNotAnswering(connection: Connection) {
    val failed = connection as? Connection.Failed ?: throw AssertionError("expected a failure, got $connection")
    assertEquals(HubProblem.Unreachable, failed.problem)
    assertTrue("the error: ${failed.error}", failed.error?.isConnectivity == true)
}
