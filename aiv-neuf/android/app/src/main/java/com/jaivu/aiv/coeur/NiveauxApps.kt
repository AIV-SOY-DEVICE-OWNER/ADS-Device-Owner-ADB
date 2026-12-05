// NiveauxApps.kt — niveaux A1 à A5 des applications, « Règle AIV V22 · définition Android ».
// Code neuf (aucune ligne de l'ancienne AIV). Noyau pur : aucun import android.*.
//
// Spécification : aiv-neuf/specs/NIVEAUX-A1-A5-SPEC-NOUVELLE-AIV.md (§0 à §2, §9 décisions E1–E6).
//
// LES RÈGLES, EN BREF
//   A5 : nom exact dans la liste A5 du catalogue.
//   A3 : nom dans « sensibles A3 », OU une description Android (fr ou en) contient un motif A3
//        sans négation.
//   A4 : condition A3 remplie ET une description contient un motif A4 (décision E5 : le mot
//        seul ne suffit pas).
//   A2 / A1 : listes Google Play saisies pour la même version (sinon « non vérifié »).
//   Niveau de l'app = le plus haut de ses permissions ; aucun niveau = « indéterminée ».
//
// POURQUOI « INDÉTERMINÉE » ET JAMAIS 0
// L'ancienne AIV transformait toute erreur ou toute donnée absente en 0. Ici, une donnée qui
// manque produit un état nommé, avec son motif. Un compteur n'est jamais un nombre inventé.
//
// POURQUOI LE FRANÇAIS ET L'ANGLAIS SEULEMENT (décision E2)
// Le texte anglais est la définition d'origine d'Android (AOSP), le français celle du
// téléphone. Une description dans une autre langue ne peut pas être lue avec ces motifs :
// la permission est alors « description indisponible » pour les règles par texte, jamais
// classée plus bas.
package com.jaivu.aiv.coeur

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Les cinq niveaux, du plus faible au plus fort. */
enum class Niveau { A1, A2, A3, A4, A5 }

/** Statut des listes Google Play (A1/A2). */
enum class Visibilite { NON_VERIFIEE, CONCORDANTE, CONTRADICTOIRE }

