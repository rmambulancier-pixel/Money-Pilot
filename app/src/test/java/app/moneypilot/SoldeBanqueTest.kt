package app.moneypilot

import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.LiveOpEntity
import app.moneypilot.domain.LiveOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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

    @Test fun uneVerificationDeSecuriteNEstPasUnRevenu() {
        assertNull(LiveOps.parse("Vous avez reçu un virement", "Nous effectuons des vérifications de sécurité. Un montant de 12 € sera crédité."))
    }
}
