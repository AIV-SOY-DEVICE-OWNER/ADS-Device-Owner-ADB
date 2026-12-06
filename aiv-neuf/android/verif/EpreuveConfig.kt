// EpreuveConfig.kt — le lecteur de configuration : ce qu'il accepte, ce qu'il refuse.
//
// Ces épreuves sont la preuve de la règle VALEUR_ID du 07h10Z. Elles vérifient que
// `config.json` est le SEUL endroit où vivent les valeurs, et que le lecteur REFUSE :
//   * un schéma absent ou inconnu ;
//   * un hôte absent de la liste blanche du code (le fichier ne choisit pas sa destination) ;
//   * un nombre hors des bornes absolues ;
//   * une version de journal inconnue ;
//   * un trio sans AIV ;
//   * un chemin non HTTPS (une URL complète là où un chemin est attendu) ;
//   * des doublons, des listes vides, des identités douteuses.
//
// Le repli fermé est vérifié séparément : `actif=false`, aucun hôte, aucun envoi possible.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.BornesAiv
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.ErreurConfig
import com.jaivu.aiv.coeur.HotesAutorises
import com.jaivu.aiv.coeur.LecteurConfig
import com.jaivu.aiv.coeur.ResultatConfig
import com.jaivu.aiv.coeur.SchemaConfigAiv
import com.jaivu.aiv.coeur.VersionsJournal

/** Épreuves du lecteur de configuration. */
object EpreuveConfig {

    /** Hôte d'épreuve : le premier hôte autorisé par hebergement.properties (2026-11-25). */
    private val H: String = HotesAutorises.HOTES.first()

    /** Configuration de référence, valide. Les valeurs sont celles du fichier livré. */
    fun texteValide(): String = """
        {
          "schema": "${SchemaConfigAiv.SCHEMA}",
          "porte_hote": "$H",
          "porte_chemin_evenements": "/v1/events",
          "http_delai_connexion_ms": 15000,
          "http_delai_lecture_ms": 25000,
          "http_delai_appel_ms": 45000,
          "envoi_evenements_par_passe": 40,
          "envoi_periode_ms": 60000,
          "envoi_recul_ms": [5000, 15000, 60000, 300000, 900000, 3600000],
          "file_max_evenements": 20000,
          "file_max_octets": 8388608,
          "journal_octets_max": 4194304,
          "collecte_periode_ms": 60000,
          "collecte_evenements_par_passe": 60,
          "ancre_periode_ms": 600000,
          "inventaire_periode_ms": 3600000,
          "schema_journal": "journal-cellulaire/2",
          "event_version": 2,
          "vpn_mtu": 1400,
          "vpn_adresse_v4": "10.111.0.2",
          "vpn_prefixe_v4": 32,
          "vpn_session": "aiv",
          "trio": ["com.jarvis.ads", "com.jarvis.aiv", "com.jarvis.jaiview"],
          "outils_proprietaire": [
            "com.termux",
            "moe.shizuku.privileged.api",
            "in.sunilpaulmathew.ashell",
            "in.ac.tanish2k09.ashell"
          ],
          "trio_accuse_delai_ms": 30000,
          "effacement_grace_ms": 21600000,
          "correlation_seuil_alerte": 50,
          "appops_periode_ms": 60000,
          "appops_periodes_inactif": 3,
          "appops_rapproche_ms": 3000,
          "appops_ops_sensibles": ["READ_CONTACTS", "READ_SMS", "RECORD_AUDIO", "CAMERA", "FINE_LOCATION"],
          "anomalies_evenements_par_page": 12,
          "flux_groupes_par_page": 100,
          "anomalie_volume_mib": 10,
          "anomalie_fenetre_ms": 300000,
          "anomalie_echecs_seuil": 8,
          "espace_alerte_mib": 2048,
          "espace_critique_mib": 512,
          "debordement_remontee_par_passe": 2000,
          "mesure_signature_essais": 200,
          "uid_grace_ms": 3000,
          "uid_essai_ms": 500,
          "flux_suivis_max": 10000,
          "dns_memoire_max": 2048,
          "regles_version": 1,
          "systeme_periode_ms": 300000,
          "compteurs_uid_max": 64,
          "envoi_seuil_evenements": 496,
          "envoi_attente_max_ms": 900000,
          "envoi_echecs_alerte": 5,
          "import_ads_octets_max": 2000000000,
          "import_ads_lignes_min": 50000,
          "vpn_retour_arriere": 0,
          "vpn_applis_retour": ["com.termux"]
        }
    """.trimIndent()

