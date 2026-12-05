// Verif.kt — le point d'entrée unique des épreuves du noyau pur.
//
// Lancement :  java -cp <jar> com.jaivu.aiv.verif.Verif
// (voir verif/lancer-verif.sh, qui compile le noyau + ces fichiers avec `kotlinc`.)
//
// POURQUOI CE FICHIER N'IMPORTE RIEN D'ANDROID
// Parce que la compilation doit réussir hors d'un téléphone. `lancer-verif.sh` REFUSE de
// compiler si un fichier du noyau importe `android.*` : c'est le garde-fou qui empêche le
// noyau de perdre sa propriété (être vérifiable ailleurs que sur l'appareil).
//
// POURQUOI CHAQUE GROUPE EST APPELÉ DANS UN `try`
// Parce qu'un premier échec ne doit JAMAIS cacher les suivants. Chaque groupe lève
// [EchecEpreuve] à son premier bilan en échec ; on l'attrape, on le compte, on continue.
// Le code de sortie final est calculé par [BilanGlobal] : 0 seulement si aucun échec ET au
// moins une vérification exécutée.
//
// CE QUE CES ÉPREUVES NE PROUVENT PAS
// Rien du comportement Android : Keystore, VpnService, service de premier plan, broadcasts,
// écriture disque. Ces éléments exigent un appareil ou un émulateur, et le document
// `CHECKLIST-AIV.md` le dit ligne par ligne plutôt que de le laisser croire.
package com.jaivu.aiv.verif

/** Point d'entrée des épreuves. */
object Verif {

    @JvmStatic
    fun main(args: Array<String>) {
        println("=== AIV — épreuves du noyau pur (aucun Android, aucun JUnit) ===")
        println()

        val groupes: List<Pair<String, () -> Unit>> = listOf(
            "JSON" to { EpreuveJson.main(emptyArray()) },
            "Horloge" to { EpreuveHorloge.main(emptyArray()) },
            "Codec" to { EpreuveCodec.main(emptyArray()) },
            "Vie privée" to { EpreuveViePrivee.main(emptyArray()) },
            "Configuration" to { EpreuveConfig.main(emptyArray()) },
            "Porte" to { EpreuvePorte.main(emptyArray()) },
            "Ancre" to { EpreuveAncre.main(emptyArray()) },
            "File" to { EpreuveFile.main(emptyArray()) },
            "Digest" to { EpreuveIdCrypto.main(emptyArray()) },
            "Fabrique" to { EpreuveFabrique.main(emptyArray()) },
            "Trio" to { EpreuveTrio.main(emptyArray()) },
            "Corrélation" to { EpreuveMoteur.main(emptyArray()) },
            "Pastille" to { EpreuveTampon.main(emptyArray()) },
            "Exodus" to { EpreuveMiseAJourExodus.main(emptyArray()) },
            "Niveaux A1–A5" to { EpreuveNiveaux.main(emptyArray()) },
            "Canal famille ADS → AIV" to { EpreuveFamille.main(emptyArray()) },
            "Trou de capture" to { EpreuveTrou.main(emptyArray()) },
            "Numéro de segment (PA09)" to { EpreuveNumeroSegment.main(emptyArray()) },
            "Interrupteurs" to { EpreuveInterrupteurs.main(emptyArray()) },
            "Position pastille" to { EpreuvePositionPastille.main(emptyArray()) },
            "Flux réseau" to { EpreuveFlux.main(emptyArray()) },
            "QUIC" to { EpreuveQuic.main(emptyArray()) },
            "Traqueurs" to { EpreuveTraqueurs.main(emptyArray()) },
            "Grâce d'effacement" to { EpreuveGrace.main(emptyArray()) },
            "Corrélation sur disque" to { EpreuveCorrelationTexte.main(emptyArray()) },
            "Chaîne du journal" to { EpreuveChaine.main(emptyArray()) },
            "AppOps, anomalies, flux (1.7.0)" to { EpreuveAppOps.main(emptyArray()) },
            "Anomalies réseau : volume et échecs (1.7.1)" to { EpreuveAnomaliesReseau.main(emptyArray()) },
            "Faits d'anomalie (PA03)" to { EpreuveFaitsAnomalie.main(emptyArray()) },
            "Débordement SQLite et espace (25 nov.)" to { EpreuveDebordement.main(emptyArray()) },
            "Format contenu/1 (lot 2 du moteur)" to { EpreuveContenuV1.main(emptyArray()) },
            "Identifiants et clés des 24 mots (lot 3 du moteur)" to { EpreuveIdentV1.main(emptyArray()) },
            "Données d'ADS dans AIV (3 déc.)" to { EpreuveCorrelationAds.main(emptyArray()) },
            "Moteur de décisions R1–R7 et pedigree (AV12–AV15)" to { EpreuveDecisions.main(emptyArray()) }
        )

        for ((nom, groupe) in groupes) {
            try {
                groupe()
            } catch (echec: EchecEpreuve) {
                // Déjà imprimé et enregistré par le harnais : on continue avec le suivant.
                println("  (groupe « $nom » en échec, on passe au suivant)")
            } catch (erreur: Throwable) {
                // Une exception inattendue (bug de l'épreuve elle-même) est un échec aussi,
                // et elle est plus grave : on la nomme sans recopier de contenu.
                val detail = "${erreur::class.simpleName}: ${erreur.message}"
                println()
                println("  KO  groupe « $nom » : exception inattendue — $detail")
                BilanGlobal.enregistrerEchec(EchecEpreuve(nom, listOf(detail)))
            }
        }

        println()
        println("=== bilan global ===")
        println("  groupes exécutés   : ${BilanGlobal.groupes()}")
        println("  vérifications OK   : ${BilanGlobal.reussites()}")
        println("  épreuves ignorées  : ${BilanGlobal.ignoreesTotal()}")
        println("  groupes en échec   : ${BilanGlobal.echecs().size}")
        for (echec in BilanGlobal.echecs()) {
            println("    - ${echec.groupe} (${echec.details.size} écart(s))")
        }
        val code = BilanGlobal.code()
        println()
        if (code == 0) {
            println("=== ÉPREUVES TERMINÉES : tout est vert ===")
        } else {
            println("=== ÉPREUVES EN ÉCHEC : voir les lignes KO ci-dessus ===")
        }
        if (code != 0) kotlin.system.exitProcess(code)
    }
}