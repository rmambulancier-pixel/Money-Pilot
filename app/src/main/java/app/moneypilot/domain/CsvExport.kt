package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate

/** Export lisible par Excel / LibreOffice : séparateur « ; », virgule décimale, UTF-8 avec BOM. */
object CsvExport {
    private fun cell(s: String) = "\"" + s.replace("\"", "\"\"").replace("\n", " ") + "\""

    fun build(txs: List<TransactionEntity>, wallets: List<WalletEntity>, cats: List<CategoryEntity>): String {
        val w = wallets.associate { it.id to it.name }
        val c = cats.associate { it.id to it.name }
        val sb = StringBuilder("\uFEFFDate;Portefeuille;Type;Catégorie;Libellé;Montant;Note\r\n")
        txs.filter { it.deletedAt == null }.sortedWith(compareBy({ it.dateEpochDay }, { it.id })).forEach { t ->
            val type = when (t.kind) { TxKind.INCOME -> "Revenu"; TxKind.EXPENSE -> "Dépense"; TxKind.TRANSFER -> "Virement interne" }
            val amount = (if (t.amountCents < 0) "-" else "") + Money.toInput(t.amountCents)
            sb.append(listOf(LocalDate.ofEpochDay(t.dateEpochDay).toString(), cell(w[t.walletId] ?: ""), type,
                cell(t.categoryId?.let { c[it] } ?: ""), cell(t.label), amount, cell(t.note)).joinToString(";")).append("\r\n")
        }
        return sb.toString()
    }
}
