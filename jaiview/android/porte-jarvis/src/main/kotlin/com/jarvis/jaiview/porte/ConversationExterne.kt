package com.jarvis.jaiview.porte

import com.jaivu.porte.Ed25519
import com.jaivu.porte.ErreurJson
import com.jaivu.porte.Identites
import com.jaivu.porte.Json
import com.jaivu.porte.Py

/**
 * Conversation avec un membre EXTERNE (ex. claude-termux), 0.17.0. Kotlin pur, sans Android.
 *
 * Pourquoi un projet : la table signée (série 3) ne donne AUCUNE route d'ordre ni de message vers un
 * membre externe (seuls les postes ont une boîte et des relèves), et la décision d'Erick est « pas de
 * nouvelle table ». Le seul canal que la porte permet déjà entre Erick et un externe est le PROJET dont
 * l'externe est membre. Donc : un projet « conversation » (Erick + le membre), la question d'Erick est
 * un message « ecrire » signé par sa session, la réponse est le PREMIER message « ecrire » du membre
 * après la question, signé par SA clé (la porte l'a déjà vérifiée ; on la revérifie ici avec la clé de
 * la table signée).
 */
object ConversationExterne {
    private val HEX32 = Regex("^[0-9a-f]{32}$")

    /** Réglages de l'asset `sources-externes.json` (série jarvis). Lecture stricte. */
    class Source(val membre: String, val nom: String, val titreConversation: String)
    class Reglages(val sources: List<Source>, val attenteS: Long, val intervalleS: Long, val intervalleLentS: Long, val veilleMaxS: Long,
                   val fichierAttente: String, val relais: Relais)
    /** 0.17.1 : un membre externe comme MODÈLE d'un poste (voir RelaisPoste). */
    class Relais(val prefixeDeclaration: String, val marqueDebut: String, val marqueFin: String)
    class Erreur(val champ: String) : Exception(champ)

    @Suppress("UNCHECKED_CAST")
    fun lireReglages(octets: ByteArray): Reglages {
        val lu = try { Json.lire(Json.utf8(octets), true, 8) } catch (e: ErreurJson) { throw Erreur("json") }
        val o = lu as? Map<String, Any?> ?: throw Erreur("json")
        val champs = setOf("schema", "sources", "attente_s", "intervalle_s", "intervalle_lent_s", "veille_max_s", "fichier_attente", "relais")
        if (!o.keys.containsAll(champs) || !(o.keys - champs).all { it == "_note" }) throw Erreur("champs")
        if (o["schema"] != "jarvis-sources-externes/1") throw Erreur("schema")
        fun entier(k: String, min: Long, max: Long) = (o[k] as? Long)?.takeIf { it in min..max } ?: throw Erreur(k)
        val l = o["sources"] as? List<Any?> ?: throw Erreur("sources")
        if (l.size > 16) throw Erreur("sources")
        val sources = l.map { s ->
            val m = s as? Map<String, Any?> ?: throw Erreur("sources")
            if (m.keys != setOf("membre", "nom", "titre_conversation")) throw Erreur("sources")
            val membre = m["membre"]; if (!Identites.nomValide(membre)) throw Erreur("membre")
            fun texte(k: String, max: Int) = (m[k] as? String)?.takeIf { Py.len(it) in 1..max && Py.isprintable(it) && it == Py.strip(it) } ?: throw Erreur(k)
            Source(membre as String, texte("nom", 40), texte("titre_conversation", 120))
        }
        if (sources.map { it.membre }.toSet().size != sources.size) throw Erreur("sources")
        val fichier = (o["fichier_attente"] as? String)?.takeIf { Regex("^[A-Za-z0-9._-]{1,80}(/[A-Za-z0-9._-]{1,80}){0,2}$").matches(it) && ".." !in it.split('/') }
            ?: throw Erreur("fichier_attente")
        val attente = entier("attente_s", 1, 3600); val veille = entier("veille_max_s", 1, 7 * 86400)
        if (veille < attente) throw Erreur("veille_max_s")
        val iv = entier("intervalle_s", 1, 600); val lent = entier("intervalle_lent_s", 1, 3600)
        if (lent < iv) throw Erreur("intervalle_lent_s")
        val rl = o["relais"] as? Map<String, Any?> ?: throw Erreur("relais")
        if (rl.keys != setOf("prefixe_declaration", "marque_debut", "marque_fin")) throw Erreur("relais")
        fun t(k: String) = (rl[k] as? String)?.takeIf { Py.len(it) in 1..40 && !it.contains('\n') && Py.strip(it).isNotEmpty() } ?: throw Erreur("relais")
        val relais = Relais(t("prefixe_declaration"), t("marque_debut"), t("marque_fin"))
        if (Identites.nomValide(relais.marqueDebut.trim()) || relais.marqueDebut == relais.marqueFin) throw Erreur("relais")
        return Reglages(sources, attente, iv, lent, veille, fichier, relais)
    }

