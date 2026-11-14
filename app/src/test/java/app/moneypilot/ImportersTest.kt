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
        <STMTTRN><TRNTYPE>DEBIT<DTPOSTED>20261112<TRNAMT>-45,90<FITID>A1B2C3<NAME>CB LECLERC<MEMO>12/11 MONT DE MARSAN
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
        assertEquals("CB LECLERC 12/11 MONT DE MARSAN", l[0].label)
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
            12/11/2026;"CB LECLERC; MONT DE MARSAN";-45,90;12/11/2026
            12/11/2026;CB CAFE;-2,50;12/11/2026
            12/11/2026;CB CAFE;-2,50;12/11/2026
            01/11/2026;VIR SALAIRE;2 100,00;01/11/2026
            Total;;2 049,10;
        """.trimIndent()
        val l = CsvParser.parse(csv.toByteArray(Charsets.UTF_8))
        assertEquals(4, l.size)
        assertEquals("CB LECLERC; MONT DE MARSAN", l[0].label)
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
}
