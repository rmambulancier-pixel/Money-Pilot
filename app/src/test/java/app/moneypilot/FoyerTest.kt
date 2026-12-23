package app.moneypilot

import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.AiPrompts
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Echange
import app.moneypilot.domain.Echeancier
import app.moneypilot.domain.Foyer
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.PlanDuMois
import app.moneypilot.domain.QuestionEngine
import app.moneypilot.domain.Resume
import app.moneypilot.domain.Rythme
import app.moneypilot.domain.SafeToSpend
import app.moneypilot.domain.SavingsPilot
import app.moneypilot.domain.Tableau
import app.moneypilot.domain.Text
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Budget du foyer. Tout est inventé : paie le 5, loyer de 400 € le 8, courses le lundi, une semaine à 140 € puis une à 280 €.
 * Semaine habituelle : 210 € (30 € par jour) ; semaine économe : 140 € (20 € par jour).
 */
class FoyerTest {
    private val salaire = CategoryEntity(1, "Salaire", CategoryKind.INCOME)
    private val courses = CategoryEntity(2, "Alimentation", CategoryKind.EXPENSE)
    private val logement = CategoryEntity(3, "Logement", CategoryKind.EXPENSE)
    private val voyages = CategoryEntity(4, "Voyages", CategoryKind.EXPENSE)
    private val abos = CategoryEntity(5, "Télécom et abonnements", CategoryKind.EXPENSE)
    private val enfants = CategoryEntity(6, "Enfants et famille", CategoryKind.EXPENSE)
    private val animaux = CategoryEntity(7, "Animaux", CategoryKind.EXPENSE)
    private val revente = CategoryEntity(8, Echange.RESALE_CATEGORY, CategoryKind.EXPENSE)
    private val recus = CategoryEntity(9, "Virements reçus", CategoryKind.INCOME)
    private val cats = listOf(salaire, courses, logement, voyages, abos, enfants, animaux, revente, recus)

    private val mercredi = LocalDate.parse("2026-12-09")
    private val cycle = PayCycle.Config(PayCycle.Mode.FIXED, 5)
    private var id = 1L

    private fun tx(date: LocalDate, cents: Long, label: String, cat: CategoryEntity?, wallet: Long = 1, kind: TxKind? = null, regle: Long? = null, groupe: String? = null) =
        TransactionEntity(id++, wallet, cents, kind ?: if (cents < 0) TxKind.EXPENSE else TxKind.INCOME, cat?.id, label,
            dateEpochDay = date.toEpochDay(), recurringRuleId = regle, transferGroupId = groupe)

    /** Six mois de vie du foyer jusqu'à [today], semaine en cours comprise (100 € le lundi 7 décembre). */
    private fun vie(today: LocalDate = mercredi): List<TransactionEntity> = buildList {
        for (m in 7..12) {
            add(tx(LocalDate.of(2026, m, 5), 1_400_00, "VIR SALAIRE EXEMPLE", salaire))
            add(tx(LocalDate.of(2026, m, 8), -400_00, "PRLV SEPA FONCIERE EXEMPLE", logement))
        }
        var lundi = LocalDate.parse("2026-07-06"); var i = 0
        while (lundi.isBefore(LocalDate.parse("2026-12-07"))) { add(tx(lundi, if (i++ % 2 == 0) -140_00 else -280_00, "MARCHE EXEMPLE", courses)); lundi = lundi.plusWeeks(1) }
        add(tx(LocalDate.parse("2026-12-07"), -100_00, "MARCHE EXEMPLE", courses))
    }.filter { it.dateEpochDay <= today.toEpochDay() }

    /** Compte courant dont le solde vaut exactement [solde] une fois les opérations passées. */
    private fun compte(solde: Long, txs: List<TransactionEntity>) =
        WalletEntity(1, "Compte A", WalletType.COURANT, solde - txs.filter { it.walletId == 1L }.sumOf { it.amountCents })
    private val livret = WalletEntity(2, "Livret", WalletType.EPARGNE, 0)

    private fun tableau(solde: Long, txs: List<TransactionEntity> = vie(), today: LocalDate = mercredi, rules: List<RecurringRuleEntity> = emptyList(),
        enDirect: Long = 0, exclus: Set<String> = emptySet(), epargne: Long = 0, cfg: PayCycle.Config = cycle) =
        Tableau.calculer(listOf(compte(solde, txs), livret), txs, rules, cats, cfg, today, enDirect, 0, exclus, epargne)

    // ---------- Besoin ----------

    @Test fun semaineHabituelleEtEconome() {
        val b = tableau(600_00).situation.besoin!!
        assertEquals(12, b.semaines)
        assertEquals(210_00L, b.semaineCents)
        assertEquals(140_00L, b.economeCents)
        assertEquals(30_00L, b.jourCents)
    }

