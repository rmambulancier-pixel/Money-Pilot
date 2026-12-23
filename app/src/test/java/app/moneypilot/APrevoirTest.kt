package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.data.db.PlannedExpenseEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.APrevoir
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Echeancier
import app.moneypilot.domain.Foyer
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.PlanDuMois
import app.moneypilot.domain.QuestionEngine
import app.moneypilot.domain.Tableau
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

/** Dépenses à prévoir. Exemples inventés. */
class APrevoirTest {
    private val assurances = CategoryEntity(1, "Assurances", CategoryKind.EXPENSE)
    private val transport = CategoryEntity(2, "Transport", CategoryKind.EXPENSE)
    private val courses = CategoryEntity(3, "Alimentation", CategoryKind.EXPENSE)
    private val loisirs = CategoryEntity(4, "Loisirs", CategoryKind.EXPENSE)
    private val recus = CategoryEntity(5, "Remboursements", CategoryKind.INCOME)
    private val cats = listOf(assurances, transport, courses, loisirs, recus)
    private val compte = WalletEntity(1, "Compte", WalletType.COURANT, 1_000_00)
    private val livret = WalletEntity(2, "Livret", WalletType.EPARGNE, 0)
    private val cycle = PayCycle.Config(PayCycle.Mode.FIXED, 5)
    private val today = d("2026-12-10")
    private val paie = d("2027-01-05")
    private var id = 1L

    private fun d(s: String) = LocalDate.parse(s)
    private fun dep(nom: String, euros: Int, date: String, annuelle: Boolean = true, deja: Int = 0, marchand: String? = null) =
        PlannedExpenseEntity(id++, nom, euros * 100L, d(date).toEpochDay(), annuelle, deja * 100L, marchand)
    private fun tx(date: String, cents: Long, label: String, cat: CategoryEntity, wallet: Long = 1) = TransactionEntity(id++, wallet, cents,
        if (cents < 0) TxKind.EXPENSE else TxKind.INCOME, cat.id, label, dateEpochDay = d(date).toEpochDay())
    private fun bilan(vararg l: PlannedExpenseEntity, reserve: Int = 0, planifie: Int = 0, jour: LocalDate = today) =
        APrevoir.bilan(l.toList(), emptyList(), reserve * 100L, paie.minusDays(1), paie, jour, planifieCents = planifie * 100L)
    private fun tableau(l: List<PlannedExpenseEntity>, epargne: Int = 0, plan: Int = 0, coffre: List<CoffrePaymentEntity> = emptyList(), reserve: Boolean = true) =
        Tableau.calculer(listOf(compte, livret.copy(initialBalanceCents = epargne * 100L)), emptyList(), emptyList(), cats, cycle, today,
            epargnePrevueCents = plan * 100L, prevues = l, coffre = coffre, epargneEnReserve = reserve)
    private fun String.lisible() = replace('\u00a0', ' ').replace('\u202f', ' ')

    // ---------- Vie d'une dépense ----------

    @Test fun depenseAnnuellePasseALAnneeSuivante() {
        val noel = dep("Noël", 300, "2026-12-08", deja = 320)
        assertEquals("visible trois jours après sa date", d("2026-12-08"), APrevoir.date(APrevoir.aJour(listOf(noel), emptyList(), d("2026-12-11")).single()))
        val s = APrevoir.aJour(listOf(noel), emptyList(), d("2026-12-12")).single()
        assertEquals(d("2027-12-08"), APrevoir.date(s))
        assertEquals("le budget reste celui prévu", 300_00L, s.amountCents)
        assertEquals("ce qui a vraiment été dépensé est rappelé", 320_00L, s.lastCents)
        assertEquals(0L, s.paidCents)
        assertEquals("oubliée trois ans : la prochaine date, pas une passée", d("2029-12-08"), APrevoir.date(APrevoir.aJour(listOf(noel), emptyList(), d("2029-06-01")).single()))
    }

    @Test fun depenseUniqueDisparait() {
        val permis = dep("Permis", 900, "2026-12-08", annuelle = false)
        assertEquals(1, APrevoir.aJour(listOf(permis), emptyList(), d("2026-12-11")).size)
        assertTrue(APrevoir.aJour(listOf(permis), emptyList(), d("2026-12-12")).isEmpty())
        assertNull(APrevoir.suivante(permis))
    }

