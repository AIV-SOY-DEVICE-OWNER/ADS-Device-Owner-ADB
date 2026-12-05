// EpreuveAppOps.kt — 1.7.0 : contrat AppOps ADS → AIV, objet `appops` du journal, règle
// « accès sensible + réseau », groupes d'anomalies sur disque, regroupement des flux.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.AccesAppOps
import com.jaivu.aiv.coeur.CodecCorrelation
import com.jaivu.aiv.coeur.CodecJournal
import com.jaivu.aiv.coeur.ContratAppOps
import com.jaivu.aiv.coeur.ContratPorte
import com.jaivu.aiv.coeur.Donnee
import com.jaivu.aiv.coeur.EtatCorrelation
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.GroupeAnomalie
import com.jaivu.aiv.coeur.IdentiteActeur
import com.jaivu.aiv.coeur.MoteurCorrelation
import com.jaivu.aiv.coeur.RAISON_ACCES_SENSIBLE_RESEAU
import com.jaivu.aiv.coeur.RegroupementFlux
import com.jaivu.aiv.coeur.ReglesAcces
import com.jaivu.aiv.coeur.ResultatAppOps
import com.jaivu.aiv.coeur.SourceAiv
import com.jaivu.aiv.coeur.StockageCorrelationMemoire
import com.jaivu.aiv.coeur.ValeurJson
import com.jaivu.aiv.coeur.ValidateurFlux

object EpreuveAppOps {

    private fun t(v: String) = ValeurJson.Texte(v)
    private fun n(v: Long) = ValeurJson.Nombre(v.toDouble())

    /** Un message valide de n accès ; chaque paramètre peut être remplacé pour casser une règle. */
    private fun valider(
        n: Int = 2,
        paquets: Array<String?>? = Array(n) { "com.exemple.app" },
        uids: IntArray? = IntArray(n) { 10123 },
        ops: Array<String?>? = Array(n) { if (it == 0) "CAMERA" else "RECORD_AUDIO" },
        types: Array<String?>? = Array(n) { "acces" },
        etats: Array<String?>? = Array(n) { "top-s" },
        instants: LongArray? = LongArray(n) { 50_000L + it },
        durees: LongArray? = LongArray(n) { if (it == 0) -1L else 575L },
        envoi: Long? = 60_000L,
        maintenant: Long = 61_000L,
        releve: Long? = 7L,
        suivies: Array<String?>? = arrayOf("CAMERA", "RECORD_AUDIO", "FINE_LOCATION"),
        erreurs: Int? = 0
    ): ResultatAppOps = ContratAppOps.valider(412, envoi, maintenant, paquets, uids, ops, types, etats, instants, durees, releve, suivies, erreurs)

    private fun motif(r: ResultatAppOps): String? = (r as? ResultatAppOps.Refus)?.motif

    private fun evenement(seq: Int, categorie: String, nom: String, paquet: String?, donnees: Map<String, ValeurJson>, boot: Int = 1) =
        EvenementJournal(
            eventId = Epreuve.digestDe(seq), seq = seq.toLong(), bootId = Epreuve.demarrageDe(boot),
            elapsedMs = 1_000L * seq, utcMillis = Epreuve.HEURE_2026_11_14 + seq, categorie = categorie,
            evenement = nom, gravite = "info", source = SourceAiv.AIV, paquet = paquet, donnees = donnees
        )

    private fun acces(seq: Int, paquet: String, op: String, instant: Long, type: String = "acces", boot: Int = 1) =
        evenement(seq, "acces", "acces_appops", paquet, mapOf(
            Donnee.APPOPS to ContratAppOps.objet(AccesAppOps(paquet, 10123, op, type, "fgsvc-s", instant, null), 7L),
            Donnee.NIVEAU to t("A3")
        ), boot)

