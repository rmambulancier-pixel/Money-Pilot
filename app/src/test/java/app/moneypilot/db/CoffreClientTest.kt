package app.moneypilot.db

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.moneypilot.AppSettings
import app.moneypilot.data.Repository
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.domain.Coffre
import app.moneypilot.domain.Foyer
import app.moneypilot.domain.importing.ImportPlanner
import app.moneypilot.domain.importing.ImportedLine
import app.moneypilot.exchange.CoffreClient
import app.moneypilot.exchange.CoffreClient.Etat
import app.moneypilot.ui.ImportSession
import app.moneypilot.ui.MainViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** Dialogue avec un Coffre simulé : lien coupé, réponse illisible, document déchiffré, et effet sur la liste gardée. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CoffreClientTest {
    class FauxCoffre : ContentProvider() {
        companion object { var json: String? = null; var coupe = false; var octets = ByteArray(0) }
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
            if (coupe) throw SecurityException("Lien avec MoneyPilot coupé dans Coffre")
            return json?.let { MatrixCursor(arrayOf("json")).apply { addRow(arrayOf(it)) } }
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (coupe) throw SecurityException("Lien avec MoneyPilot coupé dans Coffre")
            val f = File.createTempFile("releve", null).apply { writeBytes(octets); deleteOnExit() }
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun getType(uri: Uri) = "application/pdf"
        override fun insert(uri: Uri, v: ContentValues?): Uri? = error("lecture seule")
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = error("lecture seule")
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = error("lecture seule")
    }

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    @Before fun prepare() {
        FauxCoffre.json = null; FauxCoffre.coupe = false; FauxCoffre.octets = ByteArray(0)
        Robolectric.setupContentProvider(FauxCoffre::class.java, Coffre.AUTHORITY)
    }
    private fun lire() = CoffreClient.interroger(ctx, "paiements", Coffre::paiements)

    @Test fun reponsesDeCoffre() {
        FauxCoffre.json = """{"version":1,"paiements":[{"cle":"coffre-1","jour":"2027-01-03","libelle":"Cantine","montantCentimes":4560,"devise":"EUR"}]}"""
        assertEquals(Etat.OK, lire().etat)
        assertEquals(45_60L, lire().valeur!!.single().amountCents)
        FauxCoffre.json = """{"version":9}"""
        assertEquals(Etat.ILLISIBLE, lire().etat)
        FauxCoffre.json = null
        assertEquals("aucune réponse", Etat.ILLISIBLE, lire().etat)
        FauxCoffre.coupe = true
        assertEquals(Etat.COUPE, lire().etat)
        assertNull(lire().valeur)
        assertTrue(Etat.COUPE.phrase, Etat.COUPE.phrase.startsWith("Lien coupé dans Coffre."))
    }

    /** Sans la bonne application signée par la bonne clé, MoneyPilot ne demande rien. */
    @Test fun applicationAbsenteOuMalSignee() {
        assertEquals(Etat.ABSENT, CoffreClient.verifier(ctx))
        shadowOf(ctx.packageManager).installPackage(PackageInfo().apply { packageName = Coffre.PACKAGE })
        assertEquals(Etat.INCONNU, CoffreClient.verifier(ctx))
        FauxCoffre.json = """{"version":1,"paiements":[]}"""
        assertEquals("rien n'est demandé à une application inconnue", Etat.INCONNU, CoffreClient.paiements(ctx).etat)
        assertEquals(Etat.INCONNU, CoffreClient.document(ctx, releve(byteArrayOf(1))).etat)
    }

    private fun releve(b: ByteArray) = Coffre.Releve(CoffreClient.empreinte(b), "content://${Coffre.AUTHORITY}/document/40", "application/pdf", b.size.toLong(), null, null, null)

    @Test fun documentAccepteSeulementAvecSonEmpreinte() {
        val b = "Relevé d'exemple".toByteArray()
        FauxCoffre.octets = b
        assertArrayEquals(b, CoffreClient.telecharger(ctx, releve(b)).valeur)
        assertEquals("contenu différent de l'annonce", Etat.ILLISIBLE, CoffreClient.telecharger(ctx, releve(byteArrayOf(1, 2))).etat)
        FauxCoffre.coupe = true
        assertEquals(Etat.COUPE, CoffreClient.telecharger(ctx, releve(b)).etat)
    }

    /** Un relevé dont tout est déjà là est rangé sans aperçu ; à plusieurs comptes, seuls ceux qui ont du nouveau s'ouvrent. */
    @Test fun releveRepris() {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val vm = MainViewModel(Repository(db)).apply { settings = AppSettings(ctx) }
            fun session(titre: String, statut: ImportPlanner.Status, sha: String?) = ImportSession(titre, 1, "PDF",
                listOf(ImportPlanner.PlannedLine(ImportedLine("x", LocalDate.of(2026, 10, 3), -12_00, "EXEMPLE"), statut)), coffreSha = sha)
            val connu = session("Connu", ImportPlanner.Status.ALREADY_IMPORTED, "a")
            vm.ouvrirApercus(listOf(connu), "a")
            assertNull(vm.importSession.value)
            assertEquals(setOf("a"), vm.settings!!.coffreReleves)
            vm.ouvrirApercus(listOf(connu, session("Un", ImportPlanner.Status.NEW, "b"), session("Deux", ImportPlanner.Status.POSSIBLE_DUPLICATE, "b")), "b")
            assertEquals("Un", vm.importSession.value!!.title)
            assertEquals(listOf("Deux"), vm.pendingReviews.value.map { it.title })
            assertEquals("pas encore validé", setOf("a"), vm.settings!!.coffreReleves)
            vm.ouvrirApercus(listOf(connu.copy(coffreSha = null)), null)
            assertEquals("fichier choisi à la main : l'aperçu s'ouvre comme avant", "Connu", vm.importSession.value!!.title)
        } finally { db.close() }
    }

    @Test fun effacerLesDonneesOublieCeQuiLesDecrivait() {
        val s = AppSettings(ctx).apply { coffreReleves = setOf("a"); prevoirIgnorees = setOf("noel"); planDuMois = "{}"; foyer = Foyer(2, 1, 0); lienCoffre = false; lockEnabled = false }
        s.oublierDonnees()
        assertTrue(s.coffreReleves.isEmpty() && s.prevoirIgnorees.isEmpty() && s.planDuMois.isEmpty() && !s.foyer.renseigne)
        assertTrue("sécurité et liens gardés", !s.lienCoffre && !s.lockEnabled)
    }

    @Test fun listeRemplaceeEnEntierSansCreerDOperation() {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            runBlocking {
                val repo = Repository(db)
                fun ok(vararg l: CoffrePaymentEntity) = CoffreClient.Reponse(Etat.OK, l.toList())
                val a = CoffrePaymentEntity("coffre-1", "Cantine", 20_600, 45_60); val b = CoffrePaymentEntity("coffre-2", "Facture", 20_590, null)
                CoffreClient.appliquer(ok(a, b), repo)
                assertEquals(listOf(b, a), db.coffrePayments().getAll())
                CoffreClient.appliquer(CoffreClient.Reponse(Etat.ILLISIBLE), repo)
                assertEquals("réponse illisible : la dernière liste reste", 2, db.coffrePayments().getAll().size)
                CoffreClient.appliquer(ok(a.copy(amountCents = 47_00)), repo)
                assertEquals("payé ou supprimé dans Coffre : retiré ; montant corrigé : repris", listOf(a.copy(amountCents = 47_00)), db.coffrePayments().getAll())
                CoffreClient.appliquer(CoffreClient.Reponse(Etat.COUPE), repo)
                assertTrue("lien coupé : plus rien n'est gardé", db.coffrePayments().getAll().isEmpty())
                assertTrue("aucune opération créée", db.transactions().getAll().isEmpty())
            }
        } finally { db.close() }
    }
}