    @Test fun uneGrosseDepenseIsoleeNeDeplacePasLHabitude() {
        val b = tableau(600_00, vie() + tx(LocalDate.parse("2026-11-20"), -900_00, "REPARATION EXEMPLE", null)).situation.besoin!!
        assertEquals(210_00L, b.semaineCents)
    }

    @Test fun habitudeEtEconomieMesureesSurDeVraiesSemaines() {
        fun semaines(vararg euros: Int) = euros.mapIndexed { i, e -> Rythme.SemaineVecue(LocalDate.parse("2026-09-14").plusWeeks(i.toLong()), e * 100L, false) }
        val b = Rythme.besoin(semaines(1_000, 100, 300, 200, 900, 90, 300, 200, 1_100, 110, 300, 200))!!
        assertEquals("moyenne des six semaines du milieu", 250_00L, b.semaineCents)
        assertEquals("moyenne des trois semaines les moins chères, vraiment vécues", 100_00L, b.economeCents)
        assertNull(Rythme.besoin(semaines(100, 200, 300, 400, 500)))
    }

    @Test fun historiqueCourtPasDeVerdict() {
        val recent = vie().filter { it.dateEpochDay >= LocalDate.parse("2026-11-09").toEpochDay() }
        val s = tableau(600_00, recent).situation
        assertNull(s.besoin); assertNull(s.verdict); assertFalse(s.aSignaler)
        assertNull(Rythme.phrase(s))
        assertEquals(600_00L, s.resteCents)
    }

    @Test fun prelevementsContratsEtVoyagesHorsVieCourante() {
        val txs = vie() + (7..11).map { tx(LocalDate.of(2026, it, 16), -45_00, "PRLV SEPA MUTUELLE EXEMPLE", null) } +
            tx(LocalDate.parse("2026-11-18"), -500_00, "SEJOUR EXEMPLE", voyages) + tx(LocalDate.parse("2026-11-19"), -60_00, "GROSSISTE EXEMPLE", revente)
        val w = listOf(compte(600_00, txs), livret)
        val vie = Rythme.Filtre(w, txs, cats, mercredi)
        assertEquals(setOf("MARCHE EXEMPLE"), txs.filter { vie(it) }.map { it.label }.toSet())
        // Écarté par l'utilisateur (« Ignorer ») : ce n'est plus un prélèvement, donc une dépense courante.
        val cle = Echeancier.exclusion("-" + Text.merchantKey("PRLV SEPA MUTUELLE EXEMPLE"), 1)
        assertTrue(txs.filter { Rythme.Filtre(w, txs, cats, mercredi, setOf(cle))(it) }.any { it.label.contains("MUTUELLE") })
    }

    @Test fun remboursementDeduitDeLaVieCourante() {
        val lundi = LocalDate.parse("2026-11-30")
        val sans = tableau(600_00).situation.semaines.first { it.debut == lundi }.depenseCents
        val avec = tableau(600_00, vie() + tx(lundi.plusDays(1), 35_00, "REMBOURSEMENT EXEMPLE", courses, kind = TxKind.EXPENSE)).situation.semaines.first { it.debut == lundi }.depenseCents
        assertEquals(sans - 35_00, avec)
    }

    // ---------- Verdict : 27 jours à tenir, du 9 décembre au 4 janvier ----------

    @Test fun caTient() {
        val s = tableau(900_00).situation
        assertEquals(27, s.jours)
        assertEquals(Rythme.Verdict.TIENT, s.verdict)
        assertNull(s.rupture)
        assertEquals(900_00L - 27 * 30_00, s.margeCents)
        assertTrue(Rythme.phrase(s)!!.contains("ça tient jusqu'à la paie"))
    }

    @Test fun serreSiSeulesLesSemainesEconomesPassent() {
        val s = tableau(600_00).situation
        assertEquals(Rythme.Verdict.SERRE, s.verdict)
        assertEquals(LocalDate.parse("2026-12-29"), s.rupture)          // 20 jours pleins à 30 €, plus rien le 21e
        assertEquals(7, s.joursSansRien)
        assertEquals(210_00L, s.manqueCents)
        assertEquals(0L, s.manqueEconomeCents)
        assertTrue(s.aSignaler)
        assertTrue(Rythme.phrase(s)!!.contains("7 jours avant la paie"))
    }

    @Test fun neTientPasMemeEnEconomisant() {
        val s = tableau(500_00).situation
        assertEquals(Rythme.Verdict.NE_TIENT_PAS, s.verdict)
        assertEquals(LocalDate.parse("2026-12-25"), s.rupture)
        assertEquals(27 * 20_00L - 500_00, s.manqueEconomeCents)
    }

    @Test fun depenseDuJourDejaComptee() {
        val txs = vie() + tx(mercredi, -50_00, "MARCHE EXEMPLE", courses)
        assertEquals(LocalDate.parse("2026-12-30"), tableau(600_00, txs).situation.rupture)
    }