    private fun flux(seq: Int, paquet: String?, id: String, type: String, champs: Map<String, ValeurJson> = emptyMap(), boot: Int = 1): EvenementJournal {
        val f = linkedMapOf<String, ValeurJson>(
            "observation_type" to t(type), "flow_correlation_id" to t(id), "native_flow_id" to n(seq.toLong()),
            "ip_version" to n(4), "protocol" to t("TCP"), "local_ip" to t("10.111.0.2"), "local_port" to n(40000),
            "remote_ip" to t("142.250.74.110"), "port" to n(443), "uid" to n(if (paquet == null) -1 else 10123),
            "packages" to ValeurJson.Liste(if (paquet == null) emptyList() else listOf(t(paquet))),
            "attribution_status" to t(if (paquet == null) "UNRESOLVED" else "ATTRIBUTED_PACKAGE"),
            "first_observed_elapsed_ms" to n(40_000L)
        )
        f.putAll(champs)
        val nom = when (type) { "FLOW_OPEN" -> "flux_ouvert"; "FLOW_UPDATE" -> "flux_cumul"; "FLOW_CLOSED" -> "flux_ferme"; else -> "tls_nom" }
        return evenement(seq, "reseau", nom, paquet, mapOf(Donnee.FLUX to ValeurJson.Objet(f)), boot)
    }

    private val ID_A = "0123456789abcdef0123456789abcdef"
    private val ID_B = "fedcba9876543210fedcba9876543210"

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("AppOps reçu d'ADS, anomalies, flux (1.7.0)")

        // ── 1. contrat AppOps : validation stricte, refus en entier ─────────────
        val ok = valider()
        h.verifier("message valide accepté", ok is ResultatAppOps.Ok)
        (ok as? ResultatAppOps.Ok)?.releve?.let { r ->
            h.egal("deux accès lus", 2, r.acces.size)
            h.egal("durée -1 = inconnue (null)", null, r.acces[0].dureeMs)
            h.egal("durée gardée", 575L, r.acces[1].dureeMs)
            h.egal("un paquet distinct", 1, r.paquets())
        }
        h.verifier("relevé vide (n = 0) accepté : preuve que le relevé tourne", valider(n = 0) is ResultatAppOps.Ok)
        h.egal("tableau de longueur différente : refusé en entier", ContratAppOps.REFUS_LONGUEURS, motif(valider(uids = IntArray(1) { 10123 })))
        h.egal("extra absent : refusé", ContratAppOps.REFUS_ABSENT, motif(valider(durees = null)))
        h.egal("n = 0 exige quand même tous les tableaux", ContratAppOps.REFUS_ABSENT, motif(valider(n = 0, etats = null)))
        h.egal("paquet hors forme : refusé", ContratAppOps.REFUS_PAQUET, motif(valider(paquets = arrayOf("com.exemple.app", "../etc"))))
        h.egal("élément null : refusé", ContratAppOps.REFUS_PAQUET, motif(valider(paquets = arrayOf("com.exemple.app", null))))
        h.egal("uid négatif : refusé", ContratAppOps.REFUS_UID, motif(valider(uids = intArrayOf(10123, -1))))
        h.egal("opération hors forme : refusée", ContratAppOps.REFUS_OP, motif(valider(ops = arrayOf("CAMERA", "camera"))))
        h.egal("type inconnu : refusé", ContratAppOps.REFUS_TYPE, motif(valider(types = arrayOf("acces", "ignore"))))
        h.egal("état hors forme : refusé", ContratAppOps.REFUS_ETAT, motif(valider(etats = arrayOf("top-s", "TOP"))))
        h.verifier("état sans suffixe accepté (« cch »)", valider(etats = arrayOf("cch", "fgsvc-s")) is ResultatAppOps.Ok)
        h.egal("accès après l'envoi : refusé", ContratAppOps.REFUS_INSTANT, motif(valider(instants = longArrayOf(50_000L, 60_001L))))
        h.egal("accès négatif : refusé", ContratAppOps.REFUS_INSTANT, motif(valider(instants = longArrayOf(-5L, 1L))))
        h.egal("envoi dans le futur d'AIV : refusé", ContratAppOps.REFUS_ENVOI, motif(valider(envoi = 70_000L, maintenant = 61_000L)))
        h.egal("durée < -1 : refusée", ContratAppOps.REFUS_DUREE, motif(valider(durees = longArrayOf(-2L, 1L))))
        h.egal("numéro de relevé négatif : refusé", ContratAppOps.REFUS_RELEVE, motif(valider(releve = -1L)))
        h.egal("erreurs négatives : refusées", ContratAppOps.REFUS_ERREURS, motif(valider(erreurs = -1)))
        h.egal("trop d'opérations suivies : refusé", ContratAppOps.REFUS_SUIVIES,
            motif(valider(suivies = Array(ContratAppOps.OPS_SUIVIES_MAX + 1) { "OP_$it" })))
        h.verifier("grande durée et nombreuses erreurs acceptées (le contrat ne les borne pas)",
            valider(durees = longArrayOf(-1L, 30L * 24L * 3_600_000L), erreurs = 1_000_000) is ResultatAppOps.Ok)
        val trop = ContratAppOps.ACCES_MAX + 1
        h.egal("plus de 500 accès : refusé, pas tronqué", ContratAppOps.REFUS_TROP, motif(valider(n = trop)))

