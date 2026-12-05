// OutilsEpreuve.kt — le harnais minimal des épreuves, sans JUnit.
//
// POURQUOI PAS JUNIT
// JUnit est sous Eclipse Public License : hors du périmètre de licences du produit
// (Apache-2.0 / MIT / BSD seulement). On écrit donc un harnais de cent lignes, et les
// épreuves sont des objets lançables par `java`. C'est le modèle du poste
// `navigateur-profond`, repris ici.
//
// DEUX FAÇONS DE LANCER, ET LAQUELLE COMPTE
//   * `java -cp <jar> com.jaivu.aiv.verif.Verif` — TOUS les groupes, avec un bilan
//     global. C'est ce que fait `verif/lancer-verif.sh`.
//   * `java -cp <jar> com.jaivu.aiv.verif.EpreuveXxx` — un seul groupe, pour déboguer.
//
// COMMENT UN ÉCHEC EST SIGNALÉ
// `bilan()` imprime le bilan du groupe et, s'il y a au moins un échec, LÈVE
// [EchecEpreuve]. Deux conséquences, toutes deux voulues :
//   * lancé seul, le groupe sort en code ≠ 0 (exception non attrapée) ;
//   * lancé par [Verif], l'échec est attrapé groupe par groupe : les groupes suivants
//     tournent quand même, et le bilan global les compte tous. Un premier échec ne doit
//     jamais cacher les suivants.
//
// Les méthodes `main` des groupes gardent la forme habituelle (`val code = h.bilan();
// if (code != 0) exitProcess(code)`) : la branche `exitProcess` n'est jamais atteinte
// puisque `bilan` lève. Elle est conservée pour que le code se lise comme une épreuve
// ordinaire, et pour qu'un futur passage qui rendrait `bilan` non levant ne casse pas le
// contrat.
package com.jaivu.aiv.verif

/** Échec d'un groupe d'épreuves. Porte le détail, jamais une donnée du produit. */
class EchecEpreuve(val groupe: String, val details: List<String>) :
    RuntimeException("épreuve en échec : $groupe (${details.size} écart(s))")

/** Bilan global, alimenté par chaque groupe. */
object BilanGlobal {

    private val groupes = ArrayList<String>()
    private val echecs = ArrayList<EchecEpreuve>()
    private var reussies = 0
    private var ignorees = 0

    /** Enregistre le bilan d'un groupe. */
    fun enregistrer(groupe: String, reussiesGroupe: Int, ignoreesGroupe: Int) {
        groupes.add(groupe)
        reussies += reussiesGroupe
        ignorees += ignoreesGroupe
    }

    /** Enregistre l'échec d'un groupe. */
    fun enregistrerEchec(echec: EchecEpreuve) {
        echecs.add(echec)
    }

    /** Nombre de groupes exécutés. */
    fun groupes(): Int = groupes.size

    /** Nombre de vérifications réussies. */
    fun reussites(): Int = reussies

    /** Nombre d'épreuves explicitement ignorées (avec motif). */
    fun ignoreesTotal(): Int = ignorees

    /** Échecs, par groupe. */
    fun echecs(): List<EchecEpreuve> = echecs.toList()

    /** Code de sortie : 0 seulement si aucun échec ET au moins une vérification. */
    fun code(): Int = when {
        echecs.isNotEmpty() -> 1
        reussies == 0 && ignorees == 0 -> 1
        else -> 0
    }
}

/** Harnais d'épreuves : compte, affiche, et décide du sort du groupe. */
class Harnais(private val groupe: String) {

    private var reussies = 0
    private var echouees = 0
    private var ignorees = 0
    private val echecs = ArrayList<String>()

    /** Vérifie une condition. */
    fun verifier(nom: String, condition: Boolean, detail: String = "") {
        if (condition) {
            reussies++
        } else {
            echouees++
            echecs.add(if (detail.isEmpty()) nom else "$nom — $detail")
        }
    }

    /** Vérifie une égalité, en affichant les deux valeurs si elles diffèrent. */
    fun egal(nom: String, attendu: Any?, observe: Any?) {
        if (attendu == observe) {
            reussies++
        } else {
            echouees++
            echecs.add("$nom — attendu `$attendu`, observé `$observe`")
        }
    }

    /** Vérifie qu'une valeur est nulle. */
    fun nul(nom: String, valeur: Any?) {
        if (valeur == null) reussies++ else {
            echouees++
            echecs.add("$nom — attendu null, observé `$valeur`")
        }
    }

    /** Vérifie qu'une valeur n'est pas nulle. */
    fun nonNul(nom: String, valeur: Any?) {
        if (valeur != null) reussies++ else {
            echouees++
            echecs.add("$nom — attendu non null, observé null")
        }
    }

    /** Marque une épreuve comme non exécutable ici, avec son motif. */
    fun ignorer(nom: String, motif: String) {
        ignorees++
        println("  IGNORÉ  $nom ($motif)")
    }

    /**
     * Affiche le bilan du groupe. Rend 0 en cas de succès, et LÈVE [EchecEpreuve] en cas
     * d'échec : c'est ce qui permet à [Verif] de poursuivre les groupes suivants.
     */
    fun bilan(): Int {
        println()
        println("== $groupe ==")
        println("  réussies : $reussies")
        println("  échouées : $echouees")
        println("  ignorées : $ignorees")
        BilanGlobal.enregistrer(groupe, reussies, ignorees)
        if (echecs.isNotEmpty()) {
            println()
            for (echec in echecs) println("  KO  $echec")
            val echec = EchecEpreuve(groupe, echecs.toList())
            BilanGlobal.enregistrerEchec(echec)
            throw echec
        }
        if (reussies == 0 && ignorees == 0) {
            val echec = EchecEpreuve(groupe, listOf("aucune épreuve exécutée : ce harnais ne prouve rien"))
            BilanGlobal.enregistrerEchec(echec)
            println("  KO  aucune épreuve exécutée : ce harnais ne prouve rien")
            throw echec
        }
        println("  OK")
        return 0
    }
}

/** Fabriques d'objets d'épreuve, déterministes et sans donnée réelle. */
object Epreuve {

    /** Digest factice déterministe (32 hexadécimaux) à partir d'un entier. */
    fun digestDe(graine: Int): String {
        val texte = graine.toString(16).padStart(8, '0')
        return (texte + texte + texte + texte).take(32)
    }

    /** Identifiant de démarrage factice (32 hexadécimaux). */
    fun demarrageDe(graine: Int): String {
        val texte = (graine * 7 + 1).toString(16).padStart(8, '0')
        return (texte + texte.reversed() + texte + texte).take(32)
    }

    /** Heure murale plausible (2026-11-14T14:02:11.481Z). */
    const val HEURE_2026_11_14 = 1_763_133_731_481L

    /** Borne basse de l'heure murale (2020-01-01). */
    const val HEURE_MIN = 1_577_836_800_000L

    /** Borne haute de l'heure murale (2100-01-01). */
    const val HEURE_MAX = 4_102_444_800_000L
}