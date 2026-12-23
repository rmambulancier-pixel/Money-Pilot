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
    private fun ligne(statut: String) = Resume.Ligne("18${nb}€/j sûr · 420${nb}€ dispo", statut, Resume.Ton.NORMAL)

    @Test fun constantesDeCentre() {
        assertEquals("fr.centre.app", Echange.CENTRE_PACKAGE)
        assertEquals("C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49", Echange.CENTRE_CERT_SHA256)
        assertEquals(64, Echange.CENTRE_CERT_SHA256.length)
        val i = CentreNotifier.intent()
        assertEquals("fr.centre.app.action.REFRESH", i.action)
        assertEquals("fr.centre.app", i.`package`)
        assertNull(i.extras)                                                   // aucune donnée dans la diffusion
    }

    @Test fun lHeureDeCalculNEstPasUnChangement() {
        assertEquals(Resume.cle(ligne("jusqu'au 31/12 · 14h05")), Resume.cle(ligne("jusqu'au 31/12 · 18h40")))
        assertEquals(Resume.cle(Resume.Ligne("a", "14h05", Resume.Ton.ROUGE)), Resume.cle(Resume.Ligne("a", "09h00", Resume.Ton.ROUGE)))
        val last = Resume.cle(ligne("jusqu'au 31/12 · 14h05"))
        assertFalse(CentreNotifier.changed(last, ligne("jusqu'au 31/12 · 19h00")))
        assertTrue(CentreNotifier.changed(last, ligne("jusqu'au 30/12 · 19h00")))              // fin de période
        assertTrue(CentreNotifier.changed(last, Resume.Ligne(ligne("").principal, "jusqu'au 31/12 · 19h00", Resume.Ton.ORANGE)))
        assertTrue(CentreNotifier.changed(last, Resume.Ligne("17${nb}€/j sûr · 400${nb}€ dispo", "jusqu'au 31/12 · 19h00", Resume.Ton.NORMAL)))
    }

    @Test fun premiereLigneEtCoupureSignalees() {
        assertTrue(CentreNotifier.changed("", ligne("jusqu'au 31/12 · 14h05")))
        val coupe = Resume.indisponible(Resume.Etat.DESACTIVE_CENTRE)
        assertEquals("lien avec Centre coupé", coupe.principal)
        assertEquals(Resume.Ton.GRIS, coupe.ton)
        assertTrue(CentreNotifier.changed(Resume.cle(ligne("jusqu'au 31/12 · 14h05")), coupe))
    }

    @Test fun baseFermeeNeDeclenchePasDeDiffusion() {
        assertFalse(CentreNotifier.changed(Resume.cle(ligne("jusqu'au 31/12 · 14h05")), Resume.indisponible(Resume.Etat.INDISPONIBLE)))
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

    @Test fun formatInchange() {
        val json = Resume.json(ligne("jusqu'au 31/12 · 14h05"), java.time.OffsetDateTime.parse("2026-12-18T19:50:00+01:00"))
        assertTrue(json.startsWith("{\"version\":1,"))
        assertEquals(1, Resume.VERSION)
    }
}
