package app.moneypilot

import app.moneypilot.data.bank.EnableBankingClient
import app.moneypilot.data.bank.MerchantLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MerchantLookupTest {
    @Test fun seul_le_nom_du_commerce_et_la_ville_sortent() {
        var sent = ""
        val http = EnableBankingClient.Http { _, url, headers, body ->
            sent = url; assertNull(body); assertFalse(headers.containsKey("Authorization"))
            200 to """[{"category":"boundary","type":"administrative","name":"x"},{"category":"amenity","type":"restaurant","name":"Deliziosi"}]"""
        }
        val r = MerchantLookup(http).lookup("DELIZIOSI", "Mont-de-Marsan")
        assertEquals("Restaurants et sorties", r?.category)
        assertEquals("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&countrycodes=fr&q=deliziosi+Mont-de-Marsan", sent)
    }

    @Test fun personnes_et_virements_jamais_recherches() {
        assertFalse(MerchantLookup.eligible("Noah Ferrete Ponthieux From Noah F", "NOAH FERRETE"))
        assertFalse(MerchantLookup.eligible("To Sergine Weidmann", "SERGINE WEIDMANN"))
        assertFalse(MerchantLookup.eligible("Google Pay Top-Up by *0744", "GOOGLE PAY"))
        assertTrue(MerchantLookup.eligible("Moun Prestige", "MOUN PRESTIGE"))
    }

    @Test fun correspondances_et_absence() {
        assertEquals("Transport", MerchantLookup.categoryFor("amenity", "fuel"))
        assertEquals("Beauté et bien-être", MerchantLookup.categoryFor("shop", "hairdresser"))
        assertNull(MerchantLookup.parse("[]"))
        assertNull(MerchantLookup.parse("pas du json"))
    }
}
