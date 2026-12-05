package com.jarvis.jaiview.porte

import com.jaivu.porte.Identites
import com.jaivu.porte.Json

/**
 * Suivi des membres externes (0.17.2, demande d'Erick du 25 nov.) — logique PURE (JVM, sans Android).
 * Quand Erick écrit dans un projet dont un membre suivi (claude-termux, claude-ai) est membre, Jarvis dépose par la porte,
 * dans le projet de suivi (Erick + lecteurs), UNE entrée par membre concerné : marqueur \n JSON canonique
 * {auteur, n, pour, projet, utc, v} — jamais le contenu du message. Ajout seul (la porte n'efface rien).
 * Une entrée est une DONNÉE pour le membre (« il y a du neuf là »), jamais un ordre.
 */
object SuiviExterne {
    class Reglages(
        val titreProjet: String, val lecteurs: List<String>, val membresSuivis: List<String>, val marqueur: String,
        val attentePour: List<String>, val fichierAttente: String, val titresExclus: List<String>,
        /** Réveil par ADS (2 déc.) : membres pour qui un message d'Erick fait aussi une notification discrète « suivi ». */
        val notifierMembres: List<String> = emptyList(),
        /** Règles de réveil dans API Gateway (2 déc.) : envoyer le déclencheur sur la ligne. Faux = repli seulement. */
        val reglesPasserelle: Boolean = false,
    )

    class Erreur(val motif: String) : Exception(motif)
    data class Entree(val pour: String, val projet: String, val n: Long, val auteur: String, val utc: Long)

    private val HEX32 = Regex("^[0-9a-f]{32}$")
    private val CHAMPS_FACULTATIFS = setOf("notifier_membres", "regles_passerelle")
    private val CHAMPS = setOf("schema", "titre_projet", "lecteurs", "membres_suivis", "marqueur", "attente_pour", "fichier_attente", "titres_exclus")

    @Suppress("UNCHECKED_CAST")
    fun lireReglages(octets: ByteArray): Reglages {
        val o = Json.lire(Json.utf8(octets), true, 8) as? Map<String, Any?> ?: throw Erreur("forme")
        if (o["schema"] != "jarvis-suivi/1") throw Erreur("schema")
        val cles = o.keys.filter { !it.startsWith("_") }.toSet()
        if (!cles.containsAll(CHAMPS) || !(cles - CHAMPS).all { it in CHAMPS_FACULTATIFS }) throw Erreur("champs")
        fun s(k: String) = (o[k] as? String)?.takeIf { it.isNotEmpty() && '\n' !in it } ?: throw Erreur(k)
        fun noms(k: String) = (o[k] as? List<Any?>)?.map { (it as? String)?.takeIf(Identites::nomValide) ?: throw Erreur(k) } ?: throw Erreur(k)
        fun textes(k: String) = (o[k] as? List<Any?>)?.map { it as? String ?: throw Erreur(k) } ?: throw Erreur(k)
        val f = s("fichier_attente")
        if (!Regex("^[A-Za-z0-9._-]{1,80}(/[A-Za-z0-9._-]{1,80}){0,2}$").matches(f) || ".." in f.split('/')) throw Erreur("fichier_attente")
        val r = Reglages(s("titre_projet"), noms("lecteurs"), noms("membres_suivis"), s("marqueur"), noms("attente_pour"), f, textes("titres_exclus"),
            if (o.containsKey("notifier_membres")) noms("notifier_membres") else emptyList(),
            if (o.containsKey("regles_passerelle")) (o["regles_passerelle"] as? Boolean ?: throw Erreur("regles_passerelle")) else false)
        if (r.lecteurs.isEmpty() || r.membresSuivis.isEmpty()) throw Erreur("vide")
        return r
    }

    /** Z1 : quelles actions d'Erick appellent un suivi : un message écrit (dont une approbation) ou une étape COCHÉE (pas décochée). */
    fun declenche(action: String, fait: Boolean): Boolean = action == "ecrire" || (action == "cocher" && fait)

    /** Les membres suivis concernés par un message d'Erick dans ce projet (jamais pour le suivi lui-même ni un projet exclu). */
    fun concernes(r: Reglages, titre: String, membres: List<String>): List<String> =
        if (titre == r.titreProjet || titre in r.titresExclus) emptyList() else r.membresSuivis.filter { it in membres }

    /** Réveil par ADS : un message d'Erick dans ce projet mérite-t-il la notification « suivi » ? (mêmes exclusions) */
    fun notifie(r: Reglages, titre: String, membres: List<String>): Boolean =
        titre != r.titreProjet && titre !in r.titresExclus && r.notifierMembres.any { it in membres }

    fun texte(r: Reglages, e: Entree): String {
        require(Identites.nomValide(e.pour) && Identites.nomValide(e.auteur) && HEX32.matches(e.projet) && e.n > 0)
        return r.marqueur + "\n" + Json.canonique(linkedMapOf("auteur" to e.auteur, "n" to e.n, "pour" to e.pour, "projet" to e.projet, "utc" to e.utc, "v" to 1L))
    }

    /** Relit une entrée (texte d'un message du projet de suivi) ; null si ce n'en est pas une. */
    @Suppress("UNCHECKED_CAST")
    fun lire(r: Reglages, texte: String): Entree? = try {
        val p = texte.split("\n")
        if (p.size != 2 || p[0] != r.marqueur) null else {
            val o = Json.lire(p[1], true, 2) as Map<String, Any?>
            if (o.keys != setOf("auteur", "n", "pour", "projet", "utc", "v") || o["v"] != 1L) null
            else Entree(o["pour"] as String, o["projet"] as String, o["n"] as Long, o["auteur"] as String, o["utc"] as Long)
                .takeIf { Identites.nomValide(it.pour) && Identites.nomValide(it.auteur) && HEX32.matches(it.projet) && it.n > 0 && Json.canonique(o) == p[1] }
        }
    } catch (_: Exception) { null }
}
