package app.moneypilot.screens

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.moneypilot.MainActivity
import app.moneypilot.MoneyPilotApp
import app.moneypilot.data.Repository
import app.moneypilot.data.db.AppDatabase
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** L'application réelle, sans la tâche périodique (WorkManager n'est pas initialisé dans les essais). */
class AppDEssai : MoneyPilotApp() {
    override fun programmerControle() = Unit
}

/**
 * Démarrage de la vraie activité : la base s'ouvre hors du fil d'affichage, et l'écran doit suivre
 * dans les deux cas (base lisible, base illisible). SQLCipher n'existe pas hors du téléphone :
 * ouvrir la vraie base échoue ici, ce qui donne le cas « illisible ».
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h900dp-xhdpi", application = AppDEssai::class)
class DemarrageTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<MoneyPilotApp>()

    @Before fun sansVerrou() { app.settings.lockEnabled = false }

    private fun attendre(texte: String) = compose.waitUntil(15_000) {
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        compose.onAllNodesWithText(texte).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun baseIllisible() {
        ActivityScenario.launch(MainActivity::class.java).use { attendre("Base de données inaccessible") }
    }

    @Test fun baseOuverte() {
        app.poserBase(Result.success(Repository(Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build())))
        ActivityScenario.launch(MainActivity::class.java).use { attendre("Accueil") }
    }
}
