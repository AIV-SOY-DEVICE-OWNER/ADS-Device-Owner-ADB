package com.jarvis.jaiview.porte

import com.jaivu.porte.Horloge
import com.jaivu.porte.Journaliste
import com.jaivu.porte.Json
import com.jaivu.porte.Stockage

/**
 * La file locale des ACTES (avant/après), en ajout seul, dans un fichier du Stockage.
 * Une ligne = un objet JSON canonique : phase, id de l'acte, mots remis par la porte, et l'instant
 * de l'appareil (boot_id + elapsedRealtime ; l'heure UTC n'est qu'indicative).
 * La remise à AIV (signature au nom d'AIV) viendra plus tard : rien ne sort d'ici.
 * Si l'écriture AVANT échoue, la porte refuse l'envoi (acte_avant_echoue) : c'est voulu.
 */
class JournalisteFichier(private val stockage: Stockage, private val nom: String, private val horloge: Horloge) : Journaliste {
    init { require(Stockage.nomValide(nom)) { "nom de la file des actes invalide" } }

    private fun ligne(champs: LinkedHashMap<String, Any?>) {
        val i = horloge.maintenant()
        champs["boot"] = i.bootId; champs["ms"] = i.elapsedMs; champs["utc"] = i.utcS
        stockage.ajouter(nom, Json.versUtf8(Json.canonique(champs) + "\n"))
    }

    @Synchronized override fun avant(id: String, acteur: String, action: String, cible: String) =
        ligne(linkedMapOf("phase" to "avant", "id" to id, "acteur" to acteur, "action" to action, "cible" to cible))

    @Synchronized override fun apres(id: String, resultat: String, detail: String) =
        ligne(linkedMapOf("phase" to "apres", "id" to id, "resultat" to resultat, "detail" to detail))
}
