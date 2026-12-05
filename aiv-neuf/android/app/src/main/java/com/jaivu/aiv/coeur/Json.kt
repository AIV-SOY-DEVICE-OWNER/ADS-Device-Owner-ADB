// Json.kt — un lecteur/écrivain JSON minuscule, PUR, borné, sans dépendance.
//
// Pourquoi écrire ce fichier au lieu d'utiliser org.json
// ------------------------------------------------------
// `org.json` vit dans le framework Android : l'importer rendrait le noyau
// inutilisable hors d'un téléphone, donc invérifiable par `kotlinc` sur une
// machine de rédaction. Or c'est précisément ce que ce poste veut : un noyau
// qu'on peut prouver ailleurs que sur l'appareil.
//
// Ce que ce fichier accepte, et ce qu'il refuse (décidé, pas subi)
// ---------------------------------------------------------------
//   * profondeur maximale 32 : un JSON de 10 000 niveaux est un vecteur de
//     saturation de pile, pas un réglage ;
//   * longueur maximale 1 Mio : au-delà, ce n'est pas un document de
//     configuration ni un événement ;
//   * nombres : uniquement une forme décimale simple (pas de NaN, pas
//     d'infini, pas d'exposant exotique non géré) ;
//   * chaînes : échappements `\" \\ \/ \b \f \n \r \t \uXXXX`, et refus de tout
//     caractère de contrôle non échappé (même règle que la RFC 8259).
//
// Ce fichier n'écrit JAMAIS de valeur personnelle : il ne fait que sérialiser
// ce qu'on lui donne, et c'est le catalogue de champs (`CleDonnees`) qui décide
// de ce qui a le droit d'exister.
package com.jaivu.aiv.coeur

import kotlin.math.abs
import kotlin.math.floor

/** Une valeur JSON. Les objets conservent l'ordre d'insertion (LinkedHashMap). */
sealed class ValeurJson {

    /** Chaîne. */
    data class Texte(val valeur: String) : ValeurJson()

    /** Nombre (toujours stocké en `Double`, comme JSON le définit). */
    data class Nombre(val valeur: Double) : ValeurJson()

    /** Booléen. */
    data class Booleen(val valeur: Boolean) : ValeurJson()

    /** `null`. */
    object Nul : ValeurJson()

    /** Tableau. */
    data class Liste(val elements: List<ValeurJson>) : ValeurJson()

    /** Objet. */
    data class Objet(val champs: Map<String, ValeurJson>) : ValeurJson()

    /** Rend la chaîne, ou null si ce n'est pas une chaîne. */
    fun enTexte(): String? = (this as? Texte)?.valeur

    /**
     * Rend l'entier, ou null. Refuse un décimal, un NaN, un infini, et tout ce
     * qui dépasse la précision exacte d'un `Double` (2^53) : au-delà, la valeur
     * lue ne serait plus celle écrite.
     */
    fun enEntier(): Long? {
        val n = (this as? Nombre)?.valeur ?: return null
        if (n.isNaN() || n.isInfinite()) return null
        if (n != floor(n)) return null
        if (abs(n) > 9.0e15) return null
        return n.toLong()
    }

    /** Rend le booléen, ou null. */
    fun enBooleen(): Boolean? = (this as? Booleen)?.valeur

    /** Rend le tableau, ou null. */
    fun enListe(): List<ValeurJson>? = (this as? Liste)?.elements

    /** Rend l'objet, ou null. */
    fun enObjet(): Map<String, ValeurJson>? = (this as? Objet)?.champs
}

/**
 * Accès typé et BORNÉ à un objet JSON.
 *
 * Toutes les méthodes rendent `null` quand la clé est absente **ou** du mauvais
 * type : l'appelant ne peut pas confondre « absent » et « zéro ». C'est la règle
 * qui empêche un fichier de configuration muet de produire des valeurs par
 * défaut invisibles.
 */
class ObjetJson(val champs: Map<String, ValeurJson>) {

    /** Vrai si la clé existe, quelle que soit sa valeur. */
    fun contient(cle: String): Boolean = champs.containsKey(cle)

    /** Chaîne, ou null. */
    fun texte(cle: String): String? = champs[cle]?.enTexte()

    /** Entier, ou null. */
    fun entier(cle: String): Long? = champs[cle]?.enEntier()

    /** Booléen, ou null. */
    fun booleen(cle: String): Boolean? = champs[cle]?.enBooleen()

    /** Tableau, ou null. */
    fun liste(cle: String): List<ValeurJson>? = champs[cle]?.enListe()

    /** Objet imbriqué, ou null. */
    fun objet(cle: String): ObjetJson? = champs[cle]?.enObjet()?.let { ObjetJson(it) }

    /** Liste de chaînes, ou null dès qu'un élément n'est pas une chaîne. */
    fun listeTextes(cle: String): List<String>? {
        val elements = liste(cle) ?: return null
        val sortie = ArrayList<String>(elements.size)
        for (element in elements) {
            sortie.add(element.enTexte() ?: return null)
        }
        return sortie
    }

