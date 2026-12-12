package familyhub.app

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The activity is an AppCompat one: it crashes on launch if either system theme is not. */
@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    @Test
    @Config(qualifiers = "notnight")
    fun startsInTheLightSystemTheme() = start()

    @Test
    @Config(qualifiers = "night")
    fun startsInTheDarkSystemTheme() = start()

    private fun start() {
        Robolectric.buildActivity(MainActivity::class.java).use { it.setup() }
    }
}
