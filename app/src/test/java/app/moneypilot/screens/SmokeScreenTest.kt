package app.moneypilot.screens

import androidx.compose.material3.Text
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h900dp-xxhdpi")
class SmokeScreenTest {
    @Test fun rendu() {
        assumeTrue(System.getProperty("screens") == "true")
        captureRoboImage("build/screens/smoke.png") { Text("Bonjour MoneyPilot") }
    }
}
