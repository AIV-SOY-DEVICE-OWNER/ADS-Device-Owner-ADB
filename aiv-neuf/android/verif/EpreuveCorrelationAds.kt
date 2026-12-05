// EpreuveCorrelationAds.kt — les données d'ADS dans AIV (3 déc. 2026, contrat n° 11585) : coeur/CorrelationAds.kt.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.ContratAds
import com.jaivu.aiv.coeur.CorrelationAds
import com.jaivu.aiv.coeur.LigneAds
import com.jaivu.aiv.coeur.OrdreJournal

object EpreuveCorrelationAds {
    private const val B = "k0123456789abcdef0123456789abcdef"
    private fun net(seq: Long, ms: Long, p: String = "com.x") = LigneAds(seq, "network_log", "connect", B, ms, 1_000_000 + ms, p, "{}")

    fun main(args: Array<String>) {
        val h = Harnais("ADS dans AIV : contrat, horloge, moteur")
        // Contrat
        h.verifier("ligne bonne", ContratAds.valider("logcat", "ligne", B, 10, 20, "{}") != null)
        h.verifier("source inconnue refusée", ContratAds.valider("autre", "k", B, 10, 20, "") == null)
        h.verifier("boot mal formé refusé", ContratAds.valider("ads", "k", "zzz", 10, 20, "") == null)
        h.egal("boot vide : elapsed inconnu (-1)", -1L, ContratAds.valider("ads", "k", "", 10, 20, "")?.elapsedMs)
        h.egal("elapsed -1 : boot oublié", "", ContratAds.valider("logcat", "ligne", B, -1, 20, "")?.bootFamille)
        h.verifier("elapsed < -1 refusé", ContratAds.valider("ads", "k", B, -2, 20, "") == null)
        h.egal("données trop longues coupées", ContratAds.DONNEES_MAX, ContratAds.valider("ads", "k", B, 10, 20, "x".repeat(ContratAds.DONNEES_MAX + 50))?.donnees?.length)
        h.egal("empreinte d'app : pas de nom", "", ContratAds.paquetDe("network_log", "{\"pkg_digest\":\"ab12\",\"host_digest\":\"cd\"}"))
        h.egal("nom d'app en clair", "com.x.y", ContratAds.paquetDe("network_log", "{\"package\":\"com.x.y\"}"))
        h.egal("logcat ANR", "com.z", ContratAds.paquetDe("logcat", "{\"texte\":\"E ActivityManager: ANR in com.z (com.z/.Main)\"}"))
        h.egal("logcat plantage", "com.z", ContratAds.paquetDe("logcat", "{\"texte\":\"E AndroidRuntime: Process: com.z, PID: 123\"}"))
        h.egal("logcat ordinaire : pas de nom", "", ContratAds.paquetDe("logcat", "{\"texte\":\"I com.z: bonjour\"}"))
        h.verifier("nom de fichier permis", ContratAds.nomFichierPermis("logcat-20261203T101500Z.txt.gz"))
        h.verifier("nom de fichier refusé", !ContratAds.nomFichierPermis("../x.txt.gz"))
        // Horloge commune
        h.egal("même démarrage : début + monotone", 5_000L + 42L, OrdreJournal.cle(B, 42, 999, { if (it == B) 5_000L else null }))
        h.egal("autre démarrage : heure murale", 999L, OrdreJournal.cle("c" + "0".repeat(32), 42, 999, { if (it == B) 5_000L else null }))
        // Moteur
        val m = CorrelationAds(fenetreMs = 10_000, horizonMs = 3_600_000)
        h.egal("démarrage jamais vu par AIV : non vérifiable", CorrelationAds.Verdict.Juge(null, false), m.examiner(net(1, 50_000)))
        m.observerAiv(B, "com.y", 100_000)
        m.avancer(B, 200_000)
        h.egal("AIV voyait le réseau, pas cette app : trafic hors AIV",
            CorrelationAds.Verdict.Juge(CorrelationAds.Constat(CorrelationAds.TRAFIC_HORS_AIV, "com.x", 2, 1_105_000), true), m.examiner(net(2, 105_000)))
        h.egal("AIV voit aussi l'app : rien", CorrelationAds.Verdict.Juge(null, true), m.examiner(net(3, 104_000, "com.y")))
        h.egal("AIV ne voyait aucun réseau à ce moment : non vérifiable", CorrelationAds.Verdict.Juge(null, false), m.examiner(net(4, 150_000)))
        h.egal("plus récent que ce qu'AIV a vu : attendre", CorrelationAds.Verdict.Attendre, m.examiner(net(5, 195_000)))
        val crash = LigneAds(6, "logcat", "ligne", B, 101_000, 1, "com.y", "{\"texte\":\"Process: com.y, PID: 9\"}")
        h.verifier("plantage d'une app vue sur le réseau : constat", (m.examiner(crash) as CorrelationAds.Verdict.Juge).constat?.regle == CorrelationAds.ARRET_APP)
        h.egal("logcat ordinaire : rien", CorrelationAds.Verdict.Juge(null, false), m.examiner(crash.copy(seq = 7, paquet = "")))
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
