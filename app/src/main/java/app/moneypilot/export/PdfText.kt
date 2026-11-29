package app.moneypilot.export

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper

/** Texte d'un PDF, lu sur le téléphone (aucun envoi). Lignes dans l'ordre de lecture de la page. */
object PdfText {
    fun isPdf(bytes: ByteArray) = bytes.size > 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()

    fun extract(context: Context, bytes: ByteArray): String {
        PDFBoxResourceLoader.init(context.applicationContext)
        PDDocument.load(bytes).use { doc ->
            if (doc.isEncrypted) throw app.moneypilot.domain.importing.ImportException("Ce PDF est protégé par un mot de passe.")
            return PDFTextStripper().apply { sortByPosition = true }.getText(doc)
        }
    }
}