    @Test fun factureRegleeParSonMarchand() {
        val e = dep("Assurance chat", 240, "2026-11-20", marchand = "ASSUREUR CHAT")
        val payee = listOf(tx("2026-11-26", -255_00, "ASSUREUR CHAT EXEMPLE 2026", assurances))
        val s = APrevoir.aJour(listOf(e.copy(merchant = app.moneypilot.domain.Contrats.marchand("ASSUREUR CHAT EXEMPLE 2026"))), payee, d("2026-11-27")).single()
        assertEquals("réglée avant même la fin du délai", d("2027-11-20"), APrevoir.date(s))
        assertEquals("au nouveau prix", 255_00L, s.amountCents)
        val petite = listOf(tx("2026-11-18", -30_00, "ASSUREUR CHAT EXEMPLE 2026", assurances))
        assertEquals("un petit paiement ne la règle pas", d("2026-11-20"), APrevoir.date(APrevoir.aJour(listOf(e.copy(merchant = "CHAT ASSUREUR")), petite, d("2026-11-20")).single()))
    }

    // ---------- Combien mettre de côté ----------

    @Test fun versementRegulierLePlusPetitQuiSuffit() {
        val b = bilan(dep("Anniversaire", 60, "2027-03-14"), dep("Rentrée", 250, "2027-08-25"), dep("Noël", 300, "2027-12-15"))
        // 60 € en 3 paies, 310 € en 8, 610 € en 12 : c'est Noël qui demande le plus.
        assertEquals(51_00L, b.effort.parPaieCents)
        assertEquals("Noël", b.effort.fixePar?.nom)
        assertEquals(12, b.effort.paies)
        assertNull("rien après lui", b.effort.ensuiteCents)
        assertEquals("610 € à payer d'ici le 15 déc. 2027, répartis sur 12 paies.", APrevoir.explication(b, today).lisible())
    }

    @Test fun grosseDepenseProcheFixeLeMontantPuisCaBaisse() {
        val b = bilan(dep("Garage", 300, "2027-02-10"), dep("Noël", 200, "2027-12-15"))
        assertEquals(150_00L, b.effort.parPaieCents)
        assertEquals(2, b.effort.paies)
        assertEquals("200 € sur les dix paies suivantes", 20_00L, b.effort.ensuiteCents)
        assertEquals("Garage, 300 € le 10 févr. 2027, répartis sur 2 paies. Après, 20 € suffiront.", APrevoir.explication(b, today).lisible())
        assertEquals("Garage, 300 € le 6 janv. 2027, sur une seule paie.", APrevoir.explication(bilan(dep("Garage", 300, "2027-01-06", annuelle = false)), today).lisible())
    }

    @Test fun reserveDeduite() {
        val noel = dep("Noël", 300, "2027-12-15")
        assertEquals(25_00L, bilan(noel).effort.parPaieCents)
        assertEquals(15_00L, bilan(noel, reserve = 120).effort.parPaieCents)
        assertEquals("Noël, 300 € le 15 déc. 2027, moins 120 € déjà de côté, répartis sur 12 paies.", APrevoir.explication(bilan(noel, reserve = 120), today).lisible())
        assertEquals("épargne du plan pas encore versée : elle compte aussi", 15_00L, bilan(noel, reserve = 100, planifie = 20).effort.parPaieCents)
        val couvert = bilan(noel, reserve = 400)
        assertEquals(0L, couvert.effort.parPaieCents)
        assertEquals("Ton épargne couvre déjà tout ce qui est noté.", APrevoir.explication(couvert, today))
    }

    @Test fun dejaPayeEtDepenseLointaine() {
        assertEquals("180 € restent à payer en 12 paies", 15_00L, bilan(dep("Noël", 300, "2027-12-15", deja = 120)).effort.parPaieCents)
        val b = bilan(dep("Permis", 1_200, "2028-06-20", annuelle = false))
        assertEquals("dix-huit paies : on commence tôt", 18, b.effort.paies)
        assertEquals(67_00L, b.effort.parPaieCents)
    }