    @Test fun paiementEnDirectRetireDuResteEtDeLaSemaine() {
        val s = tableau(600_00, enDirect = -40_00).situation
        assertEquals(560_00L, s.resteCents)
        assertEquals(140_00L, s.depenseSemaineCents)
    }

    @Test fun ruptureLaVeilleDeLaPaieNonSignalee() {
        val s = tableau(27 * 30_00L - 10_00).situation
        assertEquals(LocalDate.parse("2027-01-04"), s.rupture)
        assertEquals(1, s.joursSansRien)
        assertFalse(s.aSignaler)
        assertTrue(Rythme.phrase(s)!!.contains("tout juste"))
    }

    // ---------- Rentrées et prélèvements à venir ----------

    private fun regle(id: Long, label: String, kind: TxKind, cents: Long, jour: Int, cat: Long?) =
        RecurringRuleEntity(id, label, kind, cents, cat, 1, jour, LocalDate.parse("2026-12-01").toEpochDay())

    @Test fun revenuSaisiCompteASaDate() {
        val t = tableau(600_00, rules = listOf(regle(50, "Aide exemple", TxKind.INCOME, 300_00, 20, 9)))
        assertEquals(900_00L, t.situation.resteCents)
        assertEquals(Rythme.Verdict.TIENT, t.situation.verdict)
        // Trop tard pour éviter le creux : l'argent manque avant son arrivée.
        val tard = tableau(300_00, rules = listOf(regle(50, "Aide exemple", TxKind.INCOME, 900_00, 28, 9)))
        assertEquals(LocalDate.parse("2026-12-19"), tard.situation.rupture)
    }

    @Test fun virementSeulementRepereJamaisCompte() {
        val txs = vie() + (7..11).map { tx(LocalDate.of(2026, it, 20), 300_00, "VIREMENT AMI EXEMPLE", recus) }
        val t = tableau(600_00, txs)
        assertEquals(600_00L, t.situation.resteCents)
        assertEquals(Rythme.Verdict.SERRE, t.situation.verdict)
        assertEquals(listOf(-300_00L), t.nonComptees.map { it.amountCents })
        assertEquals(0L, PlanDuMois.proposer(t, LocalDate.parse("2026-12-05"), 1_400_00, LocalDate.parse("2027-01-05")).rentreesCents)
    }

    @Test fun paieSaisieEnEcheancePasCompteeDeuxFois() {
        // Salaire saisi au 3 : il tombe la veille de la période suivante, ce n'est pas une rentrée de celle-ci.
        assertEquals(600_00L, tableau(600_00, rules = listOf(regle(51, "Salaire", TxKind.INCOME, 1_400_00, 3, 1))).situation.resteCents)
    }

    @Test fun prelevementAVenirDeduit() {
        val t = tableau(600_00, rules = listOf(regle(52, "Cantine exemple", TxKind.EXPENSE, 90_00, 18, 6)))
        assertEquals(510_00L, t.situation.resteCents)
        assertEquals(listOf("Cantine exemple"), t.situation.prelevements.map { it.label })
        assertEquals(510_00L / 27, t.safe.shownCents)
    }

    // ---------- Reliquat et réserve ----------

    @Test fun petitReliquatDepense() {
        // Revenus de la période : 1 400 − 400 − 100 = 900 €. Sur les comptes : 1 000 €, dont 100 € d'avant la paie.
        assertEquals(1_000_00L, tableau(1_000_00).situation.resteCents)
    }

    @Test fun vraieReserveGardeeSaufSiElleEstNecessaire() {
        assertEquals(900_00L, tableau(3_000_00).situation.resteCents)
        val depense = vie() + tx(LocalDate.parse("2026-12-06"), -1_000_00, "SEJOUR EXEMPLE", voyages)
        assertEquals("la réserve n'est entamée qu'à hauteur du besoin", 27 * 30_00L, tableau(3_000_00, depense).situation.resteCents)
        assertEquals("ou de ce qu'il y a", 150_00L, tableau(150_00, depense).situation.resteCents)
    }

    // ---------- Enveloppe de la semaine ----------

    @Test fun enveloppeStableQuandOnDepense() {
        val s = tableau(600_00).situation
        assertEquals(LocalDate.parse("2026-12-07"), s.semaine.debut)
        assertEquals(LocalDate.parse("2026-12-13"), s.semaine.fin)
        assertEquals(168_00L, s.semaine.cents)                         // (600 + 100) × 7 / 29, à l'euro inférieur
        assertEquals(68_00L, s.resteSemaineCents)
        val apres = tableau(570_00, vie() + tx(mercredi, -30_00, "MARCHE EXEMPLE", courses)).situation
        assertEquals("la même enveloppe après 30 € d'achats", 168_00L, apres.semaine.cents)
        assertEquals(38_00L, apres.resteSemaineCents)
        assertEquals(s.resteCents, s.resteSemaineCents + s.suivantes.sumOf { it.cents })
    }

