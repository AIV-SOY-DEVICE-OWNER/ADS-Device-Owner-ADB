package com.jarvis.jaiview.porte

import com.jaivu.porte.DocumentReglages
import com.jaivu.porte.FormatSeries
import com.jaivu.porte.Json
import com.jaivu.porte.MotifsReglages
import com.jaivu.porte.PorteLocale
import com.jaivu.porte.Py
import com.jaivu.porte.Stockage
import java.io.IOException

/**
 * Ce que fait l'écran « Ouvrir la porte » avant et après l'empreinte d'Erick (Kotlin pur) :
 *  1. [proposition] : les valeurs livrées (fichier de la config, sans les notes « _ ») + schema,
 *     serie, cle_proprietaire, et les deux noms de fichiers de la table déposée. Rien n'est inventé.
 *  2. [texteClair] : ce qu'Erick lit, champ par champ, avant de poser son doigt.
 *  3. [octetsASigner] : les octets exacts qu'il signe (JSON canonique de la porte, sans « sig »).
 *  4. [assembler] : le document signé, à donner à PorteLocale.proposer.
 * La table n'est JAMAIS signée ici : on dépose tels quels les octets déjà signés ([deposerTable]).
 */
object FabriqueReglages {
    class Erreur(val motif: String) : Exception(motif)

    /** Les valeurs livrées, lues strictement ; les clés « _ » (notes) sont retirées. */
    @Suppress("UNCHECKED_CAST")
    fun valeurs(octets: ByteArray): LinkedHashMap<String, Any?> {
        val d = try { Json.lire(Json.utf8(octets), strict = true, profondeurMax = FormatSeries.PROFONDEUR_DOCUMENT) } catch (e: Exception) {
            throw Erreur("valeurs_illisibles")
        }
        if (d !is Map<*, *>) throw Erreur("valeurs_illisibles")
        val v = LinkedHashMap((d as Map<String, Any?>).filterKeys { !it.startsWith("_") })
        for (k in listOf("schema", "serie", "cle_proprietaire", "sig")) if (k in v) throw Erreur("valeurs_contiennent_$k")
        return v
    }

    /** La série à proposer : plus haute que la courante ET que tout fichier de série déjà là (numéros brûlés). */
    fun prochaineSerie(stockage: Stockage, porte: PorteLocale): Long {
        var max = porte.serie()
        for (f in stockage.lister(FormatSeries.DOSSIER)) {
            val m = FormatSeries.FICHIER.matchEntire(f) ?: continue
            max = maxOf(max, m.groupValues[1].toLong())
        }
        return max + 1
    }

    /**
     * `clePorte` : la clé de la porte de l'app (base64) quand la table signée en inscrit une autre ;
     * null quand la table inscrit déjà la bonne (la table fait foi, comme en Python).
     */
    fun proposition(valeurs: Map<String, Any?>, serie: Long, clePublique: ByteArray, nomTable: String, nomSignatureTable: String,
                    clePorte: String? = null, clesExternes: Map<String, String> = emptyMap()): LinkedHashMap<String, Any?> {
        require(clePublique.size == 32) { "clé publique de 32 octets" }
        require(Stockage.nomValide(nomTable) && Stockage.nomValide(nomSignatureTable) && nomTable != nomSignatureTable)
        val d = LinkedHashMap(valeurs)
        d["nomTable"] = nomTable
        d["nomSignatureTable"] = nomSignatureTable
        if (!d.containsKey("clePorte")) throw Erreur("valeurs_sans_clePorte")
        d["clePorte"] = clePorte
        // 0.17.1 : clés neuves des membres externes (Keystore) ; absent si aucune (séries d'avant inchangées).
        if (d.containsKey("clesExternes")) throw Erreur("valeurs_contiennent_clesExternes")
        if (clesExternes.isNotEmpty()) d["clesExternes"] = LinkedHashMap(clesExternes)
        d["schema"] = MotifsReglages.SCHEMA
        d["serie"] = serie
        d["cle_proprietaire"] = Py.b64encode(clePublique)
        return d
    }

    /** Une ligne par champ, dans l'ordre canonique : nom = valeur (JSON canonique). */
    fun texteClair(doc: Map<String, Any?>): String {
        val sb = StringBuilder()
        for (k in doc.keys.filter { it != "sig" }.sortedWith(com.jaivu.porte.ParPointDeCode)) {
            sb.append(k).append(" = ").append(Json.canonique(doc[k])).append('\n')
        }
        return sb.toString()
    }

    fun octetsASigner(doc: Map<String, Any?>): ByteArray = DocumentReglages.octetsASigner(doc)