    /** Sur des listes au hasard : l'argent ne manque jamais à une date, et un euro de moins par paie ne suffirait pas. */
    @Test fun jamaisDeTrouEtJamaisTrop() {
        val hasard = Random(24)
        repeat(400) {
            val sommes = (1..hasard.nextInt(1, 12)).map { k ->
                APrevoir.Somme("D$k", paie.plusDays(hasard.nextLong(0, 360)), hasard.nextLong(500, 90_000))
            }
            val reserve = hasard.nextLong(0, 60_000)
            val e = APrevoir.effort(sommes, reserve, paie)
            fun plusBas(versement: (Int) -> Long): Long {
                var fonds = reserve; var bas = fonds
                val paies = (0L..12L).map { paie.plusMonths(it) }
                (paies.mapIndexed { i, p -> Triple(p, 0, versement(i)) } + sommes.map { Triple(it.date, 1, -it.cents) })
                    .sortedWith(compareBy({ it.first }, { it.second })).forEach { fonds += it.third; bas = minOf(bas, fonds) }
                return bas
            }
            assertTrue("aucun trou", plusBas { e.parPaieCents } >= 0)
            if (e.parPaieCents > 0) assertTrue("un euro de moins ne suffit pas", plusBas { e.parPaieCents - 100 } < 0)
            e.ensuiteCents?.let { apres -> assertTrue("le montant réduit suffit aussi", plusBas { i -> if (i < e.paies) e.parPaieCents else apres } >= 0) }
        }
    }

    // ---------- Effet sur ce qu'il reste ----------

    @Test fun depenseDIciLaPaieRetireeUneFois() {
        val anniversaire = dep("Anniversaire", 60, "2026-12-20")
        val sans = tableau(emptyList()).situation.resteCents
        assertEquals(sans - 60_00, tableau(listOf(anniversaire)).situation.resteCents)
        assertEquals("après la paie : rien n'est retiré maintenant", sans, tableau(listOf(dep("Noël", 300, "2027-12-15"))).situation.resteCents)
        assertEquals("l'épargne en paie 40", sans - 20_00, tableau(listOf(anniversaire), epargne = 40).situation.resteCents)
        assertEquals("épargne réservée à autre chose", sans - 60_00, tableau(listOf(anniversaire), epargne = 40, reserve = false).situation.resteCents)
    }

    /** Le lendemain de sa date, l'argent est censé être sorti du compte : la retirer encore la compterait deux fois. */
    @Test fun datepasseeRappeleeSansEtreRetiree() {
        val hier = dep("Anniversaire", 60, "2026-12-09")
        val t = tableau(listOf(hier))
        assertEquals(tableau(emptyList()).situation.resteCents, t.situation.resteCents)
        assertEquals("comptée le jour même", tableau(emptyList()).situation.resteCents - 60_00, tableau(listOf(dep("Anniversaire", 60, "2026-12-10"))).situation.resteCents)
        val a = Alerts.list(listOf(compte), cats, emptyList(), emptyList(), emptyList(), emptyList(), today, 0L, prevoir = t.prevoir).single { it.kind == Alerts.Kind.PLANNED }
        assertEquals("Anniversaire hier : 60 €", a.title.lisible())
        assertEquals(Alerts.Level.INFO, a.level)
        assertTrue(a.detail, a.detail.startsWith("Sa date est passée. Note ce qu'elle a coûté"))
        assertNull("aucune notification après coup", APrevoir.aNotifier(t.prevoir, emptySet(), today))
        assertNull("jamais confirmée : aucun « la dernière fois »", APrevoir.aJour(listOf(hier), emptyList(), d("2026-12-20")).single().lastCents)
    }

    @Test fun epargneDuPlanPuisVerseeMemeReste() {
        val l = listOf(dep("Anniversaire", 60, "2026-12-20"))
        val avant = tableau(l, epargne = 0, plan = 50).situation.resteCents
        // Une fois les 50 € virés vers le livret, le compte courant en a 50 de moins et le livret 50 de plus.
        val apres = Tableau.calculer(listOf(compte.copy(initialBalanceCents = 950_00), livret.copy(initialBalanceCents = 50_00)), emptyList(), emptyList(), cats, cycle, today, prevues = l).situation.resteCents
        assertEquals(avant, apres)
    }

