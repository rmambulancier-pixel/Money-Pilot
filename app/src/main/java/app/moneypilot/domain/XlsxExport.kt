package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.YearMonth
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Classeur Excel (.xlsx) écrit à la main, sans bibliothèque : trois feuilles (Opérations, Par mois, Par catégorie),
 * dates et montants en vraies valeurs (triables, sommables), en-têtes figés et filtres.
 */
object XlsxExport {

    private sealed interface Cell
    private class S(val v: String) : Cell
    private class N(val v: Double, val style: Int) : Cell

    // Styles : 0 normal, 1 en-tête gras, 2 date, 3 montant en euros.
    private const val HEADER = 1
    private const val DATE = 2
    private const val EUR = 3
    private const val MONTH = 4

    private fun esc(s: String) = buildString {
        s.forEach { ch ->
            when {
                ch == '&' -> append("&amp;"); ch == '<' -> append("&lt;"); ch == '>' -> append("&gt;"); ch == '"' -> append("&quot;")
                ch < ' ' && ch != '\t' -> append(' ')
                else -> append(ch)
            }
        }
    }

    private fun col(i: Int): String { var n = i + 1; val sb = StringBuilder(); while (n > 0) { val r = (n - 1) % 26; sb.insert(0, 'A' + r); n = (n - 1) / 26 }; return sb.toString() }

    private fun excelDate(d: LocalDate) = (d.toEpochDay() + 25569).toDouble()

    private fun sheet(headers: List<String>, rows: List<List<Cell>>, widths: List<Int>): String {
        val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        sb.append("""<sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
        sb.append("<cols>"); widths.forEachIndexed { i, w -> sb.append("""<col min="${i + 1}" max="${i + 1}" width="$w" customWidth="1"/>""") }; sb.append("</cols>")
        sb.append("<sheetData>")
        val all = listOf(headers.map { S(it) as Cell }) + rows
        all.forEachIndexed { r, row ->
            sb.append("""<row r="${r + 1}">""")
            row.forEachIndexed { c, cell ->
                val ref = col(c) + (r + 1)
                when (cell) {
                    is S -> sb.append("""<c r="$ref" t="inlineStr"${if (r == 0) " s=\"$HEADER\"" else ""}><is><t xml:space="preserve">${esc(cell.v)}</t></is></c>""")
                    is N -> sb.append("""<c r="$ref" s="${cell.style}"><v>${cell.v}</v></c>""")
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData>")
        sb.append("""<autoFilter ref="A1:${col(headers.size - 1)}${all.size}"/>""")
        sb.append("</worksheet>")
        return sb.toString()
    }

    fun build(txs: List<TransactionEntity>, wallets: List<WalletEntity>, cats: List<CategoryEntity>): ByteArray {
        val w = wallets.associate { it.id to it.name }
        val c = cats.associate { it.id to it.name }
        val active = txs.filter { it.deletedAt == null }.sortedWith(compareBy({ it.dateEpochDay }, { it.id }))
        fun eur(cents: Long) = N(cents / 100.0, EUR)

        val ops = active.map { t ->
            val type = when (t.kind) { TxKind.INCOME -> "Revenu"; TxKind.EXPENSE -> if (t.amountCents > 0) "Remboursement" else "Dépense"; TxKind.TRANSFER -> "Virement interne" }
            listOf(N(excelDate(LocalDate.ofEpochDay(t.dateEpochDay)), DATE), S(w[t.walletId] ?: ""), S(type),
                S(t.categoryId?.let { c[it] } ?: ""), S(t.label), eur(t.amountCents), S(t.note))
        }

        val byMonth = active.filter { it.kind != TxKind.TRANSFER }.groupBy { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }.toSortedMap()
        val months = byMonth.map { (m, l) ->
            val inc = l.filter { it.kind == TxKind.INCOME }.sumOf { it.amountCents }
            val exp = -l.filter { it.kind == TxKind.EXPENSE }.sumOf { it.amountCents }
            listOf(N(excelDate(m.atDay(1)), MONTH), eur(inc), eur(exp), eur(inc - exp),
                N(if (inc > 0) ((inc - exp) * 1000 / inc) / 10.0 else 0.0, 0))
        }

        val last12 = YearMonth.from(LocalDate.now()).minusMonths(12)
        val byCat = active.filter { it.kind == TxKind.EXPENSE && YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)).isAfter(last12) }
            .groupBy { it.categoryId }.map { (id, l) -> Triple(id?.let { c[it] } ?: "Sans catégorie", -l.sumOf { it.amountCents }, l.size) }
            .sortedByDescending { it.second }
            .map { (name, total, n) -> listOf(S(name), eur(total), eur(total / 12), N(n.toDouble(), 0)) }

        val sheets = listOf(
            "Opérations" to sheet(listOf("Date", "Portefeuille", "Type", "Catégorie", "Libellé", "Montant", "Note"), ops, listOf(12, 22, 16, 24, 48, 14, 30)),
            "Par mois" to sheet(listOf("Mois", "Entrées", "Sorties", "Solde", "Taux d'épargne (%)"), months, listOf(12, 14, 14, 14, 18)),
            "Par catégorie (12 mois)" to sheet(listOf("Catégorie", "Total", "Moyenne par mois", "Opérations"), byCat, listOf(28, 14, 18, 12)),
        )

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, content: String) { z.putNextEntry(ZipEntry(name)); z.write(content.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
                sheets.indices.joinToString("") { """<Override PartName="/xl/worksheets/sheet${it + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" } + "</Types>")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""" +
                sheets.mapIndexed { i, (n, _) -> """<sheet name="${esc(n)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" }.joinToString("") + "</sheets></workbook>")
            put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                sheets.indices.joinToString("") { """<Relationship Id="rId${it + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${it + 1}.xml"/>""" } +
                """<Relationship Id="rId${sheets.size + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")
            put("xl/styles.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><numFmts count="3"><numFmt numFmtId="166" formatCode="mm/yyyy"/><numFmt numFmtId="164" formatCode="dd/mm/yyyy"/><numFmt numFmtId="165" formatCode="#,##0.00\ &quot;€&quot;;\-#,##0.00\ &quot;€&quot;"/></numFmts><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="5"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/><xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="166" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""")
            sheets.forEachIndexed { i, (_, xml) -> put("xl/worksheets/sheet${i + 1}.xml", xml) }
        }
        return out.toByteArray()
    }
}
