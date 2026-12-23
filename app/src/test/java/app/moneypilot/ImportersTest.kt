package app.moneypilot

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.importing.CsvParser
import app.moneypilot.domain.importing.ImportException
import app.moneypilot.domain.importing.ImportPlanner
import app.moneypilot.domain.importing.OfxParser
import app.moneypilot.domain.importing.parseSignedAmount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class ImportersTest {

    @Test fun montants_bancaires() {
        assertEquals(-123456L, parseSignedAmount("-1 234,56"))
        assertEquals(-123456L, parseSignedAmount("-1.234,56"))
        assertEquals(123456L, parseSignedAmount("1,234.56"))
        assertEquals(1250L, parseSignedAmount("+12,5"))
        assertEquals(-1250L, parseSignedAmount("(12,50)"))
        assertEquals(-4590L, parseSignedAmount("-45.90 €"))
        assertEquals(null, parseSignedAmount("abc"))
    }

    private val ofxSgml = """
        OFXHEADER:100
        DATA:OFXSGML
        CHARSET:1252

        <OFX><BANKMSGSRSV1><STMTTRNRS><STMTRS><BANKACCTFROM><BANKID>30004<ACCTID>00012345678
        </BANKACCTFROM><BANKTRANLIST>
        <STMTTRN><TRNTYPE>DEBIT<DTPOSTED>20261112<TRNAMT>-45,90<FITID>A1B2C3<NAME>CB LECLERC<MEMO>12/11 BOURG EN BRESSE
        </STMTTRN>
        <STMTTRN><TRNTYPE>CREDIT<DTPOSTED>20261101120000<TRNAMT>2100.00<FITID>Z9<NAME>VIR SALAIRE
        </STMTTRN>
        </BANKTRANLIST></STMTRS></STMTTRNRS></BANKMSGSRSV1></OFX>
    """.trimIndent()

    @Test fun ofx_sgml() {
        val l = OfxParser.parse(ofxSgml.toByteArray(Charsets.ISO_8859_1))
        assertEquals(2, l.size)
        assertEquals(LocalDate.of(2026, 11, 12), l[0].date)
        assertEquals(-4590L, l[0].amountCents)
        assertEquals("CB LECLERC 12/11 BOURG EN BRESSE", l[0].label)
        assertEquals("ofx:00012345678:A1B2C3", l[0].externalId)
        assertEquals(210000L, l[1].amountCents)
    }

    @Test fun ofx_xml() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?><OFX><STMTTRN><TRNTYPE>DEBIT</TRNTYPE><DTPOSTED>20261105</DTPOSTED>
            <TRNAMT>-600.00</TRNAMT><FITID>L1</FITID><NAME>PRLV LOYER</NAME></STMTTRN></OFX>"""
        val l = OfxParser.parse(xml.toByteArray())
        assertEquals(1, l.size)
        assertEquals(-60000L, l[0].amountCents)
        assertEquals("PRLV LOYER", l[0].label)
    }

    @Test fun csv_montant_unique_avec_preambule() {
        val csv = """
            Compte courant n° 123;;;
            Solde au 14/11/2026;1 234,56;;
            Date;Libellé;Montant;Date de valeur
            12/11/2026;"CB LECLERC; BOURG EN BRESSE";-45,90;12/11/2026
            12/11/2026;CB CAFE;-2,50;12/11/2026
            12/11/2026;CB CAFE;-2,50;12/11/2026
            01/11/2026;VIR SALAIRE;2 100,00;01/11/2026
            Total;;2 049,10;
        """.trimIndent()
        val l = CsvParser.parse(csv.toByteArray(Charsets.UTF_8))
        assertEquals(4, l.size)
        assertEquals("CB LECLERC; BOURG EN BRESSE", l[0].label)
        assertEquals(-250L, l[1].amountCents)
        // deux cafés identiques = deux opérations distinctes
        assertNotEquals(l[1].externalId, l[2].externalId)
        assertEquals(210000L, l[3].amountCents)
        // réimport du même fichier : mêmes identifiants
        assertEquals(l.map { it.externalId }, CsvParser.parse(csv.toByteArray()).map { it.externalId })
    }

    @Test fun csv_debit_credit_windows_1252() {
        val csv = "Date opération;Libellé;Débit;Crédit\r\n13/11/2026;PRLV EDF;85,20;\r\n14/11/2026;REMB SÉCU;;23,00\r\n"
        val l = CsvParser.parse(csv.toByteArray(charset("windows-1252")))
        assertEquals(-8520L, l[0].amountCents)
        assertEquals(2300L, l[1].amountCents)
        assertEquals("REMB SÉCU", l[1].label)
    }

    @Test fun csv_illisible() {
        assertThrows(ImportException::class.java) { CsvParser.parse("a;b;c\n1;2;3".toByteArray()) }
    }

    @Test fun planification_doublons() {
        val existing = listOf(
            // ligne déjà importée
            TransactionEntity(1, 1, -4590, TxKind.EXPENSE, null, "x", "", LocalDate.of(2026, 11, 12).toEpochDay(), externalId = "ofx:00012345678:A1B2C3"),
            // saisie manuelle de l'essence, 2 jours avant le passage en banque
            TransactionEntity(2, 1, -6000, TxKind.EXPENSE, null, "essence", "", LocalDate.of(2026, 11, 10).toEpochDay()),
        )
        val lines = OfxParser.parse(ofxSgml.toByteArray(Charsets.ISO_8859_1)) +
            app.moneypilot.domain.importing.ImportedLine("ofx:x:E1", LocalDate.of(2026, 11, 12), -6000, "CB TOTAL")
        val plan = ImportPlanner.plan(lines, existing).associateBy { it.line.externalId }
        assertEquals(ImportPlanner.Status.ALREADY_IMPORTED, plan["ofx:00012345678:A1B2C3"]!!.status)
        assertEquals(ImportPlanner.Status.NEW, plan["ofx:00012345678:Z9"]!!.status)
        val dup = plan["ofx:x:E1"]!!
        assertEquals(ImportPlanner.Status.POSSIBLE_DUPLICATE, dup.status)
        assertEquals(2L, dup.matchedTxId)
    }

    @Test fun csv_revolut_anglais() {
        val csv = """Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance
CARD_PAYMENT,Current,2025-03-02 12:01:10,2025-03-03 08:00:00,Carrefour,-23.40,0.00,EUR,COMPLETED,500.00
TOPUP,Current,2025-03-04 09:00:00,2025-03-04 09:00:01,Top-up by *1234,100.00,0.00,EUR,COMPLETED,600.00
CARD_PAYMENT,Current,2025-03-05 10:00:00,,Amazon,-15.00,0.00,EUR,PENDING,585.00
EXCHANGE,Current,2025-03-06 10:00:00,2025-03-06 10:00:00,Exchanged to USD,-50.00,0.50,EUR,COMPLETED,534.50
CARD_PAYMENT,Current,2025-03-07 10:00:00,2025-03-07 10:00:00,Shop NY,-10.00,0.00,USD,COMPLETED,40.00
"""
        val l = CsvParser.parse(csv.toByteArray())
        assertEquals(3, l.size)
        assertEquals(LocalDate.of(2025, 3, 3), l[0].date)
        assertEquals(-2340L, l[0].amountCents)
        assertEquals(10000L, l[1].amountCents)
        assertEquals(-5050L, l[2].amountCents) // frais inclus
    }

    @Test fun csv_revolut_francais() {
        val csv = """Type,Produit,Date de début,Date de fin,Description,Montant,Frais,Devise,État,Solde
Paiement par carte,Actuel,2025-06-01 10:00:00,2025-06-02 10:00:00,Leclerc,"-45,90",0,EUR,TERMINÉ,100
"""
        val l = CsvParser.parse(csv.toByteArray())
        assertEquals(1, l.size)
        assertEquals(LocalDate.of(2025, 6, 2), l[0].date)
        assertEquals(-4590L, l[0].amountCents)
    }

    @Test fun releve_consolide_revolut() {
        val csv = """
"Comptes courants Récapitulatifs",,,
"Compte personnel (EUR)",,,
"Numéro de compte (FR IBAN)","FR7600000000000000000000011","Date d'ouverture","1 janv. 2020"
"Compte joint (EUR)",,,
"Numéro de compte (IBAN)","FR7600000000000000000000022","Date d'ouverture","2 févr. 2021"
"Comptes courants Relevés de transactions",,,
"Compte personnel (EUR)",,,
"Relevé des transactions",,,
Date,Description,Catégorie,"Argent entrant/sortant",Solde,"Impôt retenu","Autres taxes",Frais
"6 févr. 2024","Recharge via *3333",Rechargez,"110,00€","112,30€","0,00€","0,00€","0,00€"
"6 août 2026","Frais d'abonnement Metal",Commerçant,"-18,99€","200,00€","0,00€","0,00€","18,99€"
"6 août 2026","À EUR Compte d&#39;épargne",Autres,"-1 000,00€","100,00€","0,00€","0,00€","0,00€"
Total,,,"-896,44€",,,,
,,,
"Compte personnel (USD)",,,
Date,Description,Catégorie,"Argent entrant/sortant",Solde
"1 mars 2025","Shop",Commerçant,"-5,00$","0,00$"
,,,
"Compte joint (EUR)",,,
Date,Description,Catégorie,"Argent entrant/sortant",Solde,"Impôt retenu","Autres taxes",Frais
"5 janv. 2026","Paiement envoyé par MME X",Rechargez,"450,00€","450,00€","0,00€","0,00€","0,00€"
"Comptes épargne Transaction Statements",,,
"""
        val secs = app.moneypilot.domain.importing.RevolutStatementParser.parse(csv.toByteArray())
        assertEquals(2, secs.size)
        assertEquals("FR7600000000000000000000011", secs[0].iban)
        assertEquals(listOf(11000L, -1899L, -100000L), secs[0].lines.map { it.amountCents }) // frais déjà inclus
        assertEquals(LocalDate.of(2026, 8, 6), secs[0].lines[1].date)
        assertEquals("À EUR Compte d'épargne", secs[0].lines[2].label)
        assertEquals(45000L, secs[1].lines.single().amountCents)
        assert(app.moneypilot.domain.SavingsMoves.matches(secs[0].lines[2].label))
    }

    @Test fun meme_operation_par_banque_puis_par_fichier() {
        val existing = listOf(TransactionEntity(1, 1, -2199, TxKind.EXPENSE, null, "Google*google*one 01m", "", LocalDate.of(2026, 11, 14).toEpochDay(), externalId = "eb:X", importSource = "BANK"))
        val lines = listOf(app.moneypilot.domain.importing.ImportedLine("rvl:1", LocalDate.of(2026, 11, 13), -2199, "Google One"))
        assertEquals(ImportPlanner.Status.ALREADY_IMPORTED, ImportPlanner.plan(lines, existing, source = "CSV").single().status)
    }
}
