package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.PlanDuMois
import app.moneypilot.domain.SalaireAttendu
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Lot B : salaire attendu (MesHeures) et plan du mois. Montants, dates et libellés inventés. */
class LotBTest {
    private val courant = WalletEntity(1, "Compte A", WalletType.COURANT, 0)
    private val epargne = WalletEntity(2, "Épargne", WalletType.EPARGNE, 0)
    private val salaire = CategoryEntity(5, "Salaire", CategoryKind.INCOME)
    private var nextId = 1000L

    private fun tx(w: Long, cents: Long, label: String, date: String, cat: Long? = null, kind: TxKind? = null, group: String? = null) =
        TransactionEntity(nextId++, w, cents, kind ?: if (cents < 0) TxKind.EXPENSE else TxKind.INCOME, cat, label,
            dateEpochDay = LocalDate.parse(date).toEpochDay(), transferGroupId = group)

    private fun doc(vararg r: SalaireAttendu.Releve) = SalaireAttendu.Document(1, "2026-12-22T11:00:00+01:00", r.toList())

    // ---------- Salaire attendu ----------

    @Test fun contratVersion1Lu() {
        val d = SalaireAttendu.parse("""{"version":1,"genere":"x","releves":[{"debut":"2026-11-10","fin":"2026-12-07","netAttenduCents":181234,"source":"estimation","inconnu":1}]}""")!!
        assertEquals(181234L, d.releves.single().netAttenduCents)
        assertFalse(d.releves.single().bulletin)
        assertNull(SalaireAttendu.parse("pas du json"))
        assertNull(SalaireAttendu.parse("""{"version":0,"releves":[]}"""))
    }

