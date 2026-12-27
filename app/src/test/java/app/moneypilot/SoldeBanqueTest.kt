package app.moneypilot

import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.LiveOpEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.DateRange
import app.moneypilot.domain.JointShare
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.TxKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Exemples inventés : un paiement que le solde de la banque contient déjà ne doit pas en être retiré une seconde fois. */
class SoldeBanqueTest {
    private val heure = 3_600_000L
    private fun op(id: Long, a: Long) = LiveOpEntity(id = id, postedAt = a, amountCents = -5_000, label = "Station", raw = "", parsed = true)
    private fun lien(uid: String, lu: Long?, solde: Long? = 1_000) =
        BankLinkEntity(accountUid = uid, walletId = 1, bankName = "Banque", accountLabel = uid, ibanMasked = "—", sessionId = "s",
            validUntilMillis = 0, lastSyncMillis = lu, lastBankBalanceCents = solde)

    @Test fun seulsLesPaiementsPosterieursAuSoldeSontRetires() {
        val ops = listOf(op(1, 9 * heure), op(2, 11 * heure))
        assertEquals(listOf(2L), LiveOps.horsSolde(ops, listOf(lien("a", 10 * heure))).map { it.id })
    }

    @Test fun laLectureLaPlusAncienneFaitFoi() {
        val ops = listOf(op(1, 9 * heure))
        assertEquals(1, LiveOps.horsSolde(ops, listOf(lien("a", 10 * heure), lien("b", 8 * heure))).size)
    }

    @Test fun sansSoldeLuRienNeChange() {
        val ops = listOf(op(1, 9 * heure))
        assertEquals(1, LiveOps.horsSolde(ops, emptyList()).size)
        assertEquals(1, LiveOps.horsSolde(ops, listOf(lien("a", 10 * heure, solde = null))).size)
    }

    @Test fun uneEmpreinteDePompeNeGonflePlusLesDepensesApresLaSynchro() {
        val zone = ZoneId.of("Europe/Paris")
        val jour = LocalDate.of(2026, 1, 10)
        val a = jour.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val ops = listOf(op(1, a))
        val liens = listOf(lien("a", a + heure))
        assertEquals(0, LiveOps.enCours(ops, emptyList(), mapOf(1L to emptyList()), liens, jour, zone).size)
        // Sans synchro depuis l'ouverture, les opérations en attente sont inconnues : on garde la notification.
        assertEquals(1, LiveOps.enCours(ops, emptyList(), emptyMap(), liens, jour, zone).size)
    }

    @Test fun unRemboursementDeCommercantNEstPasUnApport() {
        val d = LocalDate.of(2026, 1, 10)
        fun credit(label: String, note: String = "", cents: Long = 4_000) = TransactionEntity(
            walletId = 1, amountCents = cents, kind = TxKind.INCOME, categoryId = null, label = label, note = note, dateEpochDay = d.toEpochDay())
        val parts = JointShare.contributions(listOf(
            credit("SACHA MARTIN E.Leclerc"), credit("SACHA MARTIN", note = JointShare.REMBOURSEMENT_CARTE), credit("MORGANE DURAND", cents = 9_000),
        ), 1, DateRange(d, d))
        assertEquals(listOf("Morgane" to 9_000L), parts.map { it.who to it.cents })
    }

    @Test fun uneVerificationDeSecuriteNEstPasUnRevenu() {
        assertNull(LiveOps.parse("Vous avez reçu un virement", "Nous effectuons des vérifications de sécurité. Un montant de 12 € sera crédité."))
    }
}
