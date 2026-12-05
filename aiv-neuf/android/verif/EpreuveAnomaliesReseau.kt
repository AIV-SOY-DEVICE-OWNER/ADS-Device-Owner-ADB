// EpreuveAnomaliesReseau.kt — 1.7.1 : règles « volume envoyé » et « échecs réseau ».
//
// Ce qu'on vérifie : le seuil franchi ne sonne qu'une fois, le réarmement après que la fenêtre
// est redescendue, le delta d'envoi (base à l'ouverture, aucune base = 0, autre démarrage = 0,
// recul = 0), le compte des échecs par app + destination, l'annulation par un échange réussi
// vers la même destination (et pas vers une autre), le flux réinitialisé et le flux sans app
// ignorés, les groupes relus sur disque, et rien de publié si l'engagement échoue.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.CodecCorrelation
import com.jaivu.aiv.coeur.Donnee
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.ESSAIS_ENGAGEMENT_MAX
import com.jaivu.aiv.coeur.MoteurCorrelation
import com.jaivu.aiv.coeur.RAISON_ECHECS_RESEAU
import com.jaivu.aiv.coeur.RAISON_VOLUME_ENVOYE
import com.jaivu.aiv.coeur.ReglesReseau
import com.jaivu.aiv.coeur.SourceAiv
import com.jaivu.aiv.coeur.StockageCorrelationMemoire
import com.jaivu.aiv.coeur.ValeurJson
import com.jaivu.aiv.coeur.ValidateurFlux

object EpreuveAnomaliesReseau {

    private const val APP = "com.exemple.app"
    private const val MIO = 1_048_576L
    private val REGLES = ReglesReseau(volumeOctets = MIO, fenetreMs = 300_000L, echecsSeuil = 8)

    private fun t(v: String) = ValeurJson.Texte(v)
    private fun n(v: Long) = ValeurJson.Nombre(v.toDouble())

    /** Fabrique d'événements réseau : numéros croissants, horloge donnée en ms. */
    private class Scenario {
        var seq = 0
        val evenements = mutableListOf<EvenementJournal>()
        private var idNatif = 0L

        fun idFlux(graine: Int): String = "%032x".format(graine)

        fun flux(ms: Long, type: String, id: String, paquet: String? = APP, ip: String = "1.2.3.4", port: Long = 443,
                 tx: Long? = null, rx: Long? = null, resultat: String? = null, boot: Int = 1, code: Long? = null): EvenementJournal {
            seq++
            idNatif++
            val f = linkedMapOf<String, ValeurJson>(
                "observation_type" to t(type), "flow_correlation_id" to t(id), "native_flow_id" to n(idNatif),
                "ip_version" to n(4), "protocol" to t("TCP"), "local_ip" to t("10.111.0.2"), "local_port" to n(40000),
                "remote_ip" to t(ip), "port" to n(port), "uid" to n(if (paquet == null) -1 else 10123),
                "packages" to ValeurJson.Liste(if (paquet == null) emptyList() else listOf(t(paquet))),
                "attribution_status" to t(if (paquet == null) "UNRESOLVED" else "ATTRIBUTED_PACKAGE"),
                "first_observed_elapsed_ms" to n(ms)
            )
            if (tx != null) {
                f["tx_bytes"] = n(tx); f["rx_bytes"] = n(rx ?: 0L)
                f["first_outbound_elapsed_ms"] = n(ms); f["first_inbound_elapsed_ms"] = if ((rx ?: 0L) > 0) n(ms) else ValeurJson.Nul
                f["last_packet_elapsed_ms"] = n(ms)
            }
            if (resultat != null) {
                f["result"] = t(resultat)
                f["error_code"] = n(code ?: when (resultat) { "ferme" -> 3L; "reinitialise" -> 7L; "injoignable" -> 8L; else -> 5L })
            }
            val nom = when (type) { "FLOW_OPEN" -> "flux_ouvert"; "FLOW_UPDATE" -> "flux_cumul"; else -> "flux_ferme" }
            val e = EvenementJournal(
                eventId = Epreuve.digestDe(seq), seq = seq.toLong(), bootId = Epreuve.demarrageDe(boot),
                elapsedMs = ms, utcMillis = Epreuve.HEURE_2026_11_14 + ms, categorie = "reseau",
                evenement = nom, gravite = "info", source = SourceAiv.AIV, paquet = paquet,
                donnees = mapOf(Donnee.FLUX to ValeurJson.Objet(f))
            )
            evenements += e
            return e
        }

