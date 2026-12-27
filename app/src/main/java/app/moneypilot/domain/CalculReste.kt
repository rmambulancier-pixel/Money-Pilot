package app.moneypilot.domain

/**
 * « D'où vient ce chiffre » : les lignes dont la somme est exactement le montant affiché en tête de l'accueil.
 *
 * Trois cas, comme dans [SafeToSpend] : le budget de la période fait le chiffre ; les comptes le limitent (ou le
 * complètent) ; ou la réserve n'est entamée qu'à hauteur du besoin du foyer, et le surplus des comptes est laissé de côté.
 */
object CalculReste {

    enum class Poste {
        REVENUS, DEPENSES, COMPTES, PAS_PASSES, RENTREES, AVANCE, A_PAYER, EPARGNE, PREVU, LAISSE
    }

    enum class Base {
        /** Revenus de la période moins ce qui en est parti. */
        BUDGET,
        /** Les revenus autoriseraient plus que ce que les comptes contiennent. */
        COMPTES_LIMITE,
        /** Il reste un peu d'avant la paie, compté avec le reste. */
        RELIQUAT,
        /** Les revenus sont dépensés ou ne suffisent pas : on vit sur la réserve. */
        RESERVE,
    }

    data class Ligne(val poste: Poste, val cents: Long)

    /** [totalCents] est la somme des lignes ; négatif quand il manque de l'argent. */
    data class Calcul(val base: Base, val lignes: List<Ligne>, val totalCents: Long)

    fun de(safe: SafeToSpend.Result, resteCents: Long, epargneCents: Long, prevuCents: Long): Calcul {
        val d = safe.detail
        val vitSurReserve = safe.mode == SafeToSpend.Mode.RESERVE || safe.mode == SafeToSpend.Mode.NOTHING
        fun reserve() = listOf(Ligne(Poste.EPARGNE, -epargneCents), Ligne(Poste.PREVU, -prevuCents))
        // Une ligne nulle n'apprend rien, sauf « à payer » : savoir qu'il n'y a plus rien à payer compte.
        fun utiles(l: List<Ligne>) = l.filter { it.cents != 0L || it.poste == Poste.A_PAYER }

        if (!vitSurReserve && resteCents == safe.budgetCents) {
            return Calcul(Base.BUDGET, utiles(listOf(
                Ligne(Poste.REVENUS, d.revenus), Ligne(Poste.DEPENSES, -d.depenses),
                Ligne(Poste.PAS_PASSES, d.enDirect + d.enAttente), Ligne(Poste.RENTREES, d.rentreesBudget),
                Ligne(Poste.AVANCE, d.avance), Ligne(Poste.A_PAYER, -d.aPayerBudget),
            ) + reserve()), resteCents)
        }
        val surComptes = listOf(
            Ligne(Poste.COMPTES, d.comptes), Ligne(Poste.PAS_PASSES, d.enDirectComptes), Ligne(Poste.RENTREES, d.rentrees),
            Ligne(Poste.AVANCE, d.avanceComptes), Ligne(Poste.A_PAYER, -d.aPayer),
        ) + reserve()
        // Rien à dépenser parce que les comptes ne couvrent pas : on montre combien il manque.
        val total = if (resteCents == 0L && safe.cashCents < 0) safe.cashCents else resteCents
        val lignes = surComptes + Ligne(Poste.LAISSE, total - safe.cashCents)
        val base = when {
            vitSurReserve || safe.budgetCents <= 0 -> Base.RESERVE
            resteCents > safe.budgetCents && total == safe.cashCents -> Base.RELIQUAT
            resteCents > safe.budgetCents -> Base.RESERVE
            else -> Base.COMPTES_LIMITE
        }
        return Calcul(base, utiles(lignes), total)
    }
}
