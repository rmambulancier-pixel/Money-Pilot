package app.moneypilot

import android.content.pm.PackageInfo
import app.moneypilot.domain.Echange
import app.moneypilot.domain.Resume
import app.moneypilot.exchange.ResumeProvider
import app.moneypilot.widget.CentreNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** v0.18.0 : Centre lit la ligne résumé et est prévenu quand elle change. Exemples inventés. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class V0180Test {
    private val nb = '\u00A0'
    private val synchro = java.time.OffsetDateTime.parse("2026-12-18T12:30:00+01:00")
    private fun ligne(statut: String = "tient au rythme habituel", principal: String = "18${nb}€/j sûr · 420${nb}€ jusqu'au 31 déc.",
        ton: Resume.Ton = Resume.Ton.NORMAL, du: java.time.OffsetDateTime? = synchro) = Resume.Ligne(principal, statut, ton, du)

    @Test fun constantesDeCentre() {
        assertEquals("fr.centre.app", Echange.CENTRE_PACKAGE)
        assertEquals("C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49", Echange.CENTRE_CERT_SHA256)
        assertEquals(64, Echange.CENTRE_CERT_SHA256.length)
        val i = CentreNotifier.intent()
        assertEquals("fr.centre.app.action.REFRESH", i.action)
        assertEquals("fr.centre.app", i.`package`)
        assertNull(i.extras)                                                   // aucune donnée dans la diffusion
    }

    /** Seuls le titre, le ton et la date des données valent un signal. */
    @Test fun signalSeulementSiTitreTonOuDateDesDonnees() {
        val last = Resume.cle(ligne())
        assertFalse(CentreNotifier.changed(last, ligne()))
        assertFalse(CentreNotifier.changed(last, ligne(statut = "à sec le 28/12 au rythme habituel")))
        assertFalse(CentreNotifier.changed(last, ligne().copy(details = listOf(Resume.Detail("Échéance", "31 décembre")))))
        assertTrue(CentreNotifier.changed(last, ligne(principal = "17${nb}€/j sûr · 400${nb}€ jusqu'au 31 déc.")))
        assertTrue(CentreNotifier.changed(last, ligne(principal = "18${nb}€/j sûr · 420${nb}€ jusqu'au 30 déc.")))
        assertTrue(CentreNotifier.changed(last, ligne(ton = Resume.Ton.ORANGE)))
        assertTrue(CentreNotifier.changed(last, ligne(du = synchro.plusHours(8))))
        assertTrue(CentreNotifier.changed(last, ligne(du = null)))
    }

    /** Le même état relu plus tard donne la même ligne : rien n'y dépend de l'heure de lecture. */
    @Test fun ligneStableDUneLectureALAutre() {
        val today = java.time.LocalDate.parse("2026-12-18")
        val safe = app.moneypilot.domain.SafeToSpend.Result(app.moneypilot.domain.SafeToSpend.Mode.PER_DAY, 18_00, 252_00, 252_00, 252_00, 14, 0,
            app.moneypilot.domain.PayCycle.NextPay(today.plusDays(14), false))
        assertEquals(Resume.ligne(safe, today), Resume.ligne(safe, today))
        assertFalse(Regex("""\d{1,2}h\d{2}|il y a""").containsMatchIn(Resume.ligne(safe, today).statut + Resume.ligne(safe, today).principal))
    }

    @Test fun premiereLigneEtCoupureSignalees() {
        assertTrue(CentreNotifier.changed("", ligne()))
        val coupe = Resume.indisponible(Resume.Etat.DESACTIVE_CENTRE)
        assertEquals("lien avec Centre coupé", coupe.principal)
        assertEquals(Resume.Ton.GRIS, coupe.ton)
        assertTrue(CentreNotifier.changed(Resume.cle(ligne()), coupe))
    }

    @Test fun baseFermeeNeDeclenchePasDeDiffusion() {
        assertFalse(CentreNotifier.changed(Resume.cle(ligne()), Resume.indisponible(Resume.Etat.INDISPONIBLE)))
    }

    @Test fun lecteursAutorises() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        // Paquets inconnus, absents ou au certificat inattendu : refusés.
        assertNull(ResumeProvider.reader(ctx, null))
        assertNull(ResumeProvider.reader(ctx, "com.exemple.intrus"))
        assertNull(ResumeProvider.reader(ctx, Echange.CENTRE_PACKAGE))                       // pas installé
        shadowOf(ctx.packageManager).installPackage(PackageInfo().apply { packageName = Echange.CENTRE_PACKAGE })
        assertNull(ResumeProvider.reader(ctx, Echange.CENTRE_PACKAGE))                       // installé, autre signature
        assertNull(ResumeProvider.reader(ctx, Echange.ETAL_PACKAGE))
    }

    @Test fun champsFacultatifsSelonLeLecteur() {
        val l = ligne().copy(details = (1..12).map { Resume.Detail("Repère $it", "valeur", Resume.Ton.ORANGE) })
        val genere = java.time.OffsetDateTime.parse("2026-12-18T19:50:00+01:00")
        val etal = Resume.json(l, genere)
        assertTrue(etal.startsWith("{\"version\":1,"))
        assertTrue(etal.contains("\"donneesDu\":\"2026-12-18T12:30:00+01:00\""))
        assertFalse(etal.contains("details"))
        val centre = Resume.json(l, genere, avecDetails = true)
        assertEquals(10, Regex("\"libelle\"").findAll(centre).count())
        assertTrue(centre.contains("{\"libelle\":\"Repère 1\",\"valeur\":\"valeur\",\"ton\":\"orange\"}"))
        assertFalse(Resume.json(ligne(du = null), genere, avecDetails = true).contains("donneesDu"))
        assertEquals(1, Resume.VERSION)
    }
}
