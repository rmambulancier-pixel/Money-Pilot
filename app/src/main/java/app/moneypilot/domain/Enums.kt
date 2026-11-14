package app.moneypilot.domain

/** Nature d'une ligne d'opération. */
enum class TxKind {
    /** Revenu : montant positif sur un portefeuille. */
    INCOME,
    /** Dépense : montant négatif sur un portefeuille. */
    EXPENSE,
    /**
     * Jambe d'un virement interne. Un virement = deux lignes liées par le même
     * transferGroupId : une négative (portefeuille source), une positive (destination).
     * Jamais comptées comme revenu ou dépense.
     */
    TRANSFER
}

enum class CategoryKind { EXPENSE, INCOME }

enum class WalletType(val label: String, val countsAsAvailable: Boolean) {
    COURANT("Compte courant", true),
    ESPECES("Espèces", true),
    EPARGNE("Épargne", false),
    AUTRE("Autre", true);
}