    @Test fun depassementRepercuteSurLesSemainesSuivantes() {
        val txs = vie() + tx(LocalDate.parse("2026-12-08"), -200_00, "MAGASIN EXEMPLE", courses)
        val s = tableau(600_00, txs).situation
        assertEquals(300_00L, s.depenseSemaineCents)
        assertTrue(s.resteSemaineCents < 0)
        assertEquals("il faut vivre jusqu'à dimanche : 5 jours sur 27", 111_00L, s.dIciFinSemaineCents)
        assertEquals("ce qui reste vraiment, pas plus", 600_00L, s.dIciFinSemaineCents + s.suivantes.sumOf { it.cents })
        assertTrue(Rythme.phraseSemaine(s).startsWith("Il reste 111"))
        assertTrue(Rythme.phraseSemaine(s).contains("a dépassé son enveloppe"))
    }

    @Test fun premiereSemaineCommenceALaPaie() {
        val samedi = LocalDate.parse("2026-12-05")
        val s = tableau(1_400_00, vie(samedi), samedi).situation
        assertEquals(samedi, s.semaine.debut)
        assertEquals(LocalDate.parse("2026-12-06"), s.semaine.fin)
    }

    // ---------- Un seul chiffre partout ----------

    @Test fun planQuestionsEtAccueilDisentLeMemeChiffre() {
        for (solde in listOf(150_00L, 600_00L, 1_000_00L, 3_000_00L)) {
            val t = tableau(solde)
            val p = PlanDuMois.proposer(t, LocalDate.parse("2026-12-05"), 1_400_00, LocalDate.parse("2027-01-05"))
            assertEquals(t.situation.resteCents, p.vieCouranteCents)
            assertEquals(t.safe.shownCents, p.parJourCents(mercredi))
            assertTrue(Resume.ligne(t.safe, mercredi, t.situation).principal.contains(Resume.euros(t.situation.resteCents)))
        }
        val t = tableau(600_00)
        val q = QuestionEngine(listOf(compte(600_00, vie()), livret), cats, vie(), emptyList(), emptyList(), mercredi, t.period, cycle, t)
        assertTrue(q.answer("Quel est mon reste à vivre ?").text.contains("600,00"))
        assertTrue(q.answer("Combien je peux dépenser par jour ?").text.contains(Money.format(600_00L / 27)))
        assertEquals(Rythme.phrase(t.situation), q.answer("Est-ce que ça tient jusqu'à la paie ?").text)
        assertEquals(Rythme.phraseSemaine(t.situation), q.answer("Il reste combien cette semaine ?").text)
        assertTrue(QuestionEngine.isQuestion("ça tient jusqu'à la paie"))
        assertTrue(AiPrompts.context(listOf(compte(600_00, vie())), cats, vie(), emptyList(), mercredi, t.situation, Foyer(2, 3, 1)).contains("2 adultes, 3 enfants et 1 animal"))
    }

    @Test fun epargneProposeeSansMettreLeFoyerASec() {
        val pilote = SavingsPilot.Suggestion(compte(900_00, vie()), "Paie", LocalDate.parse("2026-12-05"), 1_400_00, 200_00, 200_00, 0, mercredi, 0)
        fun proposee(solde: Long) = tableau(solde).let { t -> PlanDuMois.epargneProposee(pilote, PlanDuMois.proposer(t, pilote.paydayDate, 1_400_00, LocalDate.parse("2027-01-05")), t.situation) }
        assertEquals(90_00L, proposee(900_00))                          // 900 − 27 jours × 30 €
        assertEquals(0L, proposee(600_00))
        assertEquals("épargne du plan mise à part", 500_00L, tableau(600_00, epargne = 100_00).situation.resteCents)
    }

    @Test fun epargneDuPlanRestantAVerser() {
        val plan = PlanDuMois.Valide("2026-12-05", "2027-01-05", "2026-12-05", 100_00, 800_00, 400_00)
        val w = listOf(compte(600_00, vie()), livret)
        assertEquals(100_00L, Tableau.epargneRestante(plan, w, vie(), mercredi))
        val verse = vie() + tx(LocalDate.parse("2026-12-06"), -60_00, "Vers livret", null, kind = TxKind.TRANSFER, groupe = "g") +
            tx(LocalDate.parse("2026-12-06"), 60_00, "Vers livret", null, wallet = 2, kind = TxKind.TRANSFER, groupe = "g")
        assertEquals(40_00L, Tableau.epargneRestante(plan, w, verse, mercredi))
        assertEquals(0L, Tableau.epargneRestante(plan, w, verse, LocalDate.parse("2027-01-05")))
        assertEquals(0L, Tableau.epargneRestante(null, w, verse, mercredi))
    }

    // ---------- Alertes et point de la semaine ----------

