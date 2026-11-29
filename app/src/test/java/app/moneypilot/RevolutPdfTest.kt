package app.moneypilot

import app.moneypilot.domain.importing.RevolutPdfParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Texte au format d'un relevé PDF Revolut, avec des données inventées. */
class RevolutPdfTest {
    private val text = """
Relevé EUR
Généré le 29 nov. 2026
Revolut France succursale de Revolut Bank UAB
JEAN DUPONT
1 rue des Lilas IBAN FR7600000000000000000000001
BIC REVOFRP2
Résumé du solde
Produit Solde d'ouverture Argent sortant Argent entrant
Compte (Compte courant) 100,00€ 1062,49€ 1200,00€ 237,51€
Dépôt 50,00€ 10,00€ 20,01€ 60,01€
Compte (Compte courant) 0,00€ 5,00€ 5,00€ 0,00€
Lina Dupont
Total 150,00€ 1077,49€ 1225,01€ 297,52€
Transactions du compte : du 1 octobre 2026 au 29 novembre 2026
Date Description Argent sortant Argent entrant Solde
1 oct. 2026 Paiement envoyé par EMPLOYEUR SAS 1200,00€ 1300,00€
2 oct. 2026 Virement à : MARIE-CLAIRE ANNE-SOPHIE DE LA 50,00€ 1250,00€
FONTAINE
Référence : Loyer
À : MARIE-CLAIRE ANNE-SOPHIE DE LA FONTAINE
3 oct. 2026 Boulangerie 2,49€ 1247,51€
À : Boulangerie du Port, Ville
Carte : 400000******0000
Signaler une carte perdue ou volée Revolut Bank UAB est un établissement de crédit
© 2026 Revolut France Page 1 sur 3
Relevé EUR
Généré le 29 nov. 2026
Date Description Argent sortant Argent entrant Solde
4 oct. 2026 Change en EUR 1000,00€ 247,51€
Frais: 1,00€ 1001,00€
5 oct. 2026 À EUR Compte d'épargne 10,00€ 237,51€
Renvoyé de 1 octobre 2026 à 29 novembre 2026
Date de début Description Argent sortant Argent entrant
6 oct. 2026 Uber 7,00€
Transactions de dépôt de 1 octobre 2026 à 29 novembre 2026
Date Description Argent sortant Argent entrant Solde
5 oct. 2026 À EUR Compte d'épargne 10,00€ 60,00€
8 oct. 2026 Intérêts nets versés pour Compte d&#39;épargne le 8 0,01€ 60,01€
oct. 2026
9 oct. 2026 À partir de EUR Compte d'épargne 10,00€ 50,01€
10 oct. 2026 À EUR Compte d'épargne 10,00€ 60,01€
Transactions enregistrées sur le compte appartenant à Lina du 1 octobre 2026 au 29
novembre 2026
Date Description Argent sortant Argent entrant Solde
7 oct. 2026 Virement de : JEAN DUPONT 5,00€ 5,00€
8 oct. 2026 Cinéma 5,00€ 0,00€
Relevé USD
Généré le 29 nov. 2026
Résumé du solde
Compte (Compte courant) 0,00$ 1,00$ 1,00$ 0,00$
Transactions du compte : du 1 janvier 2026 au 29 novembre 2026
Date Description Argent sortant Argent entrant Solde
16 févr. 2026 Recharge 1,00$ 1,00$
""".trimIndent()

    @Test fun litLesTroisComptes() {
        val r = RevolutPdfParser.parseText(text)
        assertEquals(listOf("Compte courant (EUR)", "Compte d'épargne (EUR)", "Compte de Lina (EUR)"), r.sections.map { it.name })
        assertTrue(r.sections.all { it.verified == true })
        assertEquals(listOf("relevé en USD"), r.skipped)
        val main = r.sections[0]
        assertEquals("FR7600000000000000000000001", main.iban)
        assertEquals(listOf(120000L, -5000L, -249L, -100000L, -1000L), main.lines.map { it.amountCents })
        // Libellé sur deux lignes et référence ajoutée.
        assertEquals("Virement à : MARIE-CLAIRE ANNE-SOPHIE DE LA FONTAINE · Loyer", main.lines[1].label)
        assertEquals(LocalDate.of(2026, 10, 2), main.lines[1].date)
        // L'opération renvoyée (Uber) n'est pas lue.
        assertFalse(main.lines.any { it.label.contains("Uber") })
        val dep = r.sections[1]
        assertEquals(listOf(1000L, 1L, -1000L, 1000L), dep.lines.map { it.amountCents })
        assertEquals("Intérêts nets versés pour Compte d'épargne le 8 oct. 2026", dep.lines[1].label)
    }

    @Test fun soldeIncoherentSignale() {
        val broken = text.replace("3 oct. 2026 Boulangerie 2,49€ 1247,51€\n", "")
        val main = RevolutPdfParser.parseText(broken).sections[0]
        assertEquals(false, main.verified)
    }

    @Test fun identifiantsStables() {
        val a = RevolutPdfParser.parseText(text).sections.flatMap { it.lines }.map { it.externalId }
        val b = RevolutPdfParser.parseText(text).sections.flatMap { it.lines }.map { it.externalId }
        assertEquals(a, b)
        assertEquals(a.size, a.toSet().size)
    }
}
