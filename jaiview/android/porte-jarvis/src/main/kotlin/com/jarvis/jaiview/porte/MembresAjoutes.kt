package com.jarvis.jaiview.porte

import com.jaivu.porte.ErreurJson
import com.jaivu.porte.Identites
import com.jaivu.porte.Json
import com.jaivu.porte.Py

/**
 * Membres externes AJOUTÉS ou RETIRÉS par Erick dans Jarvis (3 déc. 2026, go d'Erick : « ajouter une fonction
 * d'ajout et suppression, on va en finir »). Partie pure, sans Android : lecture stricte, écriture canonique, fusion.
 *
 * Avant : la liste des membres externes était écrite dans les assets (porte-locale.json `cles_externes`,
 * sources-externes.json, suivi.json `notifier_membres`) : chaque nouveau membre demandait une compilation.
 * Maintenant : liste d'origine (assets) + ajouts − retraits, gardés dans un fichier de l'app.
 *
 * Sécurité : ce fichier ne donne AUCUN droit. Un membre ajouté n'agit qu'après qu'Erick a signé, avec son pouce,
 * la série (sa clé publique entre dans `clesExternes`) ET la table (il y est « externe »). Un retrait enlève la clé
 * de la prochaine série ; la clé du Keystore est GARDÉE (actions réversibles).
 */
object MembresAjoutes {
    const val SCHEMA = "jarvis-membres-externes/1"
    const val MAX = 16
    private const val PREFIXE = "jarvis_externe_"
    private const val SUFFIXE = "_ed25519"

    class Erreur(val motif: String) : Exception(motif)

    /** Un membre ajouté. [source] : proposé comme source de la Conversation ; [suivi] : notifié par le réveil. */
    data class Ajout(val nom: String, val alias: String, val nomAffiche: String, val source: Boolean, val suivi: Boolean)
    data class Etat(val ajoutes: List<Ajout>, val retires: List<String>)

    val VIDE = Etat(emptyList(), emptyList())

    /** Alias Keystore d'un membre ajouté (même forme que ceux des assets) : jarvis_externe_<nom>_ed25519. */
    fun alias(nom: String): String = PREFIXE + nom.replace('-', '_') + SUFFIXE

    private fun texteAffiche(v: Any?): String? =
        (v as? String)?.takeIf { Py.len(it) in 1..40 && Py.isprintable(it) && it == Py.strip(it) }

    @Suppress("UNCHECKED_CAST")
    fun lire(octets: ByteArray): Etat {
        val lu: Any? = try { Json.lire(Json.utf8(octets), true, 6) } catch (_: ErreurJson) { throw Erreur("json") }
        val o = lu as? Map<String, Any?> ?: throw Erreur("json")
        if (o.keys != setOf("schema", "ajoutes", "retires")) throw Erreur("champs")
        if (o["schema"] != SCHEMA) throw Erreur("schema")
        val la = o["ajoutes"] as? List<Any?> ?: throw Erreur("ajoutes")
        val lr = o["retires"] as? List<Any?> ?: throw Erreur("retires")
        if (la.size > MAX || lr.size > 64) throw Erreur("trop")
        val ajoutes = la.map { x ->
            val m = x as? Map<String, Any?> ?: throw Erreur("ajoutes")
            if (m.keys != setOf("nom", "nom_affiche", "source", "suivi")) throw Erreur("ajoutes")
            val nom = (m["nom"] as? String)?.takeIf { Identites.nomValide(it) } ?: throw Erreur("nom")
            Ajout(nom, alias(nom), texteAffiche(m["nom_affiche"]) ?: throw Erreur("nom_affiche"),
                m["source"] as? Boolean ?: throw Erreur("source"), m["suivi"] as? Boolean ?: throw Erreur("suivi"))
        }
        val retires = lr.map { (it as? String)?.takeIf { n -> Identites.nomValide(n) } ?: throw Erreur("retires") }
        if (ajoutes.map { it.nom }.toSet().size != ajoutes.size || retires.toSet().size != retires.size) throw Erreur("double")
        if (ajoutes.any { it.nom in retires }) throw Erreur("double")
        return Etat(ajoutes, retires)
    }

    fun ecrire(e: Etat): ByteArray = Json.canoniqueOctets(linkedMapOf<String, Any?>(
        "schema" to SCHEMA,
        "ajoutes" to e.ajoutes.map { linkedMapOf<String, Any?>("nom" to it.nom, "nom_affiche" to it.nomAffiche, "source" to it.source, "suivi" to it.suivi) },
        "retires" to e.retires))

