package app.moneypilot.data.bank

import app.moneypilot.domain.Text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.URLEncoder

/**
 * Recherche facultative d'un commerce dans OpenStreetMap (service public Nominatim).
 *
 * Ce qui sort du téléphone : UNIQUEMENT le nom du marchand (deux mots au plus) et la ville de référence
 * saisie par l'utilisateur. Jamais de montant, de date, de compte, ni de nom de personne
 * (les virements et recharges sont exclus). Aucun identifiant, aucun compte : la requête est anonyme.
 * La réponse n'est qu'une PROPOSITION, validée à la main.
 */
class MerchantLookup(private val http: EnableBankingClient.Http = EnableBankingClient.Http.Default) {

    data class Suggestion(val category: String, val detail: String)

    fun lookup(merchantKey: String, city: String): Suggestion? {
        val q = (merchantKey.lowercase() + " " + city.trim()).trim()
        val url = "$BASE?format=jsonv2&limit=5&countrycodes=fr&q=" + URLEncoder.encode(q, "UTF-8")
        val (code, body) = http.request("GET", url, mapOf("User-Agent" to "MoneyPilot (application personnelle)", "Accept" to "application/json"), null)
        if (code !in 200..299) throw java.io.IOException("Recherche indisponible (HTTP $code)")
        return parse(body)
    }

    companion object {
        const val BASE = "https://nominatim.openstreetmap.org/search"
        private val json = Json { ignoreUnknownKeys = true }

        /** Vrai si le libellé désigne un commerce (et non une personne, un virement ou une recharge). */
        fun eligible(label: String, key: String): Boolean {
            val f = " ${Text.fold(label)} "
            if (key.length < 3) return false
            return listOf(" TO ", " FROM ", " VIREMENT", " VIR ", " TRANSFER", " TOP UP", " RECHARGE", " PAIEMENT ENVOYE", " REFUND").none { f.contains(it) }
        }

        fun parse(body: String): Suggestion? {
            val arr = runCatching { json.parseToJsonElement(body) as? JsonArray }.getOrNull() ?: return null
            for (e in arr) {
                val o = e.jsonObject
                val cls = (o["category"] as? JsonPrimitive)?.contentOrNull ?: (o["class"] as? JsonPrimitive)?.contentOrNull ?: continue
                val type = (o["type"] as? JsonPrimitive)?.contentOrNull ?: continue
                val cat = categoryFor(cls, type) ?: continue
                val name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                return Suggestion(cat, listOf(name, type.replace('_', ' ')).filter { it.isNotBlank() }.joinToString(" · "))
            }
            return null
        }

        fun categoryFor(cls: String, type: String): String? = when (cls) {
            "shop" -> when (type) {
                "supermarket", "convenience", "bakery", "butcher", "greengrocer", "frozen_food", "deli", "pastry", "seafood", "cheese", "beverages", "alcohol", "wine", "farm" -> "Alimentation"
                "clothes", "shoes", "fashion", "boutique", "jewelry" -> "Habillement"
                "hairdresser", "beauty", "cosmetics", "perfumery", "massage", "tattoo" -> "Beauté et bien-être"
                "doityourself", "hardware", "furniture", "garden_centre", "electronics", "appliance", "houseware", "interior_decoration", "kitchen", "paint" -> "Maison et bricolage"
                "car_repair", "car", "car_parts", "tyres", "motorcycle", "bicycle" -> "Transport"
                "pet", "pet_grooming" -> "Animaux"
                "tobacco", "newsagent", "kiosk", "lottery", "e-cigarette", "books", "games", "toys", "sports", "video_games", "music", "outdoor" -> "Loisirs"
                "chemist", "optician", "medical_supply", "hearing_aids" -> "Santé"
                "gift", "florist" -> "Cadeaux"
                "travel_agency" -> "Voyages"
                else -> "Divers"
            }
            "amenity" -> when (type) {
                "restaurant", "fast_food", "cafe", "bar", "pub", "ice_cream", "nightclub", "food_court", "biergarten" -> "Restaurants et sorties"
                "fuel", "parking", "car_wash", "car_rental", "charging_station", "taxi", "vehicle_inspection" -> "Transport"
                "pharmacy", "doctors", "dentist", "clinic", "hospital" -> "Santé"
                "veterinary" -> "Animaux"
                "cinema", "theatre", "casino", "arts_centre" -> "Loisirs"
                "school", "college", "kindergarten", "childcare" -> "Enfants et famille"
                "university", "driving_school", "library" -> "Éducation et formation"
                "post_office" -> "Divers"
                else -> null
            }
            "tourism" -> when (type) {
                "hotel", "guest_house", "camp_site", "motel", "hostel", "chalet", "apartment" -> "Voyages"
                "museum", "attraction", "theme_park", "zoo", "gallery" -> "Loisirs"
                else -> null
            }
            "leisure" -> "Loisirs"
            "healthcare" -> "Santé"
            "craft" -> "Divers"
            else -> null
        }
    }
}