    fun corpsCreer(pid: String, titre: String, membre: String): String =
        Json.canonique(linkedMapOf("action" to "creer", "projet" to pid, "titre" to titre, "membres" to listOf(membre)))
    fun corpsEcrire(pid: String, texte: String): String = Json.canonique(linkedMapOf("action" to "ecrire", "projet" to pid, "texte" to texte))
    fun corpsLire(pid: String, apres: Long): String = Json.canonique(linkedMapOf("action" to "lire", "projet" to pid, "apres" to apres))

    /** La signature d'un envoi (porte-ordre-v1) par la clé brute donnée. */
    fun signe(envoi: Map<String, Any?>, cle: ByteArray, prefixeOrdre: String): Boolean = try {
        val sig = Py.b64decode(envoi["sig"] as String) ?: return false
        Ed25519.verifier(cle, sig, Json.versUtf8(prefixeOrdre) + Json.canoniqueOctets(envoi.filterKeys { it != "sig" }))
    } catch (e: Exception) { false }

    class Trouve(val texte: String?, val n: Long, val ecartes: List<Long>)

    /**
     * 3 déc. (voix en continu) : un message du membre qui se TERMINE par ce signe est un morceau, la suite vient.
     * Le dernier morceau n'a pas le signe. Le signe n'est jamais montré ni lu.
     */
    const val SUITE = "⏩"

    /** (texte sans le signe, vrai si c'est un morceau et pas la fin). */
    fun morceau(texte: String): Pair<String, Boolean> {
        val t = texte.trimEnd()
        return if (t.endsWith(SUITE)) t.removeSuffix(SUITE).trimEnd() to true else texte to false
    }

    /**
     * Dans l'état « lire » rendu par la porte (messages après la question), la réponse = le premier
     * « ecrire » de `membre`, de numéro > `nQuestion`, signé par la clé de `membre`. Tout message qui se
     * dit de `membre` sans sa signature est ÉCARTÉ (et compté) ; les messages des autres sont ignorés.
     * `n` = le plus grand numéro vu (pour la lecture suivante).
     */
    @Suppress("UNCHECKED_CAST")
    fun chercher(etat: Map<String, Any?>, nQuestion: Long, membre: String, cleMembre: ByteArray, prefixeOrdre: String): Trouve {
        val msgs = etat["messages"] as? List<Any?> ?: return Trouve(null, nQuestion, emptyList())
        var maxN = nQuestion; val ecartes = ArrayList<Long>()
        for (x in msgs) {
            val m = x as? Map<String, Any?> ?: continue
            val n = m["n"] as? Long ?: continue
            maxN = maxOf(maxN, n)
            if (n <= nQuestion) continue
            val o = m["envoi"] as? Map<String, Any?> ?: continue
            if (o["de"] != membre) continue
            val c = try { Json.lire(o["corps"] as String, true, 8) as? Map<String, Any?> } catch (e: Exception) { null } ?: continue
            if (c["action"] != "ecrire") continue
            if (!signe(o, cleMembre, prefixeOrdre)) { ecartes.add(n); continue }
            return Trouve(c["texte"] as? String, n, ecartes)
        }
        return Trouve(null, maxN, ecartes)
    }

