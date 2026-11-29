package app.moneypilot.export

import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.DateRange
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.SavingsPlan
import app.moneypilot.domain.Subscriptions
import app.moneypilot.domain.TxKind
import java.io.ByteArrayOutputStream
import java.time.LocalDate

/** Rapport d'une période en PDF (A4), dessiné sur le téléphone : bilan, catégories, plus grosses dépenses, pistes d'économies. */
object PdfReport {

    fun build(
        title: String, period: DateRange, previous: DateRange,
        wallets: List<WalletEntity>, cats: List<CategoryEntity>, txs: List<TransactionEntity>, plan: SavingsPlan.Plan?,
    ): ByteArray {
        val doc = PdfDocument()
        val W = 595f; val H = 842f; val M = 44f
        var pageNo = 0
        var page = doc.startPage(PdfDocument.PageInfo.Builder(W.toInt(), H.toInt(), ++pageNo).create())
        var c = page.canvas
        var y = M

        val blue = Color.rgb(0x2F, 0x6B, 0xFF); val green = Color.rgb(0x16, 0x97, 0x5A); val red = Color.rgb(0xD9, 0x3A, 0x3A); val grey = Color.rgb(0x5A, 0x64, 0x78)
        fun paint(size: Float, color: Int = Color.rgb(0x12, 0x17, 0x22), bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT; textAlign = align
        }
        fun newPageIfNeeded(need: Float) {
            if (y + need <= H - M) return
            doc.finishPage(page)
            page = doc.startPage(PdfDocument.PageInfo.Builder(W.toInt(), H.toInt(), ++pageNo).create())
            c = page.canvas; y = M
        }
        fun text(s: String, p: Paint, x: Float = M) { c.drawText(s, x, y, p) }
        fun section(s: String) { newPageIfNeeded(40f); y += 22f; text(s, paint(14f, blue, bold = true)); y += 8f; c.drawLine(M, y, W - M, y, paint(1f, Color.rgb(0xE1, 0xE5, 0xEE)).apply { strokeWidth = 1f }); y += 16f }

        // En-tête
        c.drawRect(0f, 0f, W, 96f, paint(1f, blue))
        y = 44f; text("MoneyPilot", paint(22f, Color.WHITE, bold = true))
        y = 70f; text(title + " · " + PayCycle.short(period.start) + " → " + PayCycle.short(period.end) + " " + period.end.year, paint(12f, Color.WHITE))
        y = 124f

        val s = FinanceEngine.monthSummary(txs, period)
        val p = FinanceEngine.monthSummary(txs, previous)
        val cols = listOf(
            Triple("Entrées", s.incomeCents, green), Triple("Sorties", s.expenseCents, red), Triple("Solde", s.netCents, if (s.netCents >= 0) green else red),
        )
        val cw = (W - 2 * M - 20f) / 3
        cols.forEachIndexed { i, (label, v, col) ->
            val x = M + i * (cw + 10f)
            c.drawRoundRect(RectF(x, y - 18f, x + cw, y + 42f), 12f, 12f, paint(1f, Color.rgb(0xF3, 0xF5, 0xFA)))
            c.drawText(label, x + 12f, y, paint(10f, grey))
            c.drawText(Money.format(v), x + 12f, y + 26f, paint(17f, col, bold = true))
        }
        y += 66f
        val rate = if (s.incomeCents > 0) s.netCents * 100 / s.incomeCents else 0
        text("Taux d'épargne : $rate %. Période précédente : entrées ${Money.format(p.incomeCents)}, sorties ${Money.format(p.expenseCents)}.", paint(10f, grey))

        // Catégories
        section("Dépenses par catégorie")
        val name = cats.associate { it.id to it.name }
        val byCat = FinanceEngine.expensesByCategory(txs, period).entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(12)
        val prevCat = FinanceEngine.expensesByCategory(txs, previous)
        val max = byCat.maxOfOrNull { it.value } ?: 1L
        byCat.forEach { (id, v) ->
            newPageIfNeeded(22f)
            text((id?.let { name[it] } ?: "Sans catégorie").take(26), paint(10.5f))
            val bx = M + 170f; val bw = W - 2 * M - 170f - 150f
            c.drawRoundRect(RectF(bx, y - 9f, bx + bw, y + 1f), 5f, 5f, paint(1f, Color.rgb(0xE6, 0xEA, 0xF2)))
            c.drawRoundRect(RectF(bx, y - 9f, bx + bw * v / max, y + 1f), 5f, 5f, paint(1f, blue))
            text(Money.format(v), paint(10.5f, bold = true, align = Paint.Align.RIGHT), W - M - 70f)
            val before = prevCat[id] ?: 0L
            if (before > 0) {
                val d = (v - before) * 100 / before
                text("${if (d >= 0) "+" else ""}$d %", paint(9.5f, if (d > 0) red else green, align = Paint.Align.RIGHT), W - M)
            }
            y += 20f
        }

        // Plus grosses dépenses
        section("Plus grosses dépenses")
        txs.filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && it.amountCents < 0 && LocalDate.ofEpochDay(it.dateEpochDay) in period }
            .sortedBy { it.amountCents }.take(10).forEach { t ->
                newPageIfNeeded(18f)
                val d = LocalDate.ofEpochDay(t.dateEpochDay)
                text("%02d/%02d".format(d.dayOfMonth, d.monthValue), paint(10f, grey))
                text(t.label.take(52), paint(10.5f), M + 44f)
                text(Money.format(t.amountCents), paint(10.5f, red, align = Paint.Align.RIGHT), W - M)
                y += 17f
            }

        // Abonnements
        val subs = Subscriptions.detect(txs, cats, period.end)
        if (subs.subs.isNotEmpty()) {
            section("Abonnements")
            text("${subs.subs.size} abonnements actifs : ${Money.format(subs.monthlyCents)} par mois, ${Money.format(subs.yearlyCents)} par an.", paint(10.5f))
            y += 16f
        }

        // Pistes
        if (plan != null && plan.ideas.any { it.monthlyCents > 0 }) {
            section("Pistes d'économies")
            text("Jusqu'à ${Money.format(plan.spendLessCents)} par mois en dépensant moins.", paint(10.5f, green, bold = true)); y += 18f
            plan.ideas.filter { it.monthlyCents > 0 }.take(8).forEach { i ->
                newPageIfNeeded(18f)
                text("• " + i.title.take(60), paint(10.5f))
                text(Money.format(i.monthlyCents) + "/mois", paint(10.5f, green, align = Paint.Align.RIGHT), W - M)
                y += 17f
            }
        }

        y = H - 24f
        text("Généré le ${LocalDate.now()} sur le téléphone. Aucune donnée n'a été envoyée.", paint(8.5f, grey))
        doc.finishPage(page)
        val out = ByteArrayOutputStream()
        doc.writeTo(out); doc.close()
        return out.toByteArray()
    }
}