    private fun alertes(solde: Long, today: LocalDate = mercredi, txs: List<TransactionEntity> = vie(today)): List<Alerts.Alert> {
        val t = tableau(solde, txs, today)
        return Alerts.list(listOf(compte(solde, txs), livret), cats, txs, emptyList(), emptyList(), emptyList(), today, 0L, cycle, rythme = t.situation)
    }

    @Test fun alerteQuandCaNeTientPas() {
        val a = alertes(500_00).single { it.kind == Alerts.Kind.RHYTHM }
        assertEquals(Alerts.Level.WATCH, a.level)                       // dans 16 jours
        assertTrue(a.title, a.title.endsWith("l'argent s'arrête le 25 déc."))
        assertEquals(40_00L, a.amountCents)
        assertEquals(Alerts.Level.URGENT, alertes(150_00).single { it.kind == Alerts.Kind.RHYTHM }.level)
        assertTrue(alertes(500_00).none { it.kind == Alerts.Kind.FORECAST || it.kind == Alerts.Kind.FUNDS })
        assertTrue(alertes(900_00).none { it.kind == Alerts.Kind.RHYTHM })
        // Le jour de la paie et le lendemain : on attend.
        val dimanche = LocalDate.parse("2026-12-06")
        assertTrue(alertes(500_00, dimanche).none { it.kind == Alerts.Kind.RHYTHM })
        assertEquals("budget du foyer serré", Alerts.summary(listOf(a)))
    }

    @Test fun uneNotificationParPeriodeEtParNiveau() {
        val serre = tableau(600_00).situation; val pire = tableau(500_00).situation
        val m1 = Alerts.rythmeANotifier(serre, "")
        assertNotNull(m1)
        assertNull(Alerts.rythmeANotifier(serre, m1!!))
        val m2 = Alerts.rythmeANotifier(pire, m1)
        assertNotNull("la situation s'aggrave", m2)
        assertNull("pas de retour en arrière", Alerts.rythmeANotifier(serre, m2!!))
        assertNull(Alerts.rythmeANotifier(tableau(900_00).situation, ""))
        assertNotNull("nouvelle période", Alerts.rythmeANotifier(serre, "2026-11-05|NE_TIENT_PAS"))
    }

    @Test fun pointDeLaSemaineLeLundiOuLeMardi() {
        val lundi = LocalDate.parse("2026-12-07")
        val s = tableau(600_00, vie(lundi), lundi).situation
        assertEquals("2026-12-07", Alerts.semaineANotifier(s, "2026-11-30"))
        assertNull(Alerts.semaineANotifier(s, "2026-12-07"))
        assertNotNull(Alerts.semaineANotifier(tableau(600_00, today = lundi.plusDays(1)).situation, ""))
        assertNull(Alerts.semaineANotifier(tableau(600_00).situation, ""))   // mercredi
    }

    @Test fun montantsMasquesSurLEcranVerrouille() {
        assertEquals("Il manquera ••••\u00A0€ sur Compte A demain", Money.masquer("Il manquera ${Money.format(1_234_56)} sur Compte A demain"))
        assertEquals("Paie du 5/12 : ••••\u00A0€", Money.masquer("Paie du 5/12 : ${Money.format(-12_34, signed = true)}"))
        assertEquals("Budget de la semaine", Money.masquer("Budget de la semaine"))
    }

    // ---------- Partage ----------

    @Test fun texteAPartagerSansListeNiLibelle() {
        val t = tableau(600_00, rules = listOf(regle(52, "Cantine exemple", TxKind.EXPENSE, 90_00, 18, 6)))
        val texte = Rythme.partage(t.situation)
        assertTrue(texte, texte.startsWith("Budget de la maison du lundi 7 au dimanche 13."))
        assertTrue(texte.contains("Prélèvements encore à passer d'ici la paie : 90\u00A0€"))
        assertFalse("ni puce, ni tiret, ni libellé, ni nom de compte", Regex("[•–—\\n]| - |Cantine|Compte A").containsMatchIn(texte))
    }

    // ---------- Foyer ----------

    @Test fun compositionEnregistreeEtRelue() {
        val f = Foyer(2, 3, 1)
        assertEquals(f, Foyer.decode(Foyer.encode(f)))
        assertEquals(5, f.personnes)
        assertEquals("2 adultes, 3 enfants et 1 animal", f.texte())
        assertEquals("1 adulte", Foyer(1).texte())
        assertFalse(Foyer().renseigne)
        assertEquals(Foyer(), Foyer.decode("")); assertEquals(Foyer(), Foyer.decode("abc"))
        assertEquals(Foyer(Foyer.MAX, 0, 0), Foyer.decode("""{"adultes":99,"enfants":-3,"inconnu":1}"""))
    }