    @Test fun planDuMois() {
        val l = listOf(dep("Anniversaire", 60, "2026-12-20"), dep("Noël", 240, "2027-12-15"))
        val t = tableau(l)
        val p = PlanDuMois.proposer(t, d("2026-12-05"), 1_600_00, paie)
        assertEquals(60_00L, p.prevuesCents)
        assertEquals("même reste que l'accueil", t.situation.resteCents, p.vieCouranteCents)
        // Dès cette paie : 60 € pour l'anniversaire suffisent ce mois-ci, Noël a encore douze paies devant lui.
        assertEquals(60_00L, t.prevoir.cettePaie.parPaieCents)
        assertEquals("arrondi à la dizaine", 60_00L, PlanDuMois.epargneProposee(null, p, null, t.prevoir.cettePaie.parPaieCents))
        assertEquals("jamais plus que ce que le plan permet", 0L, PlanDuMois.epargneProposee(null, p.copy(disponibleCents = 65_00), null, 60_00))
        val avec = tableau(l, plan = 60)
        assertEquals("l'épargne du plan paie l'anniversaire : rien n'est retiré deux fois", t.situation.resteCents, avec.situation.resteCents)
    }

    @Test fun moisParMoisEtCalendrierSansRienOublier() {
        val b = bilan(dep("Anniversaire", 60, "2026-12-20"), dep("Vétérinaire", 90, "2027-01-08"), dep("Noël", 300, "2027-12-15"))
        val m = b.parMois()
        assertEquals("décembre en cours, puis douze mois dès celui de la paie", 13, m.size)
        assertEquals("ce qui tombe avant la paie y figure", listOf("Anniversaire"), m.first().second.map { it.nom })
        assertEquals("décembre 2027 : Noël, et l'anniversaire de l'an prochain", listOf("Noël", "Anniversaire"), m.last().second.map { it.nom })
        assertEquals(12, bilan(dep("Noël", 300, "2027-12-15")).parMois().size)
        assertEquals(listOf("Anniversaire", "Vétérinaire"), b.dansLes(31, today).map { it.name })
        assertTrue("déjà payée : plus au calendrier", bilan(dep("Anniversaire", 60, "2026-12-20", deja = 60)).dansLes(31, today).isEmpty())
    }

    // ---------- Propositions ----------

    @Test fun propositionsDuFoyer() {
        fun genres(f: Foyer, l: List<PlannedExpenseEntity> = emptyList(), ignorees: Set<String> = emptySet()) =
            APrevoir.propositions(f, l, listOf(compte), emptyList(), cats, today, ignorees).map { it.genre }
        assertEquals(listOf(APrevoir.Genre.NOEL), genres(Foyer()))
        assertEquals(listOf(APrevoir.Genre.NOEL, APrevoir.Genre.ANNIVERSAIRE, APrevoir.Genre.RENTREE, APrevoir.Genre.ACTIVITES, APrevoir.Genre.ANIMAUX), genres(Foyer(1, 2, 1)))
        val l = listOf(dep("Cadeaux de Noel", 200, "2027-12-15"), dep("Anniversaire Sacha", 50, "2027-02-01"), dep("Anniversaire Alex", 50, "2027-03-01"), dep("Anniversaire Dominique", 50, "2027-04-01"))
        assertEquals("tous les anniversaires sont notés", listOf(APrevoir.Genre.RENTREE, APrevoir.Genre.ACTIVITES, APrevoir.Genre.ANIMAUX), genres(Foyer(1, 2, 1), l))
        assertEquals(listOf(APrevoir.Genre.NOEL, APrevoir.Genre.ANNIVERSAIRE), genres(Foyer(2, 0, 0), ignorees = setOf("rentree")))
        val p = APrevoir.propositions(Foyer(1, 2, 1), l.take(2), listOf(compte), emptyList(), cats, today)
        assertEquals("3 personnes au foyer, 1 noté", p.first { it.genre == APrevoir.Genre.ANNIVERSAIRE }.detail)
        assertTrue("aucun montant inventé", p.all { it.cents == null })
    }

