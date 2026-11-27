package app.moneypilot

import app.moneypilot.domain.LiveOps
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V081Test {
    /** Les 14 notifications « non comprises » du rapport du 27/11 : aucune n'est un paiement, aucune ne doit être gardée. */
    @Test fun notifications_du_rapport_jetees() {
        listOf(
            "Gagnez 20x plus de RevPoints chez UNIQLO · Profitez des offres du Black Friday sur les collections femme, homme et enfant.",
            "Jusqu'à 200 € vous attend · Parrainez des amis sur Revolut et recevez jusqu'à 200 € pour chaque inscription éligible, jusqu'au 8 décembre. Voir CG.",
            "Épargne jointe pas ouverte 🔔 · Vous n'avez pas fourni les informations nécessaires à l'ouverture d'un compte d'épargne joint.",
            "Restez en sécurité pendant le transfert de votre compte · Nous ne vous demanderons jamais votre code PIN",
            "Solde inférieur à €30 👀 · Si vous le pouvez, rechargez dès maintenant afin que votre prochaine transaction puisse être traitée.",
            "Boostez vos points, décollez plus tôt · Activez la petite monnaie, achetez 50 RevPoints à chaque dépense de 1 €, et réservez ce voyage tant attendu. Voir CG.",
            "MRK price is up 4.5% · Merck price changed by +4.5% alongside a positive cancer trial result",
            "BTC atteint son cours le plus bas sur 52 semaines · Le cours de BTC est descendu à \$55,688.",
            "Votre carte cadeau vous attend · Utilisez vos RevPoints pour économiser chez des marques comme Amazon, Uber Eats et bien d'autres. Voir CG.",
            "Invitez des amis · Gagnez jusqu'à 200 € pour chaque ami éligible qui s'inscrit sur Revolut jusqu'au 8 décembre. Voir CG.",
        ).forEach { assertFalse(it, LiveOps.worthKeeping(it, null)) }
    }

    @Test fun paiements_et_inconnus_gardes() {
        assertTrue(LiveOps.worthKeeping("Carrefour", "Vous avez payé 12,50 € chez Carrefour"))
        // Format jamais vu mais avec un montant : gardé pour pouvoir apprendre à le lire.
        assertTrue(LiveOps.worthKeeping("Débit différé", "Montant prélevé 0,00 € puis 18,40 €"))
    }
}