    @Test fun habitudesMesureesSurLesDernieresPaies() {
        val paies = (8..12).map { LocalDate.of(2026, it, 5) }
        val txs = buildList {
            paies.forEachIndexed { i, p ->
                add(tx(p, 1_000_00, "VIR SALAIRE EXEMPLE", salaire))
                if (i < 4) {
                    add(tx(p.plusDays(1), -700_00, "MAGASIN EXEMPLE", courses))
                    add(tx(p.plusDays(12), -200_00, "MAGASIN EXEMPLE", courses))
                    add(tx(p.plusDays(22), if (i == 0) -60_00 else -100_00, "MAGASIN EXEMPLE", courses))   // il reste 40 € jusqu'à la paie suivante
                }
            }
            var l = LocalDate.parse("2026-09-14")
            while (l.isBefore(LocalDate.parse("2026-12-07"))) { add(tx(l, -10_00, "BOULANGERIE EXEMPLE", courses, wallet = 3)); add(tx(l.plusDays(3), -8_00, "BOULANGERIE EXEMPLE", courses, wallet = 3)); l = l.plusWeeks(1) }
        }
        val a = WalletEntity(1, "Compte A", WalletType.COURANT, 0)
        val h = Foyer.Analyse.habitudes(listOf(a), txs.filter { it.walletId == 1L }, Rythme.Filtre(listOf(a), txs, cats, mercredi), paies, mercredi)!!
        assertEquals(4, h.periodes); assertEquals(4, h.aSec)
        assertEquals("27 du mois au 5 suivant", 9, h.joursAvantPaie)
        assertEquals(71, h.debutPct); assertEquals(9, h.finPct)
        assertEquals(0, h.petitsParSemaine)
        val b = WalletEntity(3, "Compte B", WalletType.COURANT, 5_000_00)
        val petits = Foyer.Analyse.habitudes(listOf(a, b), txs, Rythme.Filtre(listOf(a, b), txs, cats, mercredi), paies, mercredi)!!
        assertEquals(2, petits.petitsParSemaine); assertEquals(18_00L, petits.petitsCentsParSemaine)
        assertEquals("le second compte garde de l'argent", 0, petits.aSec)
        assertNull("deux périodes ne font pas une habitude", Foyer.Analyse.habitudes(listOf(a), txs.filter { it.walletId == 1L }, Rythme.Filtre(listOf(a), txs, cats, mercredi), paies.takeLast(3), mercredi))
    }

    @Test fun leviersChiffres() {
        val txs = vie() + (9..11).map { tx(LocalDate.of(2026, it, 20), -12_99, "STREAMING EXEMPLE streaming.exemple", abos) } +
            (9..11).map { tx(LocalDate.of(2026, it, 22), -19_99, "ORANGE FORFAIT EXEMPLE", abos) } +
            tx(LocalDate.parse("2026-12-06"), -33_00, "GROSSISTE EXEMPLE", revente)
        val w = listOf(compte(500_00, txs), livret.copy(initialBalanceCents = 80_00))
        val t = Tableau.calculer(w, txs, emptyList(), cats, cycle, mercredi)
        val l = Foyer.Analyse.leviers(t.situation, Foyer.Habitudes(6, 4, 8, 60, 10, 7, 42_00), w, txs, cats, mercredi).associateBy { it.cible }
        assertEquals("le forfait mobile n'est pas un abonnement à arrêter", 12_99L, l[Foyer.Cible.ABONNEMENTS]!!.cents)
        assertEquals("1 abonnement passe avant la paie", l[Foyer.Cible.ABONNEMENTS]!!.titre)
        assertTrue(l.values.none { it.detail.contains("..") })
        assertEquals(80_00L, l[Foyer.Cible.EPARGNE]!!.cents)
        assertEquals(42_00L * 27 / 14, l[Foyer.Cible.PETITS_ACHATS]!!.cents)
        assertNull("déjà dépensé : rien à récupérer", l[Foyer.Cible.BOUTIQUE]!!.cents)
        assertEquals("Pas de réassort avant la paie", l[Foyer.Cible.BOUTIQUE]!!.titre)
        assertTrue(l[Foyer.Cible.BOUTIQUE]!!.detail.contains("33"))
        assertNull("rien à virer, pas de paie connue", l[Foyer.Cible.SALAIRE])
    }

    @Test fun pasDEconomieSurDeLArgentQuiNExistePas() {
        val txs = vie()
        val petits = Foyer.Habitudes(6, 4, 8, 60, 10, 12, 100_00)
        fun leviers(solde: Long) = listOf(compte(solde, txs), livret).let { w ->
            Foyer.Analyse.leviers(Tableau.calculer(w, txs, emptyList(), cats, cycle, mercredi).situation, petits, w, txs, cats, mercredi)
        }
        assertTrue(leviers(500_00).any { it.cible == Foyer.Cible.PETITS_ACHATS })
        assertTrue("385 € de petits achats d'ici la paie, il en reste 100", leviers(100_00).none { it.cible == Foyer.Cible.PETITS_ACHATS })
    }

