// CatalogueTraqueurs.kt — reconnaître un traqueur connu dans un nom d'hôte (catalogue Exodus).
//
// Source : base publique Exodus Privacy (https://reports.exodus-privacy.eu.org/api/trackers),
// licence ODbL 1.0 (base) / DbCL 1.0 (contenus). Copie figée dans assets/traqueurs-exodus.json,
// avec l'empreinte SHA-256 du téléchargement d'origine (« révision » notée dans chaque événement).
//
// Même règle que l'AIV 2.3.16 (vérifiée le 22 nov. 2026 : 205 noms de l'ancien journal,
// 205 résultats identiques) :
//   - SIGNATURE_MATCH : la signature couvre le nom entier, ou un suffixe qui commence à une
//     frontière d'étiquette (ad.doubleclick.net ← « doubleclick\.net ») ;
//   - PARTIAL_SIGNATURE_CANDIDATE : la signature se trouve DANS le nom sans respecter de
//     frontière (mail.google.com ← « \.google\.com »). Un candidat n'est pas une preuve.
// Le journal ne garde que des numéros et des statuts ; les noms viennent du catalogue à l'affichage.
package com.jaivu.aiv.coeur

class CatalogueTraqueurs private constructor(
    val revision: String,
    private val entrees: List<Entree>
) {
    class Entree(val id: Int, val nom: String, val signature: Regex)

    enum class Statut(val code: String) {
        SIGNATURE_MATCH("SIGNATURE_MATCH"),
        PARTIAL_SIGNATURE_CANDIDATE("PARTIAL_SIGNATURE_CANDIDATE")
    }

    class Correspondance(val id: Int, val statut: Statut)

    private val noms: Map<Int, String> = entrees.associate { it.id to it.nom }
    private val cache = object : LinkedHashMap<String, List<Correspondance>>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Correspondance>>?) = size > CACHE_MAX
    }

    val taille: Int get() = entrees.size

    fun nom(id: Int): String? = noms[id]

    /** Les traqueurs reconnus dans [hote] (nom d'hôte déjà validé, en minuscules). */
    fun chercher(hote: String): List<Correspondance> = synchronized(cache) {
        cache[hote]?.let { return it }
        val etiquettes = hote.split('.')
        val suffixes = etiquettes.indices.map { etiquettes.subList(it, etiquettes.size).joinToString(".") }
        val sortie = ArrayList<Correspondance>()
        for (e in entrees) {
            when {
                suffixes.any { e.signature.matches(it) } -> sortie.add(Correspondance(e.id, Statut.SIGNATURE_MATCH))
                e.signature.containsMatchIn(hote) -> sortie.add(Correspondance(e.id, Statut.PARTIAL_SIGNATURE_CANDIDATE))
            }
            if (sortie.size >= ValidateurFlux.TRAQUEURS_MAX) break
        }
        sortie.also { cache[hote] = it }
    }

    companion object {
        const val FORMAT = "aiv-traqueurs/1"
        private const val CACHE_MAX = 2048
        private val EMPREINTE = Regex("^[0-9a-f]{64}$")

        /** Lit le catalogue. Refuse tout (null) si le format, l'empreinte ou une entrée est faux. */
        fun lire(texte: String?): CatalogueTraqueurs? {
            val racine = Json.analyser(texte)?.enObjet() ?: return null
            if (racine["format"]?.enTexte() != FORMAT) return null
            val revision = racine["sha256_source"]?.enTexte()?.takeIf { EMPREINTE.matches(it) } ?: return null
            val liste = racine["trackers"]?.enListe() ?: return null
            val entrees = ArrayList<Entree>(liste.size)
            for (v in liste) {
                val o = v.enObjet() ?: return null
                val id = o["id"]?.enEntier()?.takeIf { it in 1..1_000_000 }?.toInt() ?: return null
                val nom = o["name"]?.enTexte()?.takeIf { it.isNotBlank() && it.length <= 80 } ?: return null
                val sig = o["network_signature"]?.enTexte()?.takeIf { it.isNotEmpty() && it.length <= 4096 } ?: return null
                val rx = try { Regex(sig) } catch (_: Exception) { return null }
                entrees.add(Entree(id, nom, rx))
            }
            return CatalogueTraqueurs(revision, entrees)
        }
    }
}