    /** Liste d'entiers, ou null dès qu'un élément n'est pas un entier. */
    fun listeEntiers(cle: String): List<Long>? {
        val elements = liste(cle) ?: return null
        val sortie = ArrayList<Long>(elements.size)
        for (element in elements) {
            sortie.add(element.enEntier() ?: return null)
        }
        return sortie
    }
}

/** Lecteur et écrivain JSON. Aucune dépendance, aucune E/S. */
object Json {

    /** Profondeur maximale d'imbrication acceptée. */
    const val PROFONDEUR_MAX = 32

    /** Longueur maximale d'un document accepté (octets UTF-8 approximés par les caractères). */
    const val LONGUEUR_MAX = 1_048_576

    /** Analyse un document. Rend la valeur racine, ou null si le document est refusé. */
    fun analyser(texte: String?): ValeurJson? {
        if (texte == null) return null
        if (texte.isEmpty() || texte.length > LONGUEUR_MAX) return null
        val tampon = Tampon(texte)
        tampon.sauterEspaces()
        val racine = lireValeur(tampon, 0) ?: return null
        tampon.sauterEspaces()
        if (!tampon.fin()) return null
        return racine
    }

    /** Analyse un document qui doit être un objet. */
    fun analyserObjet(texte: String?): ObjetJson? =
        (analyser(texte) as? ValeurJson.Objet)?.let { ObjetJson(it.champs) }

    /** Écrit une valeur en JSON compact (aucun espace superflu). */
    fun ecrire(valeur: ValeurJson): String {
        val sortie = StringBuilder(256)
        ecrireDans(sortie, valeur)
        return sortie.toString()
    }

    /** Échappe et entoure une chaîne de guillemets. */
    fun chaine(valeur: String): String {
        val sortie = StringBuilder(valeur.length + 2)
        ecrireChaine(sortie, valeur)
        return sortie.toString()
    }

    // ------------------------------------------------------------------ interne

    private class Tampon(val texte: String) {
        var i: Int = 0

        fun fin(): Boolean = i >= texte.length

        fun courant(): Char = texte[i]

        fun sauterEspaces() {
            while (i < texte.length) {
                val c = texte[i]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++ else break
            }
        }
    }

    private fun lireValeur(t: Tampon, profondeur: Int): ValeurJson? {
        if (profondeur > PROFONDEUR_MAX) return null
        if (t.fin()) return null
        return when (t.courant()) {
            '{' -> lireObjet(t, profondeur)
            '[' -> lireListe(t, profondeur)
            '"' -> lireChaine(t)?.let { ValeurJson.Texte(it) }
            't' -> if (t.texte.startsWith("true", t.i)) { t.i += 4; ValeurJson.Booleen(true) } else null
            'f' -> if (t.texte.startsWith("false", t.i)) { t.i += 5; ValeurJson.Booleen(false) } else null
            'n' -> if (t.texte.startsWith("null", t.i)) { t.i += 4; ValeurJson.Nul } else null
            else -> lireNombre(t)
        }
    }

    private fun lireObjet(t: Tampon, profondeur: Int): ValeurJson? {
        t.i++ // '{'
        val champs = LinkedHashMap<String, ValeurJson>()
        t.sauterEspaces()
        if (!t.fin() && t.courant() == '}') {
            t.i++
            return ValeurJson.Objet(champs)
        }
        while (true) {
            t.sauterEspaces()
            if (t.fin() || t.courant() != '"') return null
            val cle = lireChaine(t) ?: return null
            t.sauterEspaces()
            if (t.fin() || t.courant() != ':') return null
            t.i++
            t.sauterEspaces()
            val valeur = lireValeur(t, profondeur + 1) ?: return null
            if (champs.containsKey(cle)) return null // une clé en double est un document ambigu
            champs[cle] = valeur
            t.sauterEspaces()
            if (t.fin()) return null
            when (t.courant()) {
                ',' -> t.i++
                '}' -> {
                    t.i++
                    return ValeurJson.Objet(champs)
                }
                else -> return null
            }
        }
    }

    private fun lireListe(t: Tampon, profondeur: Int): ValeurJson? {
        t.i++ // '['
        val elements = ArrayList<ValeurJson>()
        t.sauterEspaces()
        if (!t.fin() && t.courant() == ']') {
            t.i++
            return ValeurJson.Liste(elements)
        }
        while (true) {
            t.sauterEspaces()
            val valeur = lireValeur(t, profondeur + 1) ?: return null
            elements.add(valeur)
            if (elements.size > MAX_ELEMENTS) return null
            t.sauterEspaces()
            if (t.fin()) return null
            when (t.courant()) {
                ',' -> t.i++
                ']' -> {
                    t.i++
                    return ValeurJson.Liste(elements)
                }
                else -> return null
            }
        }
    }