    @Test fun conformeAvecBulletin() {
        val txs = listOf(tx(1, 1765_12, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-11-14", cat = 5))
        val c = SalaireAttendu.comparer(doc(SalaireAttendu.Releve("2026-10-13", "2026-11-09", 1765_12, "bulletin")), txs, listOf(salaire),
            LocalDate.parse("2026-12-22")).single()
        assertEquals(SalaireAttendu.Etat.CONFORME, c.etat)
        assertEquals(0L, c.ecartCents)
        assertEquals("Versé 1 765,12 €, conforme au net du bulletin. La justesse du bulletin se suit dans les Écarts de MesHeures.",
            SalaireAttendu.phrase(c).replace('\u00A0', ' ').replace('\u202F', ' '))
        val estime = SalaireAttendu.comparer(doc(SalaireAttendu.Releve("2026-10-13", "2026-11-09", 1765_12)), txs, listOf(salaire), LocalDate.parse("2026-12-22")).single()
        assertEquals("Versé 1 765,12 €, conforme à l'estimation de MesHeures.", SalaireAttendu.phrase(estime).replace('\u00A0', ' ').replace('\u202F', ' '))
        // Jamais « à le » ni « de le » dans les phrases.
        listOf(c, estime).forEach { assertFalse(SalaireAttendu.phrase(it).contains(" à le ") || SalaireAttendu.phrase(it).contains(" de le ")) }
    }

    @Test fun avanceEtSoldeAdditionnes() {
        // Avance puis solde du même employeur dans les 4 semaines après la fin du relevé.
        val txs = listOf(tx(1, 500_00, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-12-10", cat = 5), tx(1, 1312_34, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-12-28", cat = 5))
        val c = SalaireAttendu.comparer(doc(SalaireAttendu.Releve("2026-11-10", "2026-12-07", 1812_34)), txs, listOf(salaire), LocalDate.parse("2027-01-10")).single()
        assertEquals(2, c.versements.size)
        assertEquals(SalaireAttendu.Etat.CONFORME, c.etat)
    }

    @Test fun enCoursPuisEcartConstate() {
        val r = SalaireAttendu.Releve("2026-11-10", "2026-12-07", 1812_34)
        val txs = listOf(tx(1, 1700_00, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-12-12", cat = 5))
        val avant = SalaireAttendu.comparer(doc(r), txs, listOf(salaire), LocalDate.parse("2026-12-22")).single()
        assertEquals(SalaireAttendu.Etat.EN_COURS, avant.etat)
        val apres = SalaireAttendu.comparer(doc(r), txs, listOf(salaire), LocalDate.parse("2027-01-06")).single()
        assertEquals(SalaireAttendu.Etat.ECART, apres.etat)
        assertEquals(-112_34L, apres.ecartCents)
        val phrase = SalaireAttendu.phrase(apres)
        assertTrue(phrase.contains("non classée"))
        assertFalse(phrase.contains("réclam") || phrase.contains("créance") || phrase.contains("dû"))
    }

    @Test fun versementHorsFenetreOuAutreEmployeurIgnore() {
        val txs = listOf(
            tx(1, 1812_34, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-12-07", cat = 5), // le jour de fin : relevé précédent
            tx(1, 1812_34, "VIR SEPA EMPLOYEUR EXEMPLE", "2027-01-05", cat = 5), // après 28 jours
            tx(1, 1812_34, "REMBOURSEMENT EXEMPLE", "2026-12-12"),              // pas l'employeur
            tx(1, 50_00, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-12-12", cat = 5),   // frais (sous 100 €)
        )
        val c = SalaireAttendu.comparer(doc(SalaireAttendu.Releve("2026-11-10", "2026-12-07", 1812_34)), txs, listOf(salaire), LocalDate.parse("2027-01-10")).single()
        assertEquals(0L, c.recuCents)
        assertEquals(SalaireAttendu.Etat.ECART, c.etat)
    }

    @Test fun alerteSeulementFenetreClose() {
        val wallets = listOf(courant)
        val txs = listOf(tx(1, 1700_00, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-12-12", cat = 5))
        val d = doc(SalaireAttendu.Releve("2026-11-10", "2026-12-07", 1812_34, "bulletin"))
        fun alerts(today: String) = Alerts.list(wallets, listOf(salaire), txs, emptyList(), emptyList(), emptyList(), LocalDate.parse(today), 0L, paie = d)
            .filter { it.kind == Alerts.Kind.PAY }
        assertTrue(alerts("2026-12-22").isEmpty())
        val a = alerts("2027-01-06").single()
        assertEquals(Alerts.Level.WATCH, a.level)
        assertTrue(a.title.contains("−112,34") || a.title.contains("-112,34"))
        // Sans MesHeures : aucune alerte de paie.
        assertTrue(Alerts.list(wallets, listOf(salaire), txs, emptyList(), emptyList(), emptyList(), LocalDate.parse("2027-01-06"), 0L)
            .none { it.kind == Alerts.Kind.PAY })
    }

    // ---------- Plan du mois ----------

    private val today = LocalDate.parse("2026-12-10")
    private val paie = LocalDate.parse("2026-12-10")
    private val prochaine = LocalDate.parse("2027-01-10")

    /** 1 500 € sur le compte, loyer de 600 € repéré le 15 de chaque mois depuis juin. */
    private fun historique(): List<TransactionEntity> {
        val l = ArrayList<TransactionEntity>()
        l += tx(1, 1500_00 + 6 * 600_00, "Dépôt initial", "2026-05-20")
        for (m in 6..11) l += tx(1, -600_00, "PRLV SEPA FONCIERE EXEMPLE", "2026-%02d-15".format(m), cat = 7)
        return l
    }

    /** Le plan part du tableau commun : cycle fixe au 10, sans salaire repéré. */
    private fun plan(wallets: List<app.moneypilot.data.db.WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity> = emptyList(),
        epargneCents: Long = 0, cats: List<app.moneypilot.data.db.CategoryEntity> = emptyList()) =
        PlanDuMois.proposer(app.moneypilot.domain.Tableau.calculer(wallets, txs, rules, cats, app.moneypilot.domain.PayCycle.Config(app.moneypilot.domain.PayCycle.Mode.FIXED, 10), today,
            epargnePrevueCents = epargneCents), paie, 1800_00, prochaine)

    @Test fun repartitionDuMois() {
        val p = plan(listOf(courant, epargne), historique(), epargneCents = 200_00)
        assertEquals(1500_00L, p.disponibleCents)
        assertEquals(listOf("2026-12-15"), p.charges.map { it.date.toString() })
        assertEquals(600_00L, p.chargesCents)
        assertEquals(700_00L, p.vieCouranteCents)
        assertEquals(31, p.jours(today))
        assertEquals(700_00L / 31, p.parJourCents(today))
        assertFalse(p.deficit)
        assertEquals(900_00L, p.epargneMaxCents)
    }

    @Test fun epargneRameneeAuPossibleEtDeficit() {
        val p = plan(listOf(courant), historique())
        assertEquals(0L, PlanDuMois.epargneProposee(null, p))
        val pilote = app.moneypilot.domain.SavingsPilot.Suggestion(courant, "Paie", paie, 1800_00, 1000_00, 180_00, 0, paie, 0)
        assertEquals(900_00L, PlanDuMois.epargneProposee(pilote, p))
        assertEquals(300_00L, PlanDuMois.epargneProposee(pilote.copy(amountCents = 300_00), p))
        assertTrue(p.copy(epargneCents = 1000_00).deficit)
        assertEquals(0L, p.copy(epargneCents = 1000_00).parJourCents(today))
    }

    @Test fun prochainePaieRepereeNestPasUneRentree() {
        val cats = listOf(salaire)
        val txs = historique() + (6..12).map { tx(1, 1800_00, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-%02d-09".format(it), cat = 5) }
        val p = plan(listOf(courant), txs, cats = cats)
        assertEquals(0L, p.rentreesCents)
    }

    @Test fun avanceAttendueCompteeCommeRentree() {
        val regle = RecurringRuleEntity(30, "Avance exemple", TxKind.INCOME, 400_00, 5, 1, 25, LocalDate.parse("2026-01-01").toEpochDay())
        val p = plan(listOf(courant), historique(), listOf(regle), cats = listOf(salaire))
        assertEquals(400_00L, p.rentreesCents)
        assertEquals(1500_00L + 400_00 - 600_00, p.vieCouranteCents)
    }

    @Test fun validationEtSuivi() {
        val txs = historique()
        val p = plan(listOf(courant, epargne), txs, epargneCents = 200_00)
        val v = PlanDuMois.valider(p, today)
        assertEquals(v, PlanDuMois.decode(PlanDuMois.encode(v)))
        assertTrue(PlanDuMois.actif(v, LocalDate.parse("2027-01-09")))
        assertFalse(PlanDuMois.actif(v, prochaine))
        assertNull(PlanDuMois.decode(""))
        // Après : courses 120 €, loyer du plan 600 € (hors vie courante), 200 € versés en épargne.
        val apres = txs + listOf(
            tx(1, -120_00, "SUPERMARCHE EXEMPLE", "2026-12-12"),
            tx(1, -600_00, "PRLV SEPA FONCIERE EXEMPLE", "2026-12-15", cat = 7),
            tx(1, -200_00, "Vers épargne", "2026-12-11", kind = TxKind.TRANSFER, group = "g1"),
            tx(2, 200_00, "Depuis compte", "2026-12-11", kind = TxKind.TRANSFER, group = "g1"),
        )
        val s = PlanDuMois.suivre(v, listOf(courant, epargne), apres, LocalDate.parse("2026-12-20"))
        assertEquals(120_00L, s.depenseCents)
        assertEquals(580_00L, s.resteCents)
        assertEquals(21, s.jours)
        assertEquals(580_00L / 21, s.parJourCents)
        assertEquals(200_00L, s.epargneFaiteCents)
        assertFalse(s.depasse)
    }

    @Test fun dernierSalaireDesTrenteCinqJours() {
        val txs = listOf(
            tx(1, 1800_00, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-10-09", cat = 5),
            tx(1, 1750_00, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-11-09", cat = 5),
            tx(1, 60_00, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-11-20", cat = 5),   // frais : ignoré
            tx(1, 2000_00, "VIREMENT AMI EXEMPLE", "2026-11-25"),               // pas l'employeur
        )
        assertEquals(1750_00L, PlanDuMois.dernierSalaire(txs, listOf(salaire), LocalDate.parse("2026-12-10"))!!.amountCents)
        assertNull(PlanDuMois.dernierSalaire(txs, listOf(salaire), LocalDate.parse("2026-12-20")))
    }

    @Test fun paieEnDeuxVersementsAdditionnee() {
        val txs = listOf(
            tx(1, 1316_71, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-12-03", cat = 5),
            tx(1, 1000_00, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-12-09", cat = 5),
            tx(1, 1621_44, "VIR SEPA EMPLOYEUR EXEMPLE", "2026-11-03", cat = 5),  // paie précédente : hors des 10 jours
        )
        val v = PlanDuMois.versementsPaie(txs, listOf(salaire), LocalDate.parse("2026-12-09"))
        assertEquals(listOf(1316_71L, 1000_00L), v.map { it.amountCents })
        assertEquals(2316_71L, v.sumOf { it.amountCents })
    }
}