    @Test fun ventesAVirerEtAcompte() {
        val w = listOf(compte(100_00, vie()), livret)
        val s = Tableau.calculer(w, vie(), emptyList(), cats, cycle, mercredi).situation
        assertEquals(Rythme.Verdict.NE_TIENT_PAS, s.verdict)
        fun leviers(jour: String, aVirer: Long = 0, salarie: Boolean = true) = Foyer.Analyse.leviers(s, null, w, vie(), cats, LocalDate.parse(jour), aVirer, salarie)
        assertEquals(listOf(48_00L), leviers("2026-12-10", 48_00).map { it.cents })
        assertTrue("première quinzaine : pas encore de droit à l'acompte", leviers("2026-12-15").isEmpty())
        val acompte = leviers("2026-12-16").single()
        assertEquals(Foyer.Cible.SALAIRE, acompte.cible)
        assertNull("jamais présenté comme un gain", acompte.cents)
        assertTrue(acompte.detail.contains("retiré de la paie suivante"))
        assertTrue(leviers("2026-12-16", salarie = false).isEmpty())
        assertTrue(Foyer.Analyse.demandeAcompte(LocalDate.parse("2026-12-16")).contains("mon salaire de décembre,"))
        assertTrue(Foyer.Analyse.demandeAcompte(LocalDate.parse("2026-08-20")).contains("mon salaire d'août,"))
        val large = Tableau.calculer(listOf(compte(5_000_00, vie())), vie(), emptyList(), cats, cycle, mercredi).situation
        assertTrue("inutile quand ça tient", Foyer.Analyse.leviers(large, null, w, vie(), cats, LocalDate.parse("2026-12-20"), 0, true).isEmpty())
    }

    @Test fun anglesMortsSelonLeFoyer() {
        val commun = WalletEntity(4, "Compte commun", WalletType.COURANT, 0)
        val w = listOf(compte(500_00, vie()), commun)
        val apports = (9..11).map { tx(LocalDate.of(2026, it, 12), 150_00, "Virement de Camille Exemple", recus, wallet = 4) }
        fun titres(f: Foyer, plus: List<TransactionEntity> = emptyList()) = Foyer.Analyse.anglesMorts(f, w, vie() + apports + plus, cats, mercredi).map { it.titre }
        assertEquals(listOf("Le compte de Camille", "Les allocations familiales", "Les dépenses des enfants", "Les dépenses des animaux"), titres(Foyer(2, 3, 2)))
        assertEquals(emptyList<String>(), titres(Foyer(1, 0, 0)))
        assertEquals("un seul enfant : pas d'allocations familiales", listOf("Les dépenses de l'enfant"), titres(Foyer(1, 1, 0)))
        val vus = listOf(tx(LocalDate.parse("2026-12-05"), 200_00, "VIR CAF DE EXEMPLE", recus), tx(LocalDate.parse("2026-12-02"), -30_00, "CANTINE EXEMPLE", enfants),
            tx(LocalDate.parse("2026-11-02"), -45_00, "VETERINAIRE EXEMPLE", animaux))
        assertEquals(listOf("Le compte de Camille"), titres(Foyer(2, 3, 2), vus))
        assertEquals("historique trop court : rien à en dire", emptyList<Any>(), Foyer.Analyse.anglesMorts(Foyer(2, 3, 2), w, vie().takeLast(3), cats, mercredi))
    }

    @Test fun compteCommunReconnuParLaLiaisonBancaire() {
        val renomme = WalletEntity(4, "Quotidien", WalletType.COURANT, 0)
        val w = listOf(compte(500_00, vie()), renomme)
        val apports = (9..11).map { tx(LocalDate.of(2026, it, 12), 150_00, "Virement de Camille Exemple", recus, wallet = 4) }
        fun titres(liens: List<BankLinkEntity>) = Foyer.Analyse.anglesMorts(Foyer(2, 0, 0), w, vie() + apports, cats, mercredi, liens).map { it.titre }
        assertEquals(emptyList<String>(), titres(emptyList()))
        val liaison = BankLinkEntity(1, "uid1", 4, "BANQUE EXEMPLE", "Titulaire Exemple & Camille Exemple", "FR76••••", "s1", 0L)
        assertEquals(listOf("Le compte de Camille"), titres(listOf(liaison)))
    }

    // ---------- Détails pour Centre ----------

    private val paris = ZoneId.of("Europe/Paris")
    private fun lien(id: Long, wallet: Long, synchro: String?, valide: String = "2027-03-01T00:00:00Z", nom: String = "BANQUE EXEMPLE") =
        BankLinkEntity(id, "uid$id", wallet, nom, "Titulaire Exemple", "FR76••••", "s$id", Instant.parse(valide).toEpochMilli(), synchro?.let { Instant.parse(it).toEpochMilli() })