        /** Un flux qui envoie [pas] octets tous les [intervalle] ms, [n] relevés à partir de [debut]. */
        fun envoi(debut: Long, id: String, pas: Long, nombre: Int, intervalle: Long = 10_000L, boot: Int = 1) {
            flux(debut, "FLOW_OPEN", id, boot = boot)
            for (i in 1..nombre) flux(debut + i * intervalle, "FLOW_UPDATE", id, tx = pas * i, rx = 100L * i, boot = boot)
        }

        /** [nombre] flux fermés en échec vers [ip], un par seconde à partir de [debut]. */
        fun echecs(debut: Long, nombre: Int, ip: String = "1.2.3.4", graine: Int = 1000, resultat: String = "injoignable", code: Long? = null) {
            for (i in 0 until nombre) {
                val id = idFlux(graine + i)
                flux(debut + i * 1_000L, "FLOW_OPEN", id, ip = ip)
                flux(debut + i * 1_000L + 500L, "FLOW_CLOSED", id, ip = ip, tx = 60L, rx = 0L, resultat = resultat, code = code)
            }
        }
    }

    private fun moteur(store: StockageCorrelationMemoire) = MoteurCorrelation(store, reglesReseau = REGLES)

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Anomalies réseau — volume et échecs (1.7.1)")

        // 0. Les flux fabriqués ici ont la forme du journal (sinon l'épreuve ne prouve rien).
        run {
            val s = Scenario()
            s.envoi(1_000L, s.idFlux(1), 300_000L, 2)
            s.echecs(60_000L, 1)
            s.flux(70_000L, "FLOW_CLOSED", s.idFlux(2), tx = 10L, rx = 10L, resultat = "ferme")
            h.verifier("flux d'épreuve conformes au validateur", s.evenements.all { ValidateurFlux.valide(it.donnees[Donnee.FLUX]!!) })
        }

        // 1. Volume : le seuil franchi sonne UNE fois, pas à chaque relevé au-dessus.
        run {
            val s = Scenario()
            s.envoi(1_000L, s.idFlux(1), 300_000L, 10)      // 300 ko toutes les 10 s : 4e relevé = 1,2 Mo ≥ 1 Mio
            val store = StockageCorrelationMemoire()
            val bilan = moteur(store).traiter(s.evenements)
            h.egal("volume : une seule alerte au passage du seuil", 1, bilan.alertesPubliees.size)
            h.egal("volume : règle", RAISON_VOLUME_ENVOYE, bilan.alertesPubliees.firstOrNull()?.raison)
            h.egal("volume : sonne au 4e relevé (seq 5)", 5L, bilan.alertesPubliees.firstOrNull()?.seqDeclencheur)
            val g = store.charger().groupes.single()
            h.egal("volume : un groupe, une occurrence", 1, g.occurrences)
            h.egal("volume : sujet = tout l'envoi", MoteurCorrelation.SUJET_VOLUME, g.sujet)
            h.verifier("volume : le déclencheur est une preuve du groupe", 5L in g.preuves)
            // Relancé sur les mêmes événements : rien de neuf (déjà engagé).
            h.egal("volume : rien republié", 0, moteur(store).traiter(s.evenements).alertesPubliees.size)
        }

        // 2. Réarmement : la fenêtre redescend sous le seuil (silence > fenêtre), un nouveau passage sonne.
        run {
            val s = Scenario()
            s.envoi(1_000L, s.idFlux(1), 300_000L, 6)                  // passe le seuil vers 41 s
            s.envoi(1_000L + 400_000L, s.idFlux(2), 300_000L, 6)       // 400 s plus tard : fenêtre vide, repasse
            val store = StockageCorrelationMemoire()
            val bilan = moteur(store).traiter(s.evenements)
            h.egal("réarmement : deux alertes (deux passages)", 2, bilan.alertesPubliees.size)
            h.egal("1.7.2 : anomalies numérotées 1 puis 2", listOf(1L, 2L), bilan.alertesPubliees.map { it.numero })
            h.egal("1.7.2 : prochain numéro gardé dans l'état", 3L, store.charger().prochainNumero)
            val g = store.charger().groupes.single()
            h.egal("réarmement : même groupe, deux occurrences", 2, g.occurrences)
            h.verifier("réarmement : chaque déclencheur est dans la période du groupe",
                bilan.alertesPubliees.all { it.seqDeclencheur in g.premierSeq..g.dernierSeq })
            val s2 = Scenario()
            s2.envoi(1_000L, s2.idFlux(9), 300_000L, 6)
            val suite = moteur(store).traiter(s2.evenements.map { it.copy(seq = it.seq + 1000L) })
            h.egal("1.7.2 : la suivante continue la numérotation (3)", listOf(3L), suite.alertesPubliees.map { it.numero })
        }

