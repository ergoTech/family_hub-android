package familyhub.app.ui.admin

import org.junit.rules.ExternalResource
import java.util.TimeZone

/** UTC for a test whose pictures show a time of day, so they are the same on a machine in any zone. */
class FixedTimeZone : ExternalResource() {
    private lateinit var machine: TimeZone

    override fun before() {
        machine = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    override fun after() = TimeZone.setDefault(machine)
}
