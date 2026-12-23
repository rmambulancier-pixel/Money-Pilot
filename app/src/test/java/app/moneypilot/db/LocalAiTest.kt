package app.moneypilot.db

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.moneypilot.data.ai.LocalAi
import com.google.firebase.components.ComponentRegistrar
import com.google.mlkit.common.internal.CommonComponentRegistrar
import com.google.mlkit.common.sdkinternal.MlKitContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * IA du téléphone : une panne de l'app n'est jamais présentée comme un réglage du téléphone. La panne reproduite est celle des
 * versions 0.20.0 à 0.24.0, où ML Kit démarrait sans son composant commun. Sa cause est contrôlée par scripts/verifier-apk.py.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LocalAiTest {
    private fun etat(vararg composants: ComponentRegistrar) = runBlocking {
        MlKitContext::class.java.getDeclaredField("zzb").apply { isAccessible = true }.set(null, null)
        MlKitContext.initialize(ApplicationProvider.getApplicationContext<Context>(), composants.toList())
        LocalAi().also { it.refresh() }
    }

    @Test fun panneInterneReconnue() {
        val ia = etat()
        assertEquals(LocalAi.State.ERROR, ia.state.value)
        assertEquals("NullPointerException", ia.lastError)
        assertTrue(ia.erreurInterne)
        // Avec le composant : le téléphone simulé n'a pas Gemini Nano, mais plus aucune erreur de l'app.
        val normale = etat(CommonComponentRegistrar())
        assertNotEquals(LocalAi.State.ERROR, normale.state.value)
        assertFalse(normale.erreurInterne)
    }

    @Test fun phraseSelonLaCause() {
        val interne = LocalAi.phraseErreur("NullPointerException", interne = true)
        assertTrue(interne, "NullPointerException" in interne && "Signaler un problème" in interne)
        assertFalse(interne, "Play Store" in interne)
        assertTrue("Play Store" in LocalAi.phraseErreur("[ErrorCode 606] FEATURE_NOT_FOUND", interne = false))
    }
}