    /** Rend la configuration, ou échoue l'épreuve. */
    private fun charger(h: Harnais, texte: String): ConfigAiv? {
        return when (val resultat = LecteurConfig.lire(texte)) {
            is ResultatConfig.Ok -> resultat.config
            is ResultatConfig.Refus -> {
                h.verifier("configuration attendue acceptée", false, resultat.resume())
                null
            }
        }
    }

    /** Vérifie qu'un texte est refusé avec le code attendu sur le champ attendu. */
    private fun refuse(h: Harnais, nom: String, texte: String, code: ErreurConfig, champ: String) {
        when (val resultat = LecteurConfig.lire(texte)) {
            is ResultatConfig.Ok -> h.verifier(nom, false, "accepté alors qu'il fallait refuser")
            is ResultatConfig.Refus -> {
                val trouve = resultat.erreurs.zip(resultat.champs)
                    .any { (erreur, champObserve) -> erreur == code && champObserve == champ }
                h.verifier(
                    nom,
                    trouve,
                    "attendu $code@$champ, observé ${resultat.resume()}"
                )
            }
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Configuration — schéma, hôtes, bornes, versions")

        // ── la configuration livrée est valide ──────────────────────────────
        val config = charger(h, texteValide())
        h.nonNul("configuration de référence acceptée", config)
        if (config != null) {
            h.verifier("configuration active", config.actif)
            h.egal("hôte", H, config.porteHote)
            h.egal("chemin", "/v1/events", config.porteCheminEvenements)
            h.egal("URL reconstruite", "https://$H/v1/events", config.urlEvenements())
            h.egal("événements par passe", 40, config.envoiParPasse)
            h.egal("recul initial", 5000L, config.reculMs(0))
            h.egal("recul plafonné", 3600000L, config.reculMs(99))
            h.egal("trio contient AIV", true, config.estTrio("com.jarvis.aiv"))
            h.egal("trio contient ADS", true, config.estTrio("com.jarvis.ads"))
            h.egal("termeux est un outil", true, config.estOutilProprietaire("com.termux"))
            h.egal("aShell Sunil protégé", true, config.estProtege("in.sunilpaulmathew.ashell"))
            h.egal("aShell Tanish protégé", true, config.estProtege("in.ac.tanish2k09.ashell"))
            h.egal("paquet inconnu non protégé", false, config.estProtege("com.exemple.tiers"))
            h.egal("schéma journal", VersionsJournal.SCHEMA_JOURNAL, config.schemaJournal)
            h.egal("version d'événement", VersionsJournal.EVENT_VERSION, config.eventVersion)
        }

        // ── refus : fichier et schéma ──────────────────────────────────────
        refuse(h, "texte vide refusé", "", ErreurConfig.TEXTE_VIDE, "config.json")
        refuse(h, "JSON cassé refusé", "{", ErreurConfig.JSON_INVALIDE, "config.json")
        refuse(
            h, "schéma absent refusé",
            texteValide().replace("\"schema\": \"${SchemaConfigAiv.SCHEMA}\",", ""),
            ErreurConfig.SCHEMA_ABSENT, "schema"
        )
        refuse(
            h, "schéma inconnu refusé",
            texteValide().replace(SchemaConfigAiv.SCHEMA, "aiv-aiv/config/2"),
            ErreurConfig.SCHEMA_INCONNU, "schema"
        )

        // ── refus : hôte ───────────────────────────────────────────────────
        refuse(
            h, "hôte hors liste blanche refusé",
            texteValide().replace("\"porte_hote\": \"$H\"", "\"porte_hote\": \"attaquant.example\""),
            ErreurConfig.HOTE_NON_AUTORISE, "porte_hote"
        )
        refuse(
            h, "hôte suffixé refusé (comparaison exacte)",
            texteValide().replace("\"porte_hote\": \"$H\"", "\"porte_hote\": \"$H.attaquant.example\""),
            ErreurConfig.HOTE_NON_AUTORISE, "porte_hote"
        )
        refuse(
            h, "URL complète dans le champ hôte refusée",
            texteValide().replace("\"porte_hote\": \"$H\"", "\"porte_hote\": \"https://$H\""),
            ErreurConfig.FORME_INVALIDE, "porte_hote"
        )
        refuse(
            h, "identifiants dans l'hôte refusés",
            texteValide().replace("\"porte_hote\": \"$H\"", "\"porte_hote\": \"u:p@$H\""),
            ErreurConfig.FORME_INVALIDE, "porte_hote"
        )
        refuse(
            h, "hôte absent refusé",
            texteValide().replace("\"porte_hote\": \"$H\",", ""),
            ErreurConfig.CHAMP_ABSENT, "porte_hote"
        )
        // L'hôte de bouclage de l'émulateur est autorisé (essais locaux documentés).
        h.verifier(
            "127.0.0.1 est autorisé (relais local)",
            HotesAutorises.autorise("127.0.0.1")
        )
        h.verifier(
            "hôte vide refusé",
            !HotesAutorises.autorise("")
        )
        h.verifier(
            "hôte en majuscules accepté (normalisé)",
            HotesAutorises.autorise(H.uppercase())
        )
        h.verifier(
            "hôte avec point final refusé",
            !HotesAutorises.autorise("$H.")
        )

        // ── refus : chemin ─────────────────────────────────────────────────
        refuse(
            h, "chemin sans barre oblique initiale refusé",
            texteValide().replace("\"/v1/events\"", "\"v1/events\""),
            ErreurConfig.FORME_INVALIDE, "porte_chemin_evenements"
        )
        refuse(
            h, "chemin contenant un schéma refusé",
            texteValide().replace("\"/v1/events\"", "\"https://x/v1/events\""),
            ErreurConfig.FORME_INVALIDE, "porte_chemin_evenements"
        )

        // ── refus : bornes ─────────────────────────────────────────────────
        refuse(
            h, "événements par passe hors bornes refusés",
            texteValide().replace("\"envoi_evenements_par_passe\": 40", "\"envoi_evenements_par_passe\": 100000"),
            ErreurConfig.NOMBRE_HORS_BORNES, "envoi_evenements_par_passe"
        )
        refuse(
            h, "période d'inventaire trop courte refusée",
            texteValide().replace("\"inventaire_periode_ms\": 3600000", "\"inventaire_periode_ms\": 1000"),
            ErreurConfig.NOMBRE_HORS_BORNES, "inventaire_periode_ms"
        )
        refuse(
            h, "seuil d'échecs hors bornes refusé (2 à 100)",
            texteValide().replace("\"anomalie_echecs_seuil\": 8", "\"anomalie_echecs_seuil\": 1"),
            ErreurConfig.NOMBRE_HORS_BORNES, "anomalie_echecs_seuil"
        )
        refuse(
            h, "seuil de volume absent refusé (aucune valeur par défaut)",
            texteValide().replace("\"anomalie_volume_mib\": 10,", ""),
            ErreurConfig.CHAMP_ABSENT, "anomalie_volume_mib"
        )
        refuse(
            h, "fenêtre d'anomalie trop courte refusée",
            texteValide().replace("\"anomalie_fenetre_ms\": 300000", "\"anomalie_fenetre_ms\": 5"),
            ErreurConfig.NOMBRE_HORS_BORNES, "anomalie_fenetre_ms"
        )
        refuse(
            h, "période d'envoi trop courte refusée",
            texteValide().replace("\"envoi_periode_ms\": 60000", "\"envoi_periode_ms\": 1"),
            ErreurConfig.NOMBRE_HORS_BORNES, "envoi_periode_ms"
        )
        refuse(
            h, "file d'événements hors bornes refusée",
            texteValide().replace("\"file_max_evenements\": 20000", "\"file_max_evenements\": 99999999"),
            ErreurConfig.NOMBRE_HORS_BORNES, "file_max_evenements"
        )
        refuse(
            h, "MTU hors bornes refusé",
            texteValide().replace("\"vpn_mtu\": 1400", "\"vpn_mtu\": 9000"),
            ErreurConfig.NOMBRE_HORS_BORNES, "vpn_mtu"
        )
        refuse(
            h, "délai total inférieur aux délais partiels refusé",
            texteValide().replace("\"http_delai_appel_ms\": 45000", "\"http_delai_appel_ms\": 5000"),
            ErreurConfig.NOMBRE_HORS_BORNES, "http_delai_appel_ms"
        )

        // ── refus : recul ──────────────────────────────────────────────────
        refuse(
            h, "recul décroissant refusé",
            texteValide().replace(
                "[5000, 15000, 60000, 300000, 900000, 3600000]",
                "[5000, 15000, 6000]"
            ),
            ErreurConfig.NOMBRE_HORS_BORNES, "envoi_recul_ms"
        )
        refuse(
            h, "recul vide refusé",
            texteValide().replace(
                "[5000, 15000, 60000, 300000, 900000, 3600000]",
                "[]"
            ),
            ErreurConfig.LISTE_VIDE, "envoi_recul_ms"
        )

        // ── refus : versions ───────────────────────────────────────────────
        refuse(
            h, "version de journal inconnue refusée",
            texteValide().replace("\"journal-cellulaire/2\"", "\"journal-cellulaire/3\""),
            ErreurConfig.VERSION_INCONNUE, "schema_journal"
        )
        refuse(
            h, "event_version inconnue refusée",
            texteValide().replace("\"event_version\": 2", "\"event_version\": 3"),
            ErreurConfig.VERSION_INCONNUE, "event_version"
        )

        // ── refus : trio et listes ─────────────────────────────────────────
        refuse(
            h, "trio sans AIV refusé",
            texteValide().replace("\"com.jarvis.ads\", \"com.jarvis.aiv\", ", "\"com.jarvis.ads\", "),
            ErreurConfig.TRIO_SANS_AIV, "trio"
        )
        refuse(
            h, "trio avec doublon refusé",
            texteValide().replace(
                "\"com.jarvis.aiv\", \"com.jarvis.jaiview\"",
                "\"com.jarvis.aiv\", \"com.jarvis.aiv\""
            ),
            ErreurConfig.LISTE_DOUBLON, "trio"
        )
        refuse(
            h, "identité douteuse dans les outils refusée",
            texteValide().replace("\"com.termux\",", "\"erick@exemple.fr\","),
            ErreurConfig.LISTE_IDENTITE_DOUTEUSE, "outils_proprietaire"
        )

        // ── refus : réseau du tunnel ───────────────────────────────────────
        refuse(
            h, "adresse hors 10/8 refusée",
            texteValide().replace("\"10.111.0.2\"", "\"192.168.1.2\""),
            ErreurConfig.RESEAU_INCOHERENT, "vpn_adresse_v4"
        )
        refuse(
            h, "adresse IPv4 mal formée refusée",
            texteValide().replace("\"10.111.0.2\"", "\"10.111.0.999\""),
            ErreurConfig.FORME_INVALIDE, "vpn_adresse_v4"
        )

        // ── 1.7.2 : délai de relance du premier plan (clé facultative, bornée) ──
        run {
            val avec = charger(h, texteValide().replace("\"schema\":", "\"premier_plan_relance_ms\": 120000,\n          \"schema\":"))
            h.egal("premier_plan_relance_ms lu", 120_000L, avec?.premierPlanRelanceMs)
            h.egal("premier_plan_relance_ms absent = 60 s", 60_000L, config?.premierPlanRelanceMs)
            refuse(
                h, "premier_plan_relance_ms trop court refusé",
                texteValide().replace("\"schema\":", "\"premier_plan_relance_ms\": 5,\n          \"schema\":"),
                ErreurConfig.NOMBRE_HORS_BORNES, "premier_plan_relance_ms"
            )
        }

        // ── le fichier livré dans les assets est valide et cohérent ───────
        // On lit le vrai fichier (chemin relatif à la racine du projet d'épreuve).
        val livre = lireFichier("app/src/main/assets/config.json")?.let { com.jaivu.aiv.coeur.SerieAiv.remplacer(it) }
        if (livre == null) {
            h.ignorer(
                "le fichier livré est valide",
                "assets/config.json introuvable depuis le dossier d'épreuve"
            )
        } else {
            when (val resultat = LecteurConfig.lire(livre)) {
                is ResultatConfig.Ok -> {
                    h.verifier("fichier livré accepté", true)
                    h.egal("relance du premier plan lue du fichier livré (1.7.2)", 60_000L, resultat.config.premierPlanRelanceMs)
                    h.egal(
                        "bornes du fichier livré dans les limites absolues",
                        true,
                        resultat.config.fileMaxEvenements <= BornesAiv.FILE_EVENEMENTS_MAX &&
                            resultat.config.fileMaxOctets <= BornesAiv.FILE_OCTETS_MAX
                    )
                    h.verifier(
                        "fichier livré : aucun hôte non autorisé",
                        HotesAutorises.autorise(resultat.config.porteHote)
                    )
                }
                is ResultatConfig.Refus -> h.verifier(
                    "fichier livré accepté",
                    false,
                    resultat.resume()
                )
            }
        }

        // ── repli fermé ────────────────────────────────────────────────────
        val repli = ConfigAiv.repliFerme()
        h.verifier("repli : inactif", !repli.actif)
        h.verifier("repli : aucun envoi autorisé", !repli.envoiAutorise())
        h.nul("repli : aucune URL", repli.urlEvenements())
        h.verifier("repli : hôte vide", repli.porteHote.isEmpty())
        h.verifier(
            "repli : bornes aux minimums",
            repli.fileMaxEvenements == BornesAiv.FILE_EVENEMENTS_MIN &&
                repli.envoiParPasse == BornesAiv.ENVOI_PAR_PASSE_MIN.toInt()
        )

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }

    /** Lit un fichier relatif au dossier courant, ou null. */
    private fun lireFichier(chemin: String): String? = try {
        val fichier = java.io.File(chemin)
        if (!fichier.isFile) null else fichier.readText()
    } catch (_: Exception) {
        null
    }
}