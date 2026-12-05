// EpreuveMoteur.kt — épreuves du moteur de corrélation (écrites d'après la spécification).
//
// Ce qu'on vérifie : lots de 64, engagement atomique, pannes et nouvel essai, arrêt après
// trois échecs, reprise sans doublon après redémarrage, flux inconnus conservés, compte simple
// qui ne sonne plus (1.7.1) et anciennes alertes gardées.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.MoteurCorrelation
import com.jaivu.aiv.coeur.StockageCorrelationMemoire
import com.jaivu.aiv.coeur.TAILLE_LOT_CORRELATION
import com.jaivu.aiv.coeur.ESSAIS_ENGAGEMENT_MAX

object EpreuveMoteur {

    /** n événements numérotés 1..n, avec l'acteur donné (ou sans acteur si null). */
    private fun flux(n: Int, acteur: String?): List<EvenementJournal> =
        (1..n).map { EpreuveCodec.evenementValide(it).copy(paquet = acteur) }

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Corrélation — lots, engagement, reprise, unknown, alertes")

        // 1. 150 événements : trois lots (64, 64, 22), tout engagé, rien en double.
        run {
            val store = StockageCorrelationMemoire()
            val bilan = MoteurCorrelation(store).traiter(flux(150, "com.exemple.app"))
            h.egal("lots engagés pour 150 événements", 3, bilan.lotsEngages)
            h.egal("événements engagés", 150, bilan.evenementsEngages)
            h.nul("pas d'arrêt", bilan.arret)
            h.egal("journal sans doublon", 150, store.journal.toSet().size)
            h.egal("point de contrôle = dernier numéro", 150L, store.charger().pointControle)
        }

        // 2. Pannes d'engagement, mais moins que le nombre d'essais : la passe réussit.
        run {
            val store = StockageCorrelationMemoire()
            store.pannesAVenir = 2
            val bilan = MoteurCorrelation(store).traiter(flux(10, "com.exemple.app"))
            h.egal("deux pannes comptées", 2, bilan.echecsEngagement)
            h.nul("la passe va au bout malgré les pannes", bilan.arret)
            h.egal("aucun doublon après nouvel essai", 10, store.journal.size)
        }

        // 3. Panne persistante : la passe s'arrête, rien du lot fautif n'est engagé.
        run {
            val store = StockageCorrelationMemoire()
            store.pannesAVenir = ESSAIS_ENGAGEMENT_MAX
            val bilan = MoteurCorrelation(store).traiter(flux(10, "com.exemple.app"))
            h.egal("arrêt après échecs répétés", "engagement_echoue", bilan.arret)
            h.egal("rien d'engagé", 0, store.journal.size)
            h.egal("point de contrôle inchangé", -1L, store.charger().pointControle)
        }

        // 4. Reprise après redémarrage : même stockage, nouveau moteur, aucun doublon.
        run {
            val store = StockageCorrelationMemoire()
            val evenements = flux(100, "com.exemple.app")
            MoteurCorrelation(store).traiter(evenements)
            val bilan2 = MoteurCorrelation(store).traiter(evenements)
            h.egal("rien de nouveau au second passage", 0, bilan2.evenementsEngages)
            h.egal("journal inchangé", 100, store.journal.size)
        }

        // 5. Flux sans acteur : conservés en UNKNOWN, jamais attribués à un acteur.
        run {
            val store = StockageCorrelationMemoire()
            MoteurCorrelation(store).traiter(flux(5, null) + flux(3, "com.exemple.app"))
            val etat = store.charger()
            h.egal("flux inconnus conservés", 5, etat.inconnus)
            h.egal("aucun acteur inventé pour les inconnus", setOf("com.exemple.app"), etat.compteParActeur.keys)
        }

        // 6. Depuis 1.7.1, le compte simple ne sonne plus : 200 événements d'un acteur, aucune alerte.
        run {
            val store = StockageCorrelationMemoire()
            val bilan = MoteurCorrelation(store).traiter(flux(200, "com.exemple.app"))
            h.egal("le compte simple ne sonne plus (1.7.1)", 0, bilan.alertesPubliees.size)
            h.egal("le compte simple reste tenu", 200, store.charger().compteParActeur["com.exemple.app"])
        }

        // 7. Les alertes d'avant 1.7.1 restent dans l'état et ne sont jamais republiées.
        run {
            val ancienne = com.jaivu.aiv.coeur.AlerteCorrelation("com.exemple.app", 50L, com.jaivu.aiv.coeur.RAISON_SEUIL_FLUX)
            val store = StockageCorrelationMemoire(com.jaivu.aiv.coeur.EtatCorrelation(alertes = listOf(ancienne)))
            val bilan = MoteurCorrelation(store).traiter(flux(12, "com.exemple.app"))
            h.egal("aucune alerte republiée", 0, bilan.alertesPubliees.size)
            h.egal("ancienne alerte gardée", listOf(ancienne), store.charger().alertes)
        }

        // 8. Lots : la taille de lot est celle de la spécification.
        h.egal("taille de lot = 64", 64, TAILLE_LOT_CORRELATION)

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