    /** Champs qui changent FORCÉMENT d'une série à l'autre (pas montrés comme une différence de réglage). */
    private val TOUJOURS = setOf("serie", "sig")

    /**
     * Ce qui change entre la série en vigueur et la proposition, champ par champ, pour l'écran d'Erick :
     * listes « + ajouté / − retiré », autres champs « ancien → nouveau ». Vide = rien à signer.
     */
    @Suppress("UNCHECKED_CAST")
    fun difference(ancien: Map<String, Any?>, nouveau: Map<String, Any?>): List<String> {
        val l = ArrayList<String>()
        for (k in (ancien.keys + nouveau.keys).filter { it !in TOUJOURS }.toSortedSet(com.jaivu.porte.ParPointDeCode)) {
            val a = ancien[k]; val n = nouveau[k]
            if (Json.canonique(a) == Json.canonique(n)) continue
            if ((a == null || a is Map<*, *>) && n is Map<*, *> || a is Map<*, *> && n == null) {
                val am = (a as? Map<String, Any?>) ?: emptyMap(); val nm = (n as? Map<String, Any?>) ?: emptyMap()
                val l2 = (am.keys + nm.keys).toSortedSet(com.jaivu.porte.ParPointDeCode).mapNotNull { x ->
                    when {
                        x !in am -> "+ $x = " + Json.canonique(nm[x])
                        x !in nm -> "− $x"
                        Json.canonique(am[x]) != Json.canonique(nm[x]) -> "$x : " + Json.canonique(am[x]) + " → " + Json.canonique(nm[x])
                        else -> null
                    }
                }
                l.add(k + " : " + l2.joinToString(" ; "))
            } else if (a is List<*> && n is List<*>) {
                val plus = n.filter { it !in a }.map { "+ " + Json.canonique(it) }
                val moins = a.filter { it !in n }.map { "− " + Json.canonique(it) }
                l.add(k + " : " + (plus + moins).joinToString(" ; ").ifEmpty { "ordre changé" })
            } else l.add(k + " : " + Json.canonique(a) + " → " + Json.canonique(n))
        }
        return l
    }

    /** Le document de la série en vigueur, relu dans le Stockage (sans « sig ») ; null si aucune. */
    @Suppress("UNCHECKED_CAST")
    fun serieEnVigueur(stockage: Stockage, porte: PorteLocale): Map<String, Any?>? {
        val n = porte.serie().takeIf { it > 0 } ?: return null
        val b = stockage.lire(FormatSeries.nom(n)) ?: return null
        return try { (Json.lire(Json.utf8(b), true, FormatSeries.PROFONDEUR_DOCUMENT) as Map<String, Any?>).filterKeys { it != "sig" } } catch (e: Exception) { null }
    }

    fun assembler(doc: Map<String, Any?>, signature: ByteArray): ByteArray {
        require(signature.size == 64) { "signature de 64 octets" }
        val d = LinkedHashMap(doc); d["sig"] = Py.b64encode(signature)
        return Json.canoniqueOctets(d)
    }

    /** Nom de la table déposée, d'après le modèle de la config (ex. « tables/table-serie-%d.json »). */
    fun nomTable(modele: String, serieTable: Long): String {
        val n = String.format(java.util.Locale.ROOT, modele, serieTable)
        if (!Stockage.nomValide(n)) throw Erreur("modele_nom_table_invalide")
        return n
    }

    /**
     * Dépose la table DÉJÀ signée (octets exacts + texte de sa signature) comme fichiers neufs.
     * Déjà là et identique : rien à faire. Déjà là mais différente : refus (rien n'est écrasé).
     */
    fun deposerTable(stockage: Stockage, nom: String, octets: ByteArray, nomSig: String, sigTexte: ByteArray) {
        for ((n, b) in listOf(nom to octets, nomSig to sigTexte)) {
            val la = stockage.lire(n)
            if (la != null) { if (!la.contentEquals(b)) throw Erreur("table_differente_deja_deposee"); continue }
            try { stockage.creer(n, b) } catch (e: IOException) { throw Erreur("table_non_deposee") }
        }
    }

    /** La clé de porte inscrite dans la table (champ « porte », base64), sans rien vérifier d'autre. */
    fun clePorteDeLaTable(octetsTable: ByteArray): String? = try {
        (Json.lire(Json.utf8(octetsTable), strict = true, profondeurMax = FormatSeries.PROFONDEUR_DOCUMENT) as? Map<*, *>)?.get("porte") as? String
    } catch (_: Exception) { null }
}
