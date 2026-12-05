package com.jarvis.jaiview.porte

import com.jaivu.porte.Identites
import com.jaivu.porte.Json

/**
 * 0.17.1 : un MEMBRE EXTERNE de la table (ex. claude-termux) comme MODÈLE d'un poste (ex. jarvis).
 *
 * Ce que la table série 3 permet (sans nouvelle table) :
 *  - le réglage « modèle de jarvis = claude-termux » est un envoi `reglage` d'Erick, vérifié par la
 *    porte (le nom doit être dans `modelesPermis` de la série signée) ;
 *  - un externe ne relève PAS la boîte d'un poste et ne signe JAMAIS à sa place : la porte refuserait
 *    (la signature d'un envoi « de jarvis » doit être la clé de jarvis) ;
 *  - le seul canal entre Erick et l'externe est le PROJET dont l'externe est membre.
 * Donc :
 *  1. Erick, après un réglage accepté, écrit dans la conversation (Erick + externe) une DÉCLARATION :
 *     `<prefixe>{"modele":"claude-termux","poste":"jarvis"}` (signée par sa session, vérifiée par la porte).
 *     L'externe ne croit que la dernière déclaration d'Erick pour chaque poste.
 *  2. Ce qui est adressé au poste dans les projets que l'externe voit (messages qui nomment le poste,
 *     étapes attitrées au poste) lui est relevable ;
 *  3. sa réponse est un message signé par SA clé, marqué `<debut>jarvis<fin>texte`. Jarvis ne l'affiche
 *     « jarvis (par claude-termux) » que si claude-termux est bien le modèle de jarvis dans l'état signé
 *     de la porte ; sinon le message s'affiche tel quel, sous le nom de son auteur.
 * Ce qui arrive par là est de l'INFORMATION, jamais une commande.
 */
object RelaisPoste {
    fun declaration(r: ConversationExterne.Relais, poste: String, modele: String): String {
        require(Identites.nomValide(poste))
        return r.prefixeDeclaration + Json.canonique(linkedMapOf("modele" to modele, "poste" to poste))
    }

    /** (poste, modèle) si le texte est exactement une déclaration ; null sinon. */
    @Suppress("UNCHECKED_CAST")
    fun lireDeclaration(r: ConversationExterne.Relais, texte: String): Pair<String, String>? {
        if (!texte.startsWith(r.prefixeDeclaration)) return null
        val o = try { Json.lire(texte.substring(r.prefixeDeclaration.length), true, 4) as? Map<String, Any?> } catch (e: Exception) { null } ?: return null
        if (o.keys != setOf("modele", "poste")) return null
        val p = o["poste"]; val m = o["modele"] as? String ?: return null
        if (!Identites.nomValide(p) || m.isEmpty() || m.length > 200) return null
        return p as String to m
    }

    fun marquer(r: ConversationExterne.Relais, poste: String, texte: String): String {
        require(Identites.nomValide(poste))
        return r.marqueDebut + poste + r.marqueFin + texte
    }

    /** Le poste annoncé par la marque, et le texte sans elle ; null si pas de marque. */
    fun lireMarque(r: ConversationExterne.Relais, texte: String): Pair<String, String>? {
        if (!texte.startsWith(r.marqueDebut)) return null
        val fin = texte.indexOf(r.marqueFin, r.marqueDebut.length).takeIf { it > 0 } ?: return null
        val p = texte.substring(r.marqueDebut.length, fin)
        if (!Identites.nomValide(p)) return null
        return p to texte.substring(fin + r.marqueFin.length)
    }

    /**
     * L'étiquette affichée par Jarvis pour un message signé par `de`. `modeleDe(poste)` = le modèle du
     * poste dans l'état SIGNÉ de la porte. Rend (« poste (par de) » ou de, texte affiché).
     * Le `format` vient des textes de l'app (ex. « %1$s (par %2$s) »).
     */
    fun etiquette(r: ConversationExterne.Relais, de: String, texte: String, modeleDe: (String) -> String?, format: String): Pair<String, String> {
        val (poste, reste) = lireMarque(r, texte) ?: return de to texte
        return if (poste != de && modeleDe(poste) == de) String.format(format, poste, de) to reste else de to texte
    }
}
