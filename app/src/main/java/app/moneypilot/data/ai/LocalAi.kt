package app.moneypilot.data.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * IA du téléphone : Gemini Nano, exécuté par le service système AICore (Pixel 10 et quelques autres).
 * Le texte envoyé au modèle ne quitte pas l'appareil. Si le téléphone ne le permet pas, tout le reste de l'app fonctionne sans.
 */
class LocalAi {
    companion object {
        const val MAX_OUTPUT = 256

        /** Une erreur signalée par Google se règle parfois sur le téléphone ; une erreur de l'app, jamais. */
        fun phraseErreur(detail: String?, interne: Boolean): String =
            if (interne) "MoneyPilot a rencontré une erreur interne (${detail ?: "inconnue"}). Ton téléphone n'est pas en cause et il n'y a rien à mettre à jour : " +
                "envoie le diagnostic depuis Plus, « Signaler un problème »."
            else "Erreur : ${detail ?: "inconnue"}. Mets à jour « AICore » et « Services système Android » dans le Play Store, puis réessaie."
    }

    enum class State { UNKNOWN, UNAVAILABLE, DOWNLOADABLE, DOWNLOADING, AVAILABLE, ERROR }

    private val _state = MutableStateFlow(State.UNKNOWN)
    val state: StateFlow<State> = _state
    var lastError: String? = null; private set
    /** L'erreur vient de l'app, pas du service de Google : ni téléchargement ni mise à jour n'y changeraient rien. */
    var erreurInterne = false; private set
    private var model: GenerativeModel? = null

    private fun client(): GenerativeModel = model ?: Generation.getClient().also { model = it }

    suspend fun refresh(): State {
        val s = try {
            when (client().checkStatus()) {
                FeatureStatus.AVAILABLE -> State.AVAILABLE
                FeatureStatus.DOWNLOADABLE -> State.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> State.DOWNLOADING
                else -> State.UNAVAILABLE
            }
        } catch (e: Throwable) { retenir(e); State.ERROR }
        _state.value = s
        return s
    }

    /** Télécharge le modèle (géré par Android, partagé entre les apps). */
    suspend fun download() {
        _state.value = State.DOWNLOADING
        try {
            client().download().collect { st ->
                when (st) {
                    is DownloadStatus.DownloadCompleted -> _state.value = State.AVAILABLE
                    is DownloadStatus.DownloadFailed -> { retenir(st.e); _state.value = State.ERROR }
                    else -> {}
                }
            }
        } catch (e: Throwable) { retenir(e); _state.value = State.ERROR }
    }

    private fun retenir(e: Throwable) {
        if (e is CancellationException) throw e
        erreurInterne = e !is GenAiException
        lastError = e.message ?: e.javaClass.simpleName
    }

    /** Génère une réponse courte. Lève une exception si le modèle n'est pas prêt. */
    suspend fun ask(prompt: String, maxTokens: Int = 220, temperature: Float = 0.2f): String {
        val r = client().generateContent(generateContentRequest(TextPart(prompt)) {
            this.temperature = temperature
            // Gemini Nano refuse plus de 256 jetons en sortie.
            this.maxOutputTokens = maxTokens.coerceIn(1, MAX_OUTPUT)
        })
        return r.candidates.firstOrNull()?.text?.trim().orEmpty()
    }
}