    @Test fun grossesFacturesPasseesUneFois() {
        val txs = listOf(
            tx("2026-11-03", -240_00, "ASSUREUR CHAT EXEMPLE", assurances), tx("2026-07-15", -280_00, "GARAGE EXEMPLE", transport),
            tx("2026-02-06", -150_00, "PNEUS EXEMPLE", transport), tx("2026-03-06", -150_00, "PNEUS EXEMPLE", transport),
            tx("2026-05-04", -320_00, "VOYAGE ANNULE EXEMPLE", loisirs), tx("2026-05-20", 320_00, "VOYAGE ANNULE EXEMPLE", recus),
            tx("2026-06-01", -400_00, "Sacha Exemple Vacances To Sacha Exemple", loisirs), tx("2026-04-11", -210_00, "HYPER EXEMPLE", courses),
        ) + (1..11).map { tx(LocalDate.of(2026, it, 5).toString(), -60_00, "ASSUREUR AUTO EXEMPLE", assurances) } + tx("2026-09-20", -180_00, "ASSUREUR AUTO EXEMPLE", assurances) +
            listOf(3, 6, 9).map { tx(LocalDate.of(2026, it, 12).toString(), -120_00L - it * 1_000L, "MAGASIN EXEMPLE", loisirs) }
        val f = APrevoir.facturesIsolees(listOf(compte), txs, cats, today)
        assertEquals("l'assurance d'abord ; ni remboursé, ni proche, ni courses, ni rattrapage d'un contrat mensuel, ni magasin habituel",
            listOf("ASSUREUR CHAT EXEMPLE" to 240_00L, "PNEUS EXEMPLE" to 300_00L, "GARAGE EXEMPLE" to 280_00L), f.map { it.label to it.cents })
        val p = APrevoir.propositions(Foyer(1, 0, 0), emptyList(), listOf(compte), txs, cats, today).filter { it.genre == APrevoir.Genre.FACTURE }
        assertEquals("Payé en 2 fois à partir du 6 févr., Transport", p[1].detail)
        assertEquals(d("2027-02-06"), p[1].jour)
        val notee = dep("Pneus", 300, "2027-02-06", marchand = p[1].marchand)
        assertTrue("déjà notée : plus proposée", APrevoir.propositions(Foyer(), listOf(notee), listOf(compte), txs, cats, today).none { it.cle == p[1].cle })
        val anterieure = txs + tx("2025-07-20", -265_00, "GARAGE EXEMPLE", transport)
        assertEquals("déjà payée l'an dernier à la même période : en tête", "GARAGE EXEMPLE", APrevoir.facturesIsolees(listOf(compte), anterieure, cats, today).first().label)
    }

    // ---------- Alertes, notifications, questions ----------

    @Test fun alerteEtNotificationsSansInsister() {
        val veto = dep("Vétérinaire", 120, "2026-12-22")
        val b = tableau(listOf(veto)).prevoir
        val a = Alerts.list(listOf(compte), cats, emptyList(), emptyList(), emptyList(), emptyList(), today, 0L, prevoir = b).single { it.kind == Alerts.Kind.PLANNED }
        assertEquals("Vétérinaire dans 12 jours : 120 €", a.title.lisible())
        assertEquals("Elle est déjà retirée de ce qu'il te reste jusqu'à la paie.", a.detail)
        val (cle, e) = APrevoir.aNotifier(b, emptySet(), today)!!
        assertEquals("Vétérinaire", e.name)
        assertNull("une seule fois à deux semaines", APrevoir.aNotifier(b, setOf(cle), today.plusDays(5)))
        val rappel = APrevoir.aNotifier(b, setOf(cle), d("2026-12-19"))!!
        assertNull("puis un seul rappel trois jours avant", APrevoir.aNotifier(b, setOf(cle, rappel.first), d("2026-12-21")))
        assertNull("trop loin", APrevoir.aNotifier(b, emptySet(), d("2026-12-01")))
        assertEquals("Ton épargne la couvre.", tableau(listOf(veto), epargne = 200).prevoir.let { APrevoir.conseil(it, it.depenses.single(), today) })
        val janvier = tableau(listOf(dep("Galette", 40, "2027-01-08"))).prevoir
        assertEquals("Elle tombe après la paie attendue le 5 janv. : garde 40 € sur celle-ci.", APrevoir.conseil(janvier, janvier.depenses.single(), today).lisible())
    }