        // 3. Pas de réarmement tant que la fenêtre reste au-dessus : envoi continu pendant 20 minutes.
        run {
            val s = Scenario()
            s.envoi(1_000L, s.idFlux(1), 300_000L, 120)                // 1 relevé / 10 s, 1,8 Mo par minute
            val bilan = moteur(StockageCorrelationMemoire()).traiter(s.evenements)
            h.egal("envoi continu au-dessus : une seule alerte", 1, bilan.alertesPubliees.size)
        }

        // 4. Sans base, le delta vaut 0 (jamais le cumul entier) ; autre démarrage = 0 ; recul = 0.
        run {
            val s = Scenario()
            val a = s.idFlux(1)
            s.flux(1_000L, "FLOW_UPDATE", a, tx = 50 * MIO, rx = 10L)  // pas d'ouverture vue : base seulement
            s.flux(2_000L, "FLOW_UPDATE", a, tx = 50 * MIO + 100, rx = 10L)
            val b = s.idFlux(2)
            s.flux(3_000L, "FLOW_OPEN", b, boot = 1)
            s.flux(4_000L, "FLOW_UPDATE", b, tx = 20 * MIO, rx = 10L, boot = 2)
            val c = s.idFlux(3)
            s.flux(5_000L, "FLOW_OPEN", c)
            s.flux(6_000L, "FLOW_UPDATE", c, tx = 900_000L, rx = 10L)
            s.flux(7_000L, "FLOW_UPDATE", c, tx = 10L, rx = 10L)           // recul : delta 0, nouvelle base 10
            s.flux(8_000L, "FLOW_UPDATE", c, tx = 100_000L, rx = 10L)      // +99 990 : total 999 990 < 1 Mio
            val bilan = moteur(StockageCorrelationMemoire()).traiter(s.evenements)
            h.egal("sans base / autre démarrage / recul : aucune alerte", 0, bilan.alertesPubliees.size)
        }

        // 5. Un flux court (ouverture puis fermeture) compte depuis 0 octet.
        run {
            val s = Scenario()
            val a = s.idFlux(1)
            s.flux(1_000L, "FLOW_OPEN", a)
            s.flux(2_000L, "FLOW_CLOSED", a, tx = 2 * MIO, rx = 10L, resultat = "ferme")
            val bilan = moteur(StockageCorrelationMemoire()).traiter(s.evenements)
            h.egal("flux court : l'ouverture sert de base 0", 1, bilan.alertesPubliees.size)
        }

        // 6. Échecs : 8 vers la même destination sonnent une fois ; le 9e ne resonne pas.
        run {
            val s = Scenario()
            s.echecs(1_000L, 9)
            val store = StockageCorrelationMemoire()
            val bilan = moteur(store).traiter(s.evenements)
            h.egal("échecs : une alerte", 1, bilan.alertesPubliees.size)
            h.egal("échecs : règle", RAISON_ECHECS_RESEAU, bilan.alertesPubliees.firstOrNull()?.raison)
            h.egal("échecs : sonne au 8e (seq 16)", 16L, bilan.alertesPubliees.firstOrNull()?.seqDeclencheur)
            h.egal("échecs : sujet = adresse:port protocole", "1.2.3.4:443 TCP", store.charger().groupes.single().sujet)
        }

        // 7. Échecs comptés par destination : 7 vers A + 7 vers B ne sonnent pas.
        run {
            val s = Scenario()
            s.echecs(1_000L, 7, ip = "1.2.3.4", graine = 100)
            s.echecs(1_000L + 20_000L, 7, ip = "5.6.7.8", graine = 200)
            h.egal("échecs : 7 + 7 sur deux destinations, aucune alerte", 0, moteur(StockageCorrelationMemoire()).traiter(s.evenements).alertesPubliees.size)
        }

        // 8. Annulation : un échange réussi vers la même destination dans la fenêtre.
        run {
            val s = Scenario()
            val ok = s.idFlux(9)
            s.flux(500L, "FLOW_OPEN", ok)
            s.flux(800L, "FLOW_CLOSED", ok, tx = 500L, rx = 4_000L, resultat = "ferme")
            s.echecs(1_000L, 10)
            h.egal("échecs annulés par un succès vers la même destination", 0, moteur(StockageCorrelationMemoire()).traiter(s.evenements).alertesPubliees.size)
        }

        // 9. Un succès vers une AUTRE destination n'annule pas.
        run {
            val s = Scenario()
            val ok = s.idFlux(9)
            s.flux(500L, "FLOW_OPEN", ok, ip = "9.9.9.9")
            s.flux(800L, "FLOW_CLOSED", ok, ip = "9.9.9.9", tx = 500L, rx = 4_000L, resultat = "ferme")
            s.echecs(1_000L, 8)
            h.egal("succès vers une autre destination : alerte quand même", 1, moteur(StockageCorrelationMemoire()).traiter(s.evenements).alertesPubliees.size)
        }

