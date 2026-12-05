package app.moneypilot.data.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * IA du téléphone : Gemini Nano, exécuté par le service système AICore (Pixel 10 et quelques autres).
 * Le texte envoyé au modèle ne quitte pas l'appareil. Si le téléphone ne le permet pas, tout le reste de l'app fonctionne sans.
 */
class LocalAi {
    companion object { const val MAX_OUTPUT = 256 }

    enum class State { UNKNOWN, UNAVAILABLE, DOWNLOADABLE, DOWNLOADING, AVAILABLE, ERROR }

    private val _state = MutableStateFlow(State.UNKNOWN)
    val state: StateFlow<State> = _state
    var lastError: String? = null; private set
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
        } catch (e: Throwable) { lastError = e.message ?: e.javaClass.simpleName; State.ERROR }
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
                    is DownloadStatus.DownloadFailed -> { lastError = st.e.message; _state.value = State.ERROR }
                    else -> {}
                }
            }
        } catch (e: Throwable) { lastError = e.message ?: e.javaClass.simpleName; _state.value = State.ERROR }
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