        // ── 2. objet `appops` du journal et passage à la porte ───────────────────
        val ev = acces(10, "com.exemple.app", "CAMERA", 9_500L)
        h.nul("événement acces_appops accepté par le codec", CodecJournal.valider(ev))
        val relu = CodecJournal.decoder(CodecJournal.encoder(ev))
        h.nonNul("acces_appops relu", relu)
        h.egal("objet appops conservé", ev.donnees[Donnee.APPOPS], relu?.donnees?.get(Donnee.APPOPS))
        h.nonNul("corps pour la porte accepté (douane)", ContratPorte.corps(ev, Epreuve.digestDe(99)))
        val casse = ValeurJson.Objet(LinkedHashMap((ev.donnees[Donnee.APPOPS] as ValeurJson.Objet).champs).apply { put("contenu", t("x")) })
        h.verifier("champ inconnu dans appops : refusé", !ContratAppOps.valide(casse))
        h.egal("lecture de l'accès depuis l'événement", 9_500L, ContratAppOps.lire(ev.paquet, ev.donnees[Donnee.APPOPS])?.accesElapsedMs)

        // ── 3. moteur : les accès AppOps ne comptent pas pour le seuil ───────────
        run {
            val store = StockageCorrelationMemoire()
            val bilan = MoteurCorrelation(store).traiter((1..10).map { acces(it, "com.exemple.app", "CAMERA", 1_000L * it) })
            h.egal("aucune alerte de seuil sur des accès AppOps", 0, bilan.alertesPubliees.size)
            h.egal("aucun compte pour les accès", 0, store.charger().compteParActeur.size)
        }