    /** Nombre maximal d'éléments d'un tableau : un tableau plus grand est une anomalie. */
    private const val MAX_ELEMENTS = 4096

    private fun lireChaine(t: Tampon): String? {
        t.i++ // guillemet ouvrant
        val sortie = StringBuilder(32)
        while (true) {
            if (t.fin()) return null
            val c = t.courant()
            t.i++
            when {
                c == '"' -> return sortie.toString()
                c == '\\' -> {
                    if (t.fin()) return null
                    val e = t.courant()
                    t.i++
                    when (e) {
                        '"' -> sortie.append('"')
                        '\\' -> sortie.append('\\')
                        '/' -> sortie.append('/')
                        'b' -> sortie.append('\b')
                        'f' -> sortie.append('\u000C')
                        'n' -> sortie.append('\n')
                        'r' -> sortie.append('\r')
                        't' -> sortie.append('\t')
                        'u' -> {
                            if (t.i + 4 > t.texte.length) return null
                            val hex = t.texte.substring(t.i, t.i + 4)
                            val code = hex.toIntOrNull(16) ?: return null
                            t.i += 4
                            sortie.append(code.toChar())
                        }
                        else -> return null
                    }
                }
                c.code < 0x20 -> return null // caractère de contrôle non échappé : refusé
                else -> sortie.append(c)
            }
            if (sortie.length > LONGUEUR_MAX) return null
        }
    }

    private fun lireNombre(t: Tampon): ValeurJson? {
        val debut = t.i
        var signe = false
        var chiffres = 0
        var point = false
        var exposant = false
        while (!t.fin()) {
            val c = t.courant()
            when {
                c == '-' && t.i == debut -> signe = true
                c.isDigit() -> chiffres++
                c == '.' && !point && !exposant && chiffres > 0 -> point = true
                (c == 'e' || c == 'E') && !exposant && chiffres > 0 -> exposant = true
                c == '+' || c == '-' -> {
                    // un signe n'est licite qu'après l'exposant
                    if (!exposant || t.texte[t.i - 1] != 'e' && t.texte[t.i - 1] != 'E') {
                        return null
                    }
                }
                else -> break
            }
            t.i++
        }
        if (chiffres == 0) return null
        val brut = t.texte.substring(debut, t.i)
        val valeur = brut.toDoubleOrNull() ?: return null
        if (valeur.isNaN() || valeur.isInfinite()) return null
        if (signe && valeur == 0.0 && brut.startsWith("-0")) {
            // `-0` est un zéro négatif : on le ramène à 0 pour ne pas produire deux formes.
            return ValeurJson.Nombre(0.0)
        }
        return ValeurJson.Nombre(valeur)
    }

    private fun ecrireDans(sortie: StringBuilder, valeur: ValeurJson) {
        when (valeur) {
            is ValeurJson.Texte -> ecrireChaine(sortie, valeur.valeur)
            is ValeurJson.Nombre -> sortie.append(nombreEnTexte(valeur.valeur))
            is ValeurJson.Booleen -> sortie.append(if (valeur.valeur) "true" else "false")
            ValeurJson.Nul -> sortie.append("null")
            is ValeurJson.Liste -> {
                sortie.append('[')
                for ((index, element) in valeur.elements.withIndex()) {
                    if (index > 0) sortie.append(',')
                    ecrireDans(sortie, element)
                }
                sortie.append(']')
            }
            is ValeurJson.Objet -> {
                sortie.append('{')
                var premier = true
                for ((cle, sous) in valeur.champs) {
                    if (!premier) sortie.append(',')
                    premier = false
                    ecrireChaine(sortie, cle)
                    sortie.append(':')
                    ecrireDans(sortie, sous)
                }
                sortie.append('}')
            }
        }
    }

    private fun ecrireChaine(sortie: StringBuilder, valeur: String) {
        sortie.append('"')
        for (c in valeur) {
            when (c) {
                '"' -> sortie.append("\\\"")
                '\\' -> sortie.append("\\\\")
                '\n' -> sortie.append("\\n")
                '\r' -> sortie.append("\\r")
                '\t' -> sortie.append("\\t")
                '\u000C' -> sortie.append("\\f")
                '\b' -> sortie.append("\\b")
                else -> {
                    if (c.code < 0x20 || c.code == 0x7F) {
                        sortie.append("\\u")
                        val hex = Integer.toHexString(c.code)
                        for (k in hex.length until 4) sortie.append('0')
                        sortie.append(hex)
                    } else {
                        sortie.append(c)
                    }
                }
            }
        }
        sortie.append('"')
    }

    private fun nombreEnTexte(valeur: Double): String {
        if (valeur.isNaN() || valeur.isInfinite()) return "0"
        if (valeur == floor(valeur) && abs(valeur) <= 9.0e15) {
            return valeur.toLong().toString()
        }
        return valeur.toString()
    }
}