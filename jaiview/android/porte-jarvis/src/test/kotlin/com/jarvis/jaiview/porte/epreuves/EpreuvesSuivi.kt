package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File

/** 0.17.2 : entrées de suivi des membres externes. Vecteur COMMUN avec le pont Python (lire_entree_suivi). */
@Suppress("UNCHECKED_CAST")
class EpreuvesSuivi(private val ici: File, private val asset: File) {
    fun tout() {
        Banc.groupe("Suivi des externes")
        val r = SuiviExterne.lireReglages(asset.readBytes())
        val v = Json.lire(Json.utf8(File(ici, "donnees-epreuves/vecteur-suivi.json").readBytes()), true, 8) as Map<String, Any?>
        for ((i, c) in (v["cas"] as List<Map<String, Any?>>).withIndex()) Banc.cas("cas $i : texte identique à Python, relu") {
            val e = SuiviExterne.Entree(c["pour"] as String, c["projet"] as String, c["n"] as Long, c["auteur"] as String, c["utc"] as Long)
            egal(c["texte"], SuiviExterne.texte(r, e)); egal(e, SuiviExterne.lire(r, c["texte"] as String))
        }
        Banc.cas("pas des entrées (forme, marqueur, non canonique, ligne en trop)") {
            for (t in v["pas_des_entrees"] as List<String>) egal(null, SuiviExterne.lire(r, t), t)
        }
        Banc.cas("concernés : membres suivis du projet seulement ; jamais le suivi lui-même ni un projet exclu") {
            egal(listOf("claude-termux", "claude-ai"), SuiviExterne.concernes(r, "AIV", listOf("claude-ai", "jarvis", "claude-termux")))
            egal(listOf("claude-ai"), SuiviExterne.concernes(r, "AIV", listOf("claude-ai")))
            egal(emptyList<String>(), SuiviExterne.concernes(r, "AIV", listOf("jarvis")))
            egal(emptyList<String>(), SuiviExterne.concernes(r, r.titreProjet, listOf("claude-termux")))
            for (x in r.titresExclus) egal(emptyList<String>(), SuiviExterne.concernes(r, x, listOf("claude-termux")))
        }
        Banc.cas("Z1 : le suivi part pour un message écrit et pour une étape COCHÉE, jamais pour un décochage ni une autre action") {
            egal(true, SuiviExterne.declenche("ecrire", false))
            egal(true, SuiviExterne.declenche("cocher", true))
            egal(false, SuiviExterne.declenche("cocher", false))
            for (a in listOf("creer", "etape", "lire", "fichier", "fermer", "")) egal(false, SuiviExterne.declenche(a, true), a)
        }
        Banc.cas("réglages stricts : champ en trop refusé") {
            val m = (Json.lire(Json.utf8(asset.readBytes()), true, 8) as Map<String, Any?>).toMutableMap(); m["en_trop"] = 1L
            leve<SuiviExterne.Erreur> { SuiviExterne.lireReglages(Json.canoniqueOctets(m)) }
        }
        Banc.cas("réveil par ADS : notifier_membres facultatif, nom invalide refusé, mêmes exclusions") {
            egal(listOf("claude-termux", "claude-terminal", "claude-ai", "claude-backend", "claude-frontend"), r.notifierMembres)
            egal(true, SuiviExterne.notifie(r, "Conversation Jarvis", listOf("erick", "claude-terminal")))
            egal(true, SuiviExterne.notifie(r, "AIV", listOf("claude-termux")))
            egal(false, SuiviExterne.notifie(r, "AIV", listOf("jarvis")))
            egal(false, SuiviExterne.notifie(r, r.titreProjet, listOf("claude-termux")))
            for (x in r.titresExclus) egal(false, SuiviExterne.notifie(r, x, listOf("claude-terminal")))
            val m = (Json.lire(Json.utf8(asset.readBytes()), true, 8) as Map<String, Any?>).toMutableMap()
            m.remove("notifier_membres")
            val sans = SuiviExterne.lireReglages(Json.canoniqueOctets(m))
            egal(emptyList<String>(), sans.notifierMembres); egal(false, SuiviExterne.notifie(sans, "AIV", listOf("claude-termux")))
            m["notifier_membres"] = listOf("pas un nom !")
            leve<SuiviExterne.Erreur> { SuiviExterne.lireReglages(Json.canoniqueOctets(m)) }
        }
    }
}