        // ── 4. règle accès sensible + réseau ─────────────────────────────────────
        val regles = ReglesAcces(setOf("CAMERA", "RECORD_AUDIO"), rapprocheMs = 3_000L, retentionMs = 183_000L)
        val ident = IdentiteActeur(10123, "a".repeat(64), 42L, 1_700_000_000_000L)
        run {
            val store = StockageCorrelationMemoire()
            val m = MoteurCorrelation(store, regles) { ident }
            // Flux ouvert à 40 000 ms ; l'accès (relevé plus tard) est à 41 500 ms : ± 3 s.
            val b = m.traiter(listOf(flux(1, "com.exemple.app", ID_A, "FLOW_OPEN"), acces(2, "com.exemple.app", "CAMERA", 41_500L)))
            h.egal("accès sensible près d'un flux : une alerte", 1, b.alertesPubliees.size)
            h.egal("raison de l'alerte", RAISON_ACCES_SENSIBLE_RESEAU, b.alertesPubliees.firstOrNull()?.raison)
            val g = store.charger().groupes.firstOrNull()
            h.egal("un groupe", 1, store.charger().groupes.size)
            h.egal("groupe : sujet = opération + destination", "CAMERA 142.250.74.110:443 TCP", g?.sujet)
            h.egal("groupe : identité de l'app", ident, g?.identite)
            h.egal("groupe : preuves = flux et accès", listOf(1L, 2L), g?.preuves)
            // Un second accès sensible proche : même groupe, occurrences +1, pas de nouvelle alerte.
            val b2 = m.traiter(listOf(flux(1, "com.exemple.app", ID_A, "FLOW_OPEN"), acces(2, "com.exemple.app", "CAMERA", 41_500L),
                acces(3, "com.exemple.app", "CAMERA", 42_000L)))
            h.egal("répétition : pas de nouvelle alerte", 0, b2.alertesPubliees.size)
            h.egal("répétition : occurrences 2", 2, store.charger().groupes.firstOrNull()?.occurrences)
        }
        run {
            val store = StockageCorrelationMemoire()
            val m = MoteurCorrelation(store, regles) { ident }
            val b = m.traiter(listOf(flux(1, "com.exemple.app", ID_A, "FLOW_OPEN"), acces(2, "com.exemple.app", "CAMERA", 44_001L)))
            h.egal("accès à plus de 3 s : aucune alerte", 0, b.alertesPubliees.size)
            val b2 = m.traiter(listOf(acces(3, "com.exemple.app", "READ_CALENDAR", 40_100L)))
            h.egal("opération non sensible : aucune alerte", 0, b2.alertesPubliees.size)
            val b3 = m.traiter(listOf(acces(4, "org.autre.app", "CAMERA", 40_100L)))
            h.egal("autre acteur : aucune alerte", 0, b3.alertesPubliees.size)
            val b4 = m.traiter(listOf(acces(5, "com.exemple.app", "CAMERA", 40_100L, type = "refus")))
            h.egal("refus (pas un accès) : aucune alerte", 0, b4.alertesPubliees.size)
            val b5 = m.traiter(listOf(acces(6, "com.exemple.app", "CAMERA", 40_100L, boot = 2)))
            h.egal("autre démarrage : aucune alerte (horloges non comparables)", 0, b5.alertesPubliees.size)
        }
        run {
            // Flux réinitialisé localement (RST du tunnel) : pas un échange réseau.
            val store = StockageCorrelationMemoire()
            val m = MoteurCorrelation(store, regles) { ident }
            val rst = flux(1, "com.exemple.app", ID_A, "FLOW_CLOSED", mapOf("result" to t("reinitialise"),
                "last_packet_elapsed_ms" to n(40_000L), "tx_bytes" to n(60), "rx_bytes" to n(0)))
            val b = m.traiter(listOf(rst, acces(2, "com.exemple.app", "CAMERA", 40_500L)))
            h.egal("flux RST local : aucune alerte", 0, b.alertesPubliees.size)
        }
        run {
            // Instants MESURÉS : un flux long ouvert à 40 s, dernier paquet à 100 s ; accès à 70 s = rien.
            val store = StockageCorrelationMemoire()
            val m = MoteurCorrelation(store, regles) { ident }
            val maj = flux(2, "com.exemple.app", ID_A, "FLOW_UPDATE", mapOf("first_outbound_elapsed_ms" to n(40_000L),
                "first_inbound_elapsed_ms" to n(40_100L), "last_packet_elapsed_ms" to n(100_000L), "tx_bytes" to n(5000), "rx_bytes" to n(9000)))
            val b = m.traiter(listOf(flux(1, "com.exemple.app", ID_A, "FLOW_OPEN"), maj, acces(3, "com.exemple.app", "CAMERA", 70_000L)))
            h.egal("flux simplement ouvert pendant l'accès : aucune alerte", 0, b.alertesPubliees.size)
            val b2 = m.traiter(listOf(acces(4, "com.exemple.app", "RECORD_AUDIO", 99_000L)))
            h.egal("accès près du dernier paquet mesuré : une alerte", 1, b2.alertesPubliees.size)
        }
        run {
            // Navigateur actif : 300 flux (ouverture + cumul) en 2 minutes, puis l'accès relevé en
            // retard, proche du PREMIER flux : la mémoire doit encore l'avoir.
            val store = StockageCorrelationMemoire()
            val m = MoteurCorrelation(store, regles) { ident }
            val evs = ArrayList<EvenementJournal>()
            for (i in 0 until 300) {
                val id = "%032x".format(i + 1)
                val t0 = 40_000L + i * 400L
                evs += flux(2 * i + 1, "org.mozilla.firefox", id, "FLOW_OPEN", mapOf("first_observed_elapsed_ms" to n(t0)))
                evs += flux(2 * i + 2, "org.mozilla.firefox", id, "FLOW_UPDATE", mapOf("first_outbound_elapsed_ms" to n(t0),
                    "first_inbound_elapsed_ms" to n(t0 + 50), "last_packet_elapsed_ms" to n(t0 + 300), "tx_bytes" to n(10), "rx_bytes" to n(20)))
            }
            evs += acces(601, "org.mozilla.firefox", "RECORD_AUDIO", 39_000L)
            val b = m.traiter(evs)
            h.egal("300 flux puis accès tardif près du premier : une alerte", 1, b.alertesPubliees.size)
        }
        run {
            // Panne d'engagement : la mémoire des règles n'avance pas, l'alerte reste à publier.
            val store = StockageCorrelationMemoire()
            val m = MoteurCorrelation(store, regles) { ident }
            store.pannesAVenir = 3
            val evs = listOf(flux(1, "com.exemple.app", ID_A, "FLOW_OPEN"), acces(2, "com.exemple.app", "CAMERA", 41_000L))
            h.egal("panne : rien d'engagé", "engagement_echoue", m.traiter(evs).arret)
            h.egal("après la panne : l'alerte est publiée une fois", 1, m.traiter(evs).alertesPubliees.size)
            h.egal("pas de doublon de groupe", 1, store.charger().groupes.size)
        }