    /**
     * Ajoute [nom]. [origine] = les membres des assets (cles_externes). Un membre d'origine retiré revient simplement
     * (sa ligne d'origine reprend) ; sinon il devient un ajout. Refus : nom invalide, déjà présent, trop de membres.
     */
    fun ajouter(e: Etat, nom: String, nomAffiche: String, source: Boolean, suivi: Boolean, origine: Set<String>): Etat {
        if (!Identites.nomValide(nom)) throw Erreur("nom")
        val affiche = texteAffiche(nomAffiche) ?: throw Erreur("nom_affiche")
        if (nom in origine) {
            if (nom !in e.retires) throw Erreur("deja_present")
            return e.copy(retires = e.retires - nom)
        }
        if (e.ajoutes.any { it.nom == nom }) throw Erreur("deja_present")
        if (e.ajoutes.size >= MAX) throw Erreur("trop")
        // Un vieux « retiré » du même nom (membre d'origine disparu des assets depuis) est oublié : sinon le fichier
        // aurait le nom des deux côtés, [lire] le refuserait et TOUT serait perdu sans bruit (relecture du 3 déc.).
        return e.copy(ajoutes = e.ajoutes + Ajout(nom, alias(nom), affiche, source, suivi), retires = e.retires - nom)
    }

    /**
     * Retire [nom] : un ajout disparaît ; un membre d'origine est noté « retiré » (les deux si le nom est des deux côtés :
     * sinon la ligne d'origine le garderait actif). La clé du Keystore n'est JAMAIS effacée ici (actions réversibles :
     * un membre rajouté retrouve la même clé).
     */
    fun retirer(e: Etat, nom: String, origine: Map<String, String>): Etat {
        val ajout = e.ajoutes.firstOrNull { it.nom == nom }
        val dOrigine = nom in origine
        if (ajout == null && !dOrigine) throw Erreur("inconnu")
        if (ajout == null && nom in e.retires) throw Erreur("deja_retire")
        return e.copy(ajoutes = if (ajout != null) e.ajoutes - ajout else e.ajoutes,
            retires = if (dOrigine && nom !in e.retires) e.retires + nom else e.retires)
    }

    /** Membres → alias Keystore en vigueur : origine − retirés + ajoutés. Un alias déjà pris (ou celui de la porte) est écarté. */
    fun cles(e: Etat, origine: Map<String, String>, aliasPorte: String): Map<String, String> {
        val r = LinkedHashMap<String, String>()
        for ((m, a) in origine) if (m !in e.retires) r[m] = a
        for (a in e.ajoutes) if (a.nom !in r && a.alias != aliasPorte && a.alias !in r.values) r[a.nom] = a.alias
        return r
    }

    /** Sources de la Conversation : celles d'origine non retirées + les ajouts « source » (au plus [MAX]). */
    fun sources(e: Etat, origine: List<ConversationExterne.Source>): List<ConversationExterne.Source> {
        val r = origine.filter { it.membre !in e.retires }.toMutableList()
        for (a in e.ajoutes) if (a.source && r.none { it.membre == a.nom } && r.size < MAX)
            r += ConversationExterne.Source(a.nom, a.nomAffiche, "Conversation · " + a.nomAffiche)
        return r
    }

    /**
     * Demande d'Erick (3 déc.) : un membre externe doit pouvoir être le MODÈLE de n'importe quel poste (Codeur back-end,
     * Codeur front-end…). La porte n'accepte comme modèle que les noms de `modelesPermis` de la série signée : on y ajoute
     * donc les membres externes en vigueur, à la fin, sans doublon. Les valeurs restent celles livrées ; Erick voit la
     * différence avant son empreinte. Rend les octets tels quels si rien n'est à ajouter.
     */
    @Suppress("UNCHECKED_CAST")
    fun avecModelesExternes(valeurs: ByteArray, externes: Collection<String>): ByteArray {
        val lu = try { Json.lire(Json.utf8(valeurs), true, 32) } catch (_: ErreurJson) { throw Erreur("valeurs") }
        val v = lu as? Map<String, Any?> ?: throw Erreur("valeurs")
        val actuels = v["modelesPermis"] as? List<Any?> ?: throw Erreur("modelesPermis")
        val nouveaux = externes.filter { Identites.nomValide(it) && it !in actuels }.distinct()
        if (nouveaux.isEmpty()) return valeurs
        val r = LinkedHashMap(v); r["modelesPermis"] = actuels + nouveaux
        return Json.canoniqueOctets(r)
    }

    /** Membres notifiés par le réveil : ceux d'origine non retirés + les ajouts « suivi ». */
    fun notifier(e: Etat, origine: List<String>): List<String> =
        (origine.filter { it !in e.retires } + e.ajoutes.filter { it.suivi }.map { it.nom }).distinct()
}