/** Règles chargées du catalogue `regles-niveaux-aiv.json`, validées strictement. */
class ReglesNiveaux private constructor(
    val schema: String,
    val version: String,
    val motifsA3: List<String>,
    val negations: List<String>,
    val motifsA4: List<String>,
    val sensiblesA3: Set<String>,
    val listeA5: Set<String>
) {
    companion object {
        const val SCHEMA = "aiv-regles-niveaux/1"
        private val NOM_PERMISSION = Regex("^[A-Za-z0-9_.]{3,200}$")

        /**
         * Charge et valide. Lève [IllegalArgumentException] avec un motif précis :
         * un catalogue invalide n'est JAMAIS remplacé par des valeurs par défaut.
         */
        fun charger(texte: String): ReglesNiveaux {
            val o = Json.analyserObjet(texte) ?: throw IllegalArgumentException("regles_json_illisible")
            val schema = o.texte("schema")
            require(schema == SCHEMA) { "regles_schema_inattendu" }
            val version = o.texte("version")?.takeIf { it.isNotBlank() && it.length <= 64 }
                ?: throw IllegalArgumentException("regles_version_absente")
            fun motifs(cle: String): List<String> {
                val l = o.listeTextes(cle) ?: throw IllegalArgumentException("regles_${cle}_absent")
                require(l.isNotEmpty() && l.size <= 200) { "regles_${cle}_taille" }
                return l.map { m ->
                    val n = normaliser(m)
                    require(n.length in 3..120) { "regles_${cle}_motif_invalide" }
                    n
                }
            }
            fun noms(cle: String): Set<String> {
                val l = o.listeTextes(cle) ?: throw IllegalArgumentException("regles_${cle}_absent")
                require(l.isNotEmpty() && l.size <= 500) { "regles_${cle}_taille" }
                for (n in l) require(NOM_PERMISSION.matches(n)) { "regles_${cle}_nom_invalide" }
                val s = l.toSet()
                require(s.size == l.size) { "regles_${cle}_doublon" }
                return s
            }
            return ReglesNiveaux(schema, version, motifs("motifs_a3"), motifs("negations"),
                motifs("motifs_a4"), noms("sensibles_a3"), noms("liste_a5"))
        }

        /** Minuscules, sans accents, espaces simples : la comparaison ne dépend pas de la casse. */
        fun normaliser(t: String): String =
            Normalizer.normalize(t, Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .lowercase(Locale.ROOT)
                .replace('’', '\'')
                .replace(Regex("\\s+"), " ")
                .trim()
    }
}

/** Une permission déclarée par une app, telle que lue sur le téléphone. */
data class PermissionDeclaree(
    val nom: String,
    /** null = état inconnu. */
    val accordee: Boolean?,
    /** Description dans la langue du téléphone, et cette langue (ex. « fr », « en », « de »). */
    val descriptionLocale: String?,
    val langueLocale: String?,
    /** Description anglaise (ressource du paquet qui définit la permission, configuration en). */
    val descriptionAnglaise: String?
)

/** Listes Google Play saisies (A1/A2), pour une version précise. */
data class ListesPlay(val versionCode: Long, val principale: Set<String>, val toutes: Set<String>)

/** Résultat pour une permission. */
data class NiveauPermission(
    val nom: String,
    /** null = aucune règle ne s'applique (voir [motif]). */
    val niveau: Niveau?,
    /** Identifiant de la règle qui a donné le niveau final (a5_liste, a4_texte, a3_sensible…). */
    val regle: String?,
    /** Le texte qui a déclenché une règle par texte, et sa langue. */
    val texteDeclencheur: String?,
    val langueDeclencheur: String?,
    /** true si ni le français ni l'anglais n'étaient disponibles. */
    val descriptionIndisponible: Boolean,
    /** aucune_regle | description_indisponible | null si classée. */
    val motif: String?,
    val accordee: Boolean?
)

/** Résultat pour une application. */
data class NiveauApp(
    /** null = indéterminée. */
    val niveau: Niveau?,
    val permissions: List<NiveauPermission>,
    val visibilite: Visibilite,
    /** Nombre de permissions par niveau (A1..A5) ; A1/A2 valent null si non vérifiés. */
    val parNiveau: Map<Niveau, Int?>,
    val sansRegle: Int,
    val descriptionsIndisponibles: Int,
    val versionRegles: String
) {
    val indeterminee: Boolean get() = niveau == null
}

object NiveauxApps {

    /** Libellé fixe de la source, affiché pour chaque permission classée. */
    const val SOURCE = "Règle AIV V22 · définition Android"

    private fun contientMotif(texteNormalise: String, motifs: List<String>): String? =
        motifs.firstOrNull { texteNormalise.contains(it) }

    /** Les textes lisibles (fr, en) d'une permission. Une autre langue est écartée (E2). */
    private fun textes(p: PermissionDeclaree): List<Pair<String, String>> {
        val l = ArrayList<Pair<String, String>>(2)
        val langue = p.langueLocale?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')
        val loc = p.descriptionLocale?.takeIf { it.isNotBlank() }
        if (loc != null && (langue == "fr" || langue == "en")) l.add(langue to loc)
        val en = p.descriptionAnglaise?.takeIf { it.isNotBlank() }
        if (en != null && l.none { it.first == "en" && it.second == en }) l.add("en" to en)
        return l
    }

    fun niveauPermission(p: PermissionDeclaree, r: ReglesNiveaux, play: ListesPlay?, visibilite: Visibilite): NiveauPermission {
        val court = p.nom.removePrefix("android.permission.")
        val estAndroid = p.nom.startsWith("android.permission.")
        val lus = textes(p)
        var niveau: Niveau? = null
        var regle: String? = null
        var texte: String? = null
        var langue: String? = null
        fun monter(n: Niveau, rg: String, t: String? = null, lg: String? = null) {
            if (niveau == null || n.ordinal >= niveau!!.ordinal) { niveau = n; regle = rg; texte = t; langue = lg }
        }
        // A1 / A2 : seulement avec des listes concordantes pour la même version.
        if (play != null && visibilite == Visibilite.CONCORDANTE) {
            if (p.nom in play.principale) monter(Niveau.A1, "a1_liste_play")
            else if (p.nom in play.toutes) monter(Niveau.A2, "a2_liste_play")
        }
        // A3 : par nom, puis par texte (sans négation).
        var a3 = false
        if (estAndroid && court in r.sensiblesA3) { a3 = true; monter(Niveau.A3, "a3_sensible") }
        var a3Texte: Pair<String, String>? = null
        for ((lg, t) in lus) {
            val n = ReglesNiveaux.normaliser(t)
            if (contientMotif(n, r.motifsA3) != null && contientMotif(n, r.negations) == null) { a3Texte = lg to t; break }
        }
        if (a3Texte != null) { a3 = true; monter(Niveau.A3, "a3_texte", a3Texte.second, a3Texte.first) }
        // A4 : A3 + avertissement (E5).
        if (a3) {
            for ((lg, t) in lus) {
                if (contientMotif(ReglesNiveaux.normaliser(t), r.motifsA4) != null) { monter(Niveau.A4, "a4_texte", t, lg); break }
            }
        }
        // A5 : liste fixe.
        if (estAndroid && court in r.listeA5) monter(Niveau.A5, "a5_liste")
        val indispo = lus.isEmpty()
        val motif = if (niveau != null) null else if (indispo) "description_indisponible" else "aucune_regle"
        return NiveauPermission(p.nom, niveau, regle, texte, langue, indispo, motif, p.accordee)
    }

    /** Statut des listes Play pour cette app et cette version. */
    fun visibilite(declarees: Set<String>, versionCode: Long, play: ListesPlay?): Visibilite {
        if (play == null) return Visibilite.NON_VERIFIEE
        if (play.versionCode != versionCode) return Visibilite.NON_VERIFIEE
        val ok = play.toutes.containsAll(play.principale) && declarees.containsAll(play.toutes)
        return if (ok) Visibilite.CONCORDANTE else Visibilite.CONTRADICTOIRE
    }

    fun niveauApp(permissions: List<PermissionDeclaree>, versionCode: Long, r: ReglesNiveaux, play: ListesPlay?): NiveauApp {
        val noms = permissions.map { it.nom }.toSet()
        val vis = visibilite(noms, versionCode, play)
        val res = permissions.distinctBy { it.nom }.map { niveauPermission(it, r, play, vis) }
        var max: Niveau? = res.mapNotNull { it.niveau }.maxByOrNull { it.ordinal }
        // A1 pour l'app entière : liste principale EXACTEMENT égale aux permissions déclarées.
        if (max == Niveau.A1 && (play == null || play.principale != noms)) max = null
        val compte = HashMap<Niveau, Int?>()
        for (n in Niveau.values()) {
            compte[n] = if ((n == Niveau.A1 || n == Niveau.A2) && vis != Visibilite.CONCORDANTE) null
            else res.count { it.niveau == n }
        }
        return NiveauApp(max, res, vis, compte, res.count { it.motif == "aucune_regle" },
            res.count { it.descriptionIndisponible && it.niveau == null }, r.version)
    }

    /** Ordre d'affichage : A5 → A1, puis indéterminées ; puis nom (français, sans accents), puis paquet. */
    fun comparateur(): Comparator<Triple<Niveau?, String, String>> {
        val c = Collator.getInstance(Locale.CANADA_FRENCH).apply { strength = Collator.PRIMARY }
        return Comparator { a, b ->
            val na = a.first?.ordinal ?: -1
            val nb = b.first?.ordinal ?: -1
            if (na != nb) nb.compareTo(na)
            else c.compare(a.second, b.second).takeIf { it != 0 } ?: a.third.compareTo(b.third)
        }
    }
}

/** Les trois catégories de l'ancienne AIV (règle par UID et préinstallation). */
enum class CategorieApp { ANDROID, SYSTEME, UTILISATEUR }

object CategoriesApps {
    /** UID d'application le plus bas (Process.FIRST_APPLICATION_UID) : en dessous, UID réservé. */
    const val PREMIER_UID_APP = 10000
    const val UIDS_PAR_UTILISATEUR = 100000

    fun categorie(uid: Int?, paquetsMemeUid: Int, systeme: Boolean, systemeMisAJour: Boolean): CategorieApp = when {
        uid == null || uid < 0 || uid % UIDS_PAR_UTILISATEUR < PREMIER_UID_APP || paquetsMemeUid != 1 -> CategorieApp.ANDROID
        systeme || systemeMisAJour -> CategorieApp.SYSTEME
        else -> CategorieApp.UTILISATEUR
    }
}
