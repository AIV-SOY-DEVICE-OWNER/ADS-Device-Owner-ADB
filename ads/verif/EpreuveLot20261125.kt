// Épreuve Kotlin pure du lot de correctifs ADS du 25 nov. 2026 (aucune dépendance Android).
// Compilation (léger, sans Gradle) avec les sources de :core :
//   kotlinc $(find core/src/main/kotlin -name '*.kt') verif/EpreuveLot20261125.kt -d <sortie>.jar
//   java -cp <sortie>.jar:<kotlin-stdlib> EpreuveLot20261125Kt [config.json…]
// Code de sortie : 0 = tout réussi, 1 = au moins un échec.
import com.jaivu.ads.core.FamilleCanal
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.RetentionPolicy
import com.jaivu.ads.core.crypto.ConfigReader
import com.jaivu.ads.core.crypto.ConfigResult
import java.io.File

private var ok = 0
private var ko = 0

private fun epreuve(nom: String, bloc: () -> Boolean) {
    val r = try { bloc() } catch (e: Exception) { println("  FAIL $nom : ${e.javaClass.simpleName}: ${e.message}"); ko++; return }
    if (r) { println("  ok   $nom"); ok++ } else { println("  FAIL $nom"); ko++ }
}

fun main(args: Array<String>) {
    println("[rétention : AND NEVER ERASED]")
    val capOn = 150_000L; val capOff = 200_000L; val safety = 500_000L
    epreuve("en ligne au-delà de retention_cap_online : niveau alerte") {
        val d = RetentionPolicy.decide(150_001, true, capOn, capOff, safety)
        d.overThreshold && d.threshold == capOn && !d.overSafety && d.niveau == RetentionPolicy.NIVEAU_ALERTE
    }
    epreuve("hors ligne au seuil retention_cap_offline : niveau alerte") {
        val d = RetentionPolicy.decide(200_000, false, capOn, capOff, safety)
        d.overThreshold && d.threshold == capOff
    }
    epreuve("sous le seuil : rien à signaler") {
        RetentionPolicy.decide(149_999, true, capOn, capOff, safety).niveau == null
    }
    epreuve("au plafond retention_safety_max_rows : niveau critique") {
        RetentionPolicy.decide(safety, false, capOn, capOff, safety).niveau == RetentionPolicy.NIVEAU_CRITIQUE
    }
    epreuve("la décision ne porte AUCUN nombre de lignes à effacer (pas de champ purge)") {
        RetentionPolicy.Decision::class.java.declaredFields.none { it.name.contains("purge", true) || it.name.contains("efface", true) }
    }
    epreuve("plafond atteint et dépassé : aucune ligne effacée, octet pour octet") {
        // Journal simulé : chaque insertion passe par la politique ; seule la porte du reçu
        // (mayEraseAfterReceipt) pourrait retirer une ligne, et aucun reçu n'est donné ici.
        val journal = ArrayList<ByteArray>()
        val attendu = java.security.MessageDigest.getInstance("SHA-256")
        var critique = false
        for (n in 1..40) {
            val ligne = "ligne-$n-${"x".repeat(n)}".toByteArray()
            journal.add(ligne); attendu.update(ligne)
            val d = RetentionPolicy.decide(journal.size.toLong(), n % 2 == 0, 5, 8, 10)
            if (d.overSafety) critique = true
            if (RetentionPolicy.mayEraseAfterReceipt(false, true)) journal.removeAt(0)
        }
        val obtenu = java.security.MessageDigest.getInstance("SHA-256")
        journal.forEach { obtenu.update(it) }
        critique && journal.size == 40 && attendu.digest().contentEquals(obtenu.digest())
    }
    epreuve("sortie d'une ligne : reçu vérifié ET retention_effacer_apres_recu=true seulement") {
        !RetentionPolicy.mayEraseAfterReceipt(true, false) && !RetentionPolicy.mayEraseAfterReceipt(true, null) &&
            !RetentionPolicy.mayEraseAfterReceipt(false, true) && RetentionPolicy.mayEraseAfterReceipt(true, true)
    }
    epreuve("sans configuration : aucune borne") {
        RetentionPolicy.NO_CONFIG.niveau == null && RetentionPolicy.NO_CONFIG.threshold == 0L
    }
    epreuve("store_pressure est un kind connu (sinon record() le rejetterait)") {
        Kinds.isValid(Kinds.STORE_PRESSURE)
    }

    println("[canal de la famille : expéditeur réel]")
    val admis = setOf("com.jarvis.aiv", "com.jarvis.jaiview", "com.jarvis.nav.jaiview")
    epreuve("AIV avec identité partagée, SDK 35 : admis") {
        FamilleCanal.refusExpediteur(35, "com.jarvis.aiv", admis, "com.jarvis.ads") == null
    }
    epreuve("ancien bug : l'expéditeur vu = ADS lui-même → refusé (soi_meme)") {
        FamilleCanal.refusExpediteur(35, "com.jarvis.ads", admis + "com.jarvis.ads", "com.jarvis.ads") ==
            FamilleCanal.REFUS_SOI_MEME
    }
    epreuve("identité non partagée (getSentFromPackage null) → expediteur_inconnu") {
        FamilleCanal.refusExpediteur(35, null, admis, "com.jarvis.ads") == FamilleCanal.REFUS_EXPEDITEUR_INCONNU
    }
    epreuve("paquet hors config → hors_famille") {
        FamilleCanal.refusExpediteur(35, "com.exemple.tiers", admis, "com.jarvis.ads") == FamilleCanal.REFUS_HORS_FAMILLE
    }
    epreuve("Android 13 (pas d'expéditeur réel) → refusé") {
        FamilleCanal.refusExpediteur(33, "com.jarvis.aiv", admis, "com.jarvis.ads") == FamilleCanal.REFUS_SDK_SANS_IDENTITE
    }
    epreuve("sans configuration → sans_config (aucun nom deviné)") {
        FamilleCanal.refusExpediteur(35, "com.jarvis.aiv", null, "com.jarvis.ads") == FamilleCanal.REFUS_SANS_CONFIG
    }
    epreuve("trio_alive_refused et famille_refus sont des kinds connus") {
        Kinds.isValid(Kinds.TRIO_ALIVE_REFUSED) && Kinds.isValid(Kinds.FAMILLE_REFUS)
    }

    println("[refus renvoyés par AIV : données strictes]")
    val actions = setOf("com.jaivu.ads.action.JOURNAL_UIDS", "com.jaivu.ads.action.APPOPS", "inconnue")
    epreuve("refus valide accepté") {
        FamilleCanal.validerRefus("com.jaivu.ads.action.APPOPS", "appops_releve_deja_recu", 3, null, actions) != null
    }
    epreuve("motif avec point (ancien expediteur_<paquet>) refusé") {
        FamilleCanal.validerRefus("com.jaivu.ads.action.APPOPS", "expediteur_com.x.y", 1, null, actions) == null
    }
    epreuve("motif expediteur + paquet séparé accepté") {
        FamilleCanal.validerRefus("inconnue", "expediteur", 1, "com.x.y", actions)?.paquet == "com.x.y"
    }
    epreuve("action inconnue d'ADS refusée") {
        FamilleCanal.validerRefus("com.autre.ACTION", "uids_invalides", 1, null, actions) == null
    }
    epreuve("compteur 0 ou négatif refusé") {
        FamilleCanal.validerRefus("inconnue", "uids_invalides", 0, null, actions) == null
    }
    epreuve("paquet en cause mal formé refusé") {
        FamilleCanal.validerRefus("inconnue", "expediteur", 1, "jean@exemple.com", actions) == null
    }
    epreuve("démarrage : même BOOT_COUNT exigé") {
        FamilleCanal.demarrageValide(12, 12) && !FamilleCanal.demarrageValide(12, 13) &&
            !FamilleCanal.demarrageValide(-1, -1)
    }
    epreuve("trace au changement : 1, 2, 4, 8… puis rien entre") {
        FamilleCanal.aTracer(0, 1) && FamilleCanal.aTracer(1, 2) && !FamilleCanal.aTracer(2, 3) &&
            FamilleCanal.aTracer(3, 4) && !FamilleCanal.aTracer(4, 7) && FamilleCanal.aTracer(7, 8) &&
            FamilleCanal.aTracer(1, 100) && !FamilleCanal.aTracer(5, 5)
    }

    println("[configurations réelles lues par le vrai ConfigReader]")
    for (chemin in args) {
        epreuve("config acceptée : $chemin") {
            val r = ConfigReader.read(File(chemin).readText())
            if (r is ConfigResult.Failed) println("       refus : ${r.summary()}")
            r is ConfigResult.Ok && r.config.retentionSafetyMaxRows > r.config.retentionCapOffline &&
                r.config.surveilles.isNotEmpty() && !r.config.retentionEffacerApresRecu &&
                r.config.aliveTimeoutSeconds * 1000L > 2 * 60_000L
        }
    }
    val base = args.firstOrNull()?.let { File(it).readText() }
    if (base != null) {
        epreuve("config sans retention_safety_max_rows refusée (aucune valeur inventée)") {
            ConfigReader.read(base.replace(Regex("\"retention_safety_max_rows\"\\s*:\\s*\\d+,"), "")) is ConfigResult.Failed
        }
        epreuve("config sans retention_effacer_apres_recu refusée (jamais deviné)") {
            ConfigReader.read(base.replace(Regex("\"retention_effacer_apres_recu\"\\s*:\\s*false,"), "")) is ConfigResult.Failed
        }
        epreuve("plafond de sécurité ≤ seuil hors ligne refusé") {
            ConfigReader.read(base.replace(Regex("\"retention_safety_max_rows\"\\s*:\\s*\\d+"), "\"retention_safety_max_rows\": 1000")) is ConfigResult.Failed
        }
    }

    println()
    println("Résultat : $ok réussies, $ko échouées")
    if (ko > 0) kotlin.system.exitProcess(1)
}