    @Test fun questionSurCeQuIlFautPrevoir() {
        fun reponse(l: List<PlannedExpenseEntity>) = QuestionEngine(listOf(compte), cats, emptyList(), emptyList(), emptyList(), today, tableau = tableau(l)).answer("Qu'est-ce que je dois prévoir ?")
        assertTrue(reponse(emptyList()).understood)
        assertTrue(reponse(emptyList()).text.startsWith("Rien n'est noté"))
        val r = reponse(listOf(dep("Noël", 300, "2027-12-15"), dep("Anniversaire", 60, "2026-12-20"))).text.lisible()
        assertTrue("douze paies pour Noël et l'anniversaire de l'an prochain : $r", r.startsWith("30 € à mettre de côté à chaque paie"))
        assertTrue(r, r.contains("Anniversaire le 20 déc. (60 €), Noël le 15 déc. 2027 (300 €)"))
    }

    /** « Prochaines échéances ? » dit tout ce qui est compté, même sans aucune échéance saisie ; l'IA du téléphone reçoit la même liste. */
    @Test fun prochainesEcheancesCompletes() {
        val mobile = (7..11).map { tx(LocalDate.of(2026, it, 28).toString(), -22_99, "PRLV SEPA MOBILE EXEMPLE", assurances) }
        val t = Tableau.calculer(listOf(compte), mobile, emptyList(), cats, cycle, today, prevues = listOf(dep("Anniversaire", 60, "2026-12-20"), dep("Noël", 300, "2027-12-15")),
            coffre = listOf(CoffrePaymentEntity("coffre-1", "Cantine", d("2026-12-18").toEpochDay(), 45_60)))
        val r = QuestionEngine(listOf(compte), cats, mobile, emptyList(), emptyList(), today, tableau = t).answer("Prochaines échéances ?").text.lisible()
        assertEquals("Jusqu'au 4 janv. :\n• 18/12 Cantine : −45,60 €\n• 20/12 Anniversaire : −60,00 €\n• 28/12 Mobile Exemple : −22,99 €", r)
        val ia = app.moneypilot.domain.AiPrompts.context(listOf(compte), cats, mobile, emptyList(), today, t.situation, Foyer(), t).lisible()
        assertTrue(ia, ia.contains("Cantine −45,60 € le 2026-12-18") && ia.contains("Dépenses à prévoir : 30 € à mettre de côté à chaque paie."))
    }

    @Test fun realiteDitQuandLArgentNExistePas() {
        val b = bilan(dep("Noël", 260, "2027-12-15"))
        val sec = Foyer.Habitudes(6, 5, 12, 60, 12, 15, 90_00)
        assertEquals("D'habitude, il ne reste rien avant la paie (5 fois sur 6) : cet argent se prend sur la vie courante, 5 € de moins par semaine.", APrevoir.realite(b, null, sec)!!.lisible())
        assertEquals("Pris sur la vie courante, c'est 5 € de moins par semaine.", APrevoir.realite(b, null, sec.copy(aSec = 1))!!.lisible())
        assertNull(APrevoir.realite(bilan(), null, sec))
    }

    // ---------- Avec Coffre ----------

    @Test fun paiementDeCoffreEtDepenseNoteeUneSeuleFois() {
        val taxe = CoffrePaymentEntity("coffre-9", "Taxe foncière", d("2027-10-15").toEpochDay(), 640_00)
        val seul = tableau(emptyList(), coffre = listOf(taxe)).prevoir
        assertEquals("paiement lointain de Coffre : à préparer", listOf("Taxe foncière"), seul.sommes.map { it.nom })
        assertEquals(64_00L, seul.effort.parPaieCents)
        val double = tableau(listOf(dep("Taxe foncière", 600, "2027-10-20")), coffre = listOf(taxe)).prevoir
        assertEquals("notée aussi à la main : une seule fois", 1, double.sommes.size)
        val proche = CoffrePaymentEntity("coffre-10", "Vétérinaire", d("2026-12-18").toEpochDay(), 85_40)
        val t = tableau(listOf(dep("Vétérinaire", 80, "2026-12-20")), coffre = listOf(proche))
        assertEquals("d'ici la paie, la ligne de Coffre l'emporte", tableau(emptyList()).situation.resteCents - 85_40, t.situation.resteCents)
        assertTrue(t.echeances.single().source == Echeancier.Source.COFFRE)
    }
}