        // ── 5. groupes sur disque ────────────────────────────────────────────────
        run {
            val g1 = GroupeAnomalie(RAISON_ACCES_SENSIBLE_RESEAU, "warn", "com.exemple.app", ident, "CAMERA mon-hote.example:443 TCP",
                3, 10, 20, 1, 2, "A3", listOf(10, 12, 20))
            val g2 = GroupeAnomalie("seuil_flux_atteint", "info", "org.autre", null, "evenements", 1, 5, 5, 0, 0, null, listOf(5))
            val g3 = g1.copy(sujet = "CAMERA 2001:db8::1:443 UDP", identite = ident.copy(signataire = null))
            val e = EtatCorrelation(30, mapOf("org.autre" to 50), 2, emptyList(), listOf(g1, g2, g3))
            h.egal("groupes : aller-retour identique", e, CodecCorrelation.depuisTexte(CodecCorrelation.versTexte(e)))
            h.egal("ancien état sans lignes g : relu tel quel", EtatCorrelation(3, mapOf("a.b" to 2), 0, emptyList()),
                CodecCorrelation.depuisTexte("p 3\ni 0\nc a.b\t2\n"))
            val illisible = e.copy(groupes = listOf(g1.copy(sujet = "tab\tinterdit")))
            h.egal("groupe hors forme : non écrit (l'état reste lisible)", 0, CodecCorrelation.depuisTexte(CodecCorrelation.versTexte(illisible))?.groupes?.size)
            h.egal("ligne g abîmée : état illisible (jamais à moitié lu)", null, CodecCorrelation.depuisTexte("p 3\ng x\n"))
        }

        // ── 6. regroupement des flux ─────────────────────────────────────────────
        run {
            val evs = listOf(
                flux(1, null, ID_A, "FLOW_OPEN"),                                   // UID inconnu à l'ouverture
                flux(2, "com.exemple.app", ID_A, "TLS_NAME", mapOf("tls_sni" to t("api.exemple.com"))),
                flux(3, "com.exemple.app", ID_A, "FLOW_UPDATE", mapOf("tls_sni" to t("api.exemple.com"), "tx_bytes" to n(100), "rx_bytes" to n(200))),
                flux(4, "com.exemple.app", ID_A, "FLOW_CLOSED", mapOf("tls_sni" to t("api.exemple.com"), "tx_bytes" to n(300), "rx_bytes" to n(900), "result" to t("ferme"))),
                flux(5, null, ID_B, "FLOW_OPEN")                                    // jamais attribué
            )
            val b = RegroupementFlux.regrouper(evs.shuffled(java.util.Random(7)))
            h.egal("deux flux (chaque flux compté une fois)", 2, b.flux)
            h.egal("un flux sans propriétaire", 1, b.sansProprietaire)
            val g = b.groupes.firstOrNull { it.paquet == "com.exemple.app" }
            h.nonNul("groupe de l'app (attribution trouvée après l'ouverture)", g)
            h.egal("destination = nom TLS et port", "api.exemple.com:443", g?.destination)
            h.egal("octets = dernier cumul, pas une somme", 300L, g?.tx)
            h.egal("octets reçus = dernier cumul", 900L, g?.rx)
            h.egal("flux fermé", 0, g?.ouverts)
            val inconnu = b.groupes.firstOrNull { it.paquet == null }
            h.nonNul("flux non identifié visible", inconnu)
            h.egal("flux non identifié : pas encore mesuré (aucun compteur)", 0, inconnu?.mesures)
            h.egal("événements réseau lus", 5, b.evenementsReseau)
            h.verifier("les objets flux de l'épreuve sont conformes", evs.all { ValidateurFlux.valide(it.donnees[Donnee.FLUX]!!) })
        }

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
