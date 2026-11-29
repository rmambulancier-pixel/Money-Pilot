package app.moneypilot.screens

import androidx.test.core.app.ApplicationProvider
import app.moneypilot.domain.importing.RevolutPdfParser
import app.moneypilot.export.PdfText
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

/** Chaîne complète sur le moteur Android (pdfbox-android) : PDF généré avec des données inventées → texte → opérations. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PdfAndroidTest {
    @Test fun lectureSurAndroid() {
        assumeTrue(System.getProperty("screens") == "true")
        val lines = listOf(
            "Relevé EUR", "IBAN FR7600000000000000000000001",
            "Compte (Compte courant) 100,00€ 20,00€ 50,00€ 130,00€",
            "Transactions du compte : du 1 octobre 2026 au 29 novembre 2026",
            "Date Description Argent sortant Argent entrant Solde",
            "1 oct. 2026 Paiement envoyé par EMPLOYEUR 50,00€ 150,00€",
            "3 oct. 2026 Boulangerie 20,00€ 130,00€",
        )
        val out = ByteArrayOutputStream()
        PDDocument().use { d ->
            val p = PDPage(); d.addPage(p)
            PDPageContentStream(d, p).use { cs ->
                cs.setFont(PDType1Font.HELVETICA, 10f)
                lines.forEachIndexed { i, l -> cs.beginText(); cs.newLineAtOffset(40f, 750f - i * 16f); cs.showText(l); cs.endText() }
            }
            d.save(out)
        }
        val bytes = out.toByteArray()
        val text = PdfText.extract(ApplicationProvider.getApplicationContext(), bytes)
        val sec = RevolutPdfParser.parseText(text).sections.single()
        assertEquals(listOf(5000L, -2000L), sec.lines.map { it.amountCents })
        assertEquals(true, sec.verified)
    }
}