    @Test fun donneesDuEstLaPlusAncienneSynchroReussie() {
        val b = WalletEntity(4, "Compte B", WalletType.COURANT, 0)
        val w = listOf(compte(600_00, vie()), b, livret)
        fun du(vararg l: BankLinkEntity) = Resume.donneesDu(w, l.toList(), paris)?.toString()
        assertEquals("2026-12-09T07:10+01:00", du(lien(1, 1, "2026-12-09T11:30:00Z"), lien(2, 4, "2026-12-09T06:10:00Z")))
        assertNull("un compte jamais lu : date inconnue, omise", du(lien(1, 1, "2026-12-09T11:30:00Z"), lien(2, 4, null)))
        assertNull("aucun compte relié", du())
        assertEquals("l'épargne n'est pas dans la ligne", "2026-12-09T12:30+01:00", du(lien(1, 1, "2026-12-09T11:30:00Z"), lien(3, 2, "2026-12-01T06:00:00Z")))
        assertEquals("compte relié deux fois : la plus fraîche", "2026-12-09T12:30+01:00", du(lien(1, 1, "2026-12-08T06:00:00Z"), lien(4, 1, "2026-12-09T11:30:00Z")))
    }

    @Test fun detailsSansNomNiSolde() {
        val commun = WalletEntity(4, "Compte de Camille & Dominique", WalletType.COURANT, 0)
        val w = listOf(compte(500_00, vie()), commun, livret)
        val t = Tableau.calculer(w, vie(), listOf(regle(52, "Cantine exemple", TxKind.EXPENSE, 90_50, 18, 6)), cats, cycle, mercredi)
        val d = Resume.details(t, w, listOf(lien(1, 1, "2026-12-09T11:30:00Z"), lien(2, 4, "2026-12-07T06:10:00Z")), Instant.parse("2026-12-09T13:00:00Z"), paris)
        val par = d.associate { it.libelle to it }
        assertEquals("4 janvier", par["Échéance"]!!.valeur)
        assertEquals("91\u00A0€", par["Prélèvements déduits"]!!.valeur)
        assertEquals("18 décembre", par["Prochain prélèvement"]!!.valeur)
        assertEquals("5 janvier", par["Salaire attendu"]!!.valeur)
        assertEquals("aucune, tout est compté", par["Marge de sécurité"]!!.valeur)
        assertEquals(Resume.Ton.ROUGE, par["Au rythme habituel"]!!.ton)
        assertEquals("9 décembre à 12h30", par["Compte courant synchronisé"]!!.valeur)
        assertEquals("7 décembre à 07h10", par["Compte commun synchronisé"]!!.valeur)
        assertEquals("plus d'un jour", Resume.Ton.ORANGE, par["Compte commun synchronisé"]!!.ton)
        assertTrue(d.size <= Resume.DETAILS_MAX)
        val tout = d.joinToString { it.libelle + it.valeur }
        assertFalse(tout, Regex("Camille|Dominique|BANQUE|Titulaire|FR76|Cantine|500").containsMatchIn(tout))
    }

    @Test fun detailsInconnusOmis() {
        val recent = vie().filter { it.dateEpochDay >= LocalDate.parse("2026-11-09").toEpochDay() }
        val w = listOf(compte(600_00, recent), livret)
        val t = Tableau.calculer(w, recent, emptyList(), cats, PayCycle.Config(PayCycle.Mode.CALENDAR), mercredi)
        val d = Resume.details(t, w, listOf(lien(1, 1, null)), Instant.parse("2026-12-09T13:00:00Z"), paris).map { it.libelle }
        assertEquals("ni paie, ni rythme, ni synchro connus", listOf("Échéance", "Prélèvements déduits", "Marge de sécurité"), d)
    }

    @Test fun accesExpireSignale() {
        val w = listOf(compte(600_00, vie()), livret)
        val d = Resume.details(tableau(600_00), w, listOf(lien(1, 1, "2026-12-01T06:00:00Z", valide = "2026-12-02T00:00:00Z")), Instant.parse("2026-12-09T13:00:00Z"), paris)
            .single { it.libelle == "Compte courant synchronisé" }
        assertEquals(Resume.Ton.ROUGE, d.ton)
        assertTrue(d.valeur.endsWith("accès expiré"))
    }

    @Test fun tonDeLaLigneSelonLeVerdict() {
        fun l(solde: Long) = tableau(solde).let { Resume.ligne(it.safe, mercredi, it.situation) }
        assertEquals(Resume.Ton.NORMAL to "tient au rythme habituel", l(900_00).let { it.ton to it.statut })
        assertEquals(Resume.Ton.ORANGE to "à sec le 29/12 au rythme habituel", l(600_00).let { it.ton to it.statut })
        assertEquals(Resume.Ton.ROUGE to "à sec le 25/12 au rythme habituel", l(500_00).let { it.ton to it.statut })
        assertTrue(l(600_00).principal.endsWith("jusqu'au 4 janv."))
        assertEquals(SafeToSpend.Mode.PER_DAY, tableau(600_00).safe.mode)
    }
}