    /** Où en est l'attente : la réponse est encore attendue à l'écran, « ne répond pas encore », ou abandon. */
    enum class Phase { ATTENTE, PAS_ENCORE, ABANDON }
    fun phase(r: Reglages, debutS: Long, maintenantS: Long): Phase = when {
        maintenantS - debutS >= r.veilleMaxS -> Phase.ABANDON
        maintenantS - debutS >= r.attenteS -> Phase.PAS_ENCORE
        else -> Phase.ATTENTE
    }

    /**
     * Point d'accroche (pas de réveil codé ici) : une ligne JSON canonique par événement, en AJOUT seul,
     * dans le fichier d'état local : {"etat":"en_attente"|"repondu"|"abandon","membre","projet","n","utc"}.
     * Plus tard, ADS pourra lire ce fichier et réveiller Claude Code quand la dernière ligne d'un
     * (membre, projet, n) est « en_attente ».
     */
    fun ligneAttente(etat: String, membre: String, projet: String, n: Long, utc: Long): ByteArray {
        require(etat in setOf("en_attente", "repondu", "abandon") && Identites.nomValide(membre) && HEX32.matches(projet))
        return Json.versUtf8(Json.canonique(linkedMapOf("etat" to etat, "membre" to membre, "projet" to projet, "n" to n, "utc" to utc)) + "\n")
    }

    /** Fin de la veille d'une question. */
    sealed class Fin {
        /** [texte] = toute la réponse (morceaux compris) ; [dernier] = le dernier morceau seulement (le reste est déjà passé). */
        class Reponse(val texte: String, val n: Long, val dernier: String = texte) : Fin()
        object Abandon : Fin()
        object Arret : Fin()
        /** Une nouvelle question au même membre a pris la place : cette veille s'arrête, sans rien rendre. */
        object Remplacee : Fin()
    }

    /**
     * La veille d'UNE question (Kotlin pur ; envoi, horloge et pause injectés). À chaque tour, lecture
     * acceptée ou non, la phase est évaluée : « pas encore » une seule fois, puis abandon à veille_max_s.
     * Après « pas encore », les lectures s'espacent (intervalle_lent_s) : chaque lecture est un acte au journal.
     * `lire(apres)` rend l'état « lire » de la porte, ou null si la lecture est refusée.
     * `courante()` faux = une autre question a pris la place (une seule veille par membre).
     */
    class Veille(
        private val r: Reglages, private val membre: String, private val cle: ByteArray, private val prefixeOrdre: String,
        private val lire: (Long) -> Map<String, Any?>?, private val maintenantS: () -> Long, private val pause: (Long) -> Unit,
        private val arrete: () -> Boolean, private val courante: () -> Boolean,
    ) {
        var pasEncoreAnnonce = false; private set
        var lectures = 0; private set
        val ecartes = ArrayList<Long>()

        fun tourner(nQ: Long, morceau: (String) -> Unit = {}, pasEncore: () -> Unit): Fin {
            var debut = maintenantS()
            var n = nQ
            val tout = StringBuilder()
            while (true) {
                pause((if (pasEncoreAnnonce) r.intervalleLentS else r.intervalleS) * 1000)
                if (arrete()) return Fin.Arret
                if (!courante()) return Fin.Remplacee
                val etat = try { lire(n) } catch (e: Exception) { null }
                lectures++
                while (etat != null) {
                    val t = chercher(etat, n, membre, cle, prefixeOrdre)
                    ecartes.addAll(t.ecartes.filter { it !in ecartes })
                    val texte = t.texte ?: break
                    val (piece, suite) = ConversationExterne.morceau(texte)
                    if (!suite) return Fin.Reponse(if (tout.isEmpty()) piece else tout.toString() + piece, t.n, piece)
                    // un morceau : il part tout de suite (lu à voix haute), et la veille repart de lui, délais remis à zéro
                    if (piece.isNotEmpty()) { tout.append(piece).append("\n\n"); morceau(piece) }
                    n = t.n; debut = maintenantS()
                }
                when (phase(r, debut, maintenantS())) {
                    Phase.ATTENTE -> Unit
                    Phase.PAS_ENCORE -> if (!pasEncoreAnnonce) { pasEncoreAnnonce = true; pasEncore() }
                    Phase.ABANDON -> { if (!pasEncoreAnnonce) { pasEncoreAnnonce = true; pasEncore() }; return Fin.Abandon }
                }
            }
        }
    }
}