        // 10. Un succès sorti de la fenêtre n'annule plus ; un succès sans réception (rx = 0) n'annule pas.
        run {
            val s = Scenario()
            val vieux = s.idFlux(9)
            s.flux(500L, "FLOW_OPEN", vieux)
            s.flux(800L, "FLOW_CLOSED", vieux, tx = 500L, rx = 4_000L, resultat = "ferme")
            val muet = s.idFlux(10)
            s.flux(400_000L, "FLOW_OPEN", muet)
            s.flux(400_100L, "FLOW_CLOSED", muet, tx = 500L, rx = 0L, resultat = "ferme")
            s.echecs(401_000L, 8)
            h.egal("succès trop ancien ou sans réception : alerte", 1, moteur(StockageCorrelationMemoire()).traiter(s.evenements).alertesPubliees.size)
        }

        // 11. Réarmement des échecs : 8, silence plus long que la fenêtre, 8 encore → deux alertes.
        run {
            val s = Scenario()
            s.echecs(1_000L, 8, graine = 100)
            s.echecs(1_000L + 400_000L, 8, graine = 200)
            val store = StockageCorrelationMemoire()
            val bilan = moteur(store).traiter(s.evenements)
            h.egal("échecs réarmés : deux alertes", 2, bilan.alertesPubliees.size)
            h.egal("échecs réarmés : un groupe, deux occurrences", 2, store.charger().groupes.single().occurrences)
        }

        // 12. Réinitialisé : ni échec ni succès. Sans app : ignoré.
        run {
            val s = Scenario()
            s.echecs(1_000L, 10, resultat = "reinitialise")
            for (i in 0 until 10) {
                val id = s.idFlux(500 + i)
                s.flux(30_000L + i * 1_000L, "FLOW_OPEN", id, paquet = null)
                s.flux(30_000L + i * 1_000L + 500L, "FLOW_CLOSED", id, paquet = null, tx = 60L, rx = 0L, resultat = "erreur")
            }
            h.egal("réinitialisé et sans app : aucune alerte", 0, moteur(StockageCorrelationMemoire()).traiter(s.evenements).alertesPubliees.size)
        }

        // 12b. « erreur » : seul le code 5 (socket vers internet) compte ; 4 et 6 sont locaux au tunnel.
        run {
            val s = Scenario()
            s.echecs(1_000L, 5, resultat = "erreur", code = 4L, graine = 100)
            s.echecs(10_000L, 5, resultat = "erreur", code = 6L, graine = 200)
            h.egal("erreurs locales (4, 6) : aucune alerte", 0, moteur(StockageCorrelationMemoire()).traiter(s.evenements).alertesPubliees.size)
            val s2 = Scenario()
            s2.echecs(1_000L, 8, resultat = "erreur", code = 5L)
            h.egal("erreur de socket (5) : alerte au 8e", 1, moteur(StockageCorrelationMemoire()).traiter(s2.evenements).alertesPubliees.size)
        }

        // 13. Les groupes des deux règles passent le codec et se relisent à l'identique.
        run {
            val s = Scenario()
            s.envoi(1_000L, s.idFlux(1), 300_000L, 6)           // vers 1.2.3.4 : un succès pour cette adresse
            s.echecs(100_000L, 8, ip = "5.6.7.8")
            val store = StockageCorrelationMemoire()
            moteur(store).traiter(s.evenements)
            val etat = store.charger()
            h.egal("deux groupes (volume, échecs)", setOf(RAISON_VOLUME_ENVOYE, RAISON_ECHECS_RESEAU), etat.groupes.map { it.regle }.toSet())
            h.verifier("groupes conformes au codec", etat.groupes.all { CodecCorrelation.groupeValide(it) })
            h.egal("groupes relus à l'identique", etat.groupes, CodecCorrelation.depuisTexte(CodecCorrelation.versTexte(etat))?.groupes)
        }

        // 14. Engagement impossible : rien n'est publié, rien n'est engagé ; le lot repasse ensuite.
        run {
            val s = Scenario()
            s.echecs(1_000L, 8)                                       // 16 événements : un seul lot
            val store = StockageCorrelationMemoire()
            store.pannesAVenir = ESSAIS_ENGAGEMENT_MAX
            val m = moteur(store)
            val b1 = m.traiter(s.evenements)
            h.egal("panne : aucune alerte publiée", 0, b1.alertesPubliees.size)
            h.egal("panne : point de contrôle inchangé", -1L, store.charger().pointControle)
            val b2 = m.traiter(s.evenements)
            h.egal("après la panne : le lot repasse et sonne une fois", 1, b2.alertesPubliees.size)
        }

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
