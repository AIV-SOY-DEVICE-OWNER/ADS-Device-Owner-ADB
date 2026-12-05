package com.jaivu.porte

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/**
 * JSON et textes « à la Python » : la porte d'origine juge avec `json.loads`, `len()`, `str.strip()`,
 * `str.isprintable()`, `base64.b64decode(validate=True)` et signe `json.dumps(sort_keys=True,
 * separators=(",", ":"), ensure_ascii=False)`. Le moindre écart changerait une décision ou une
 * signature : tout est refait ici à l'identique, sans aucune dépendance.
 *
 * Modèle des valeurs : null, Boolean, Long (ou BigInteger s'il ne tient pas), Flottant,
 * String, LinkedHashMap<String, Any?> (ordre d'arrivée gardé), List<Any?>.
 */
class Flottant(val texte: String) {
    override fun equals(other: Any?) = other is Flottant && other.texte == texte
    override fun hashCode() = texte.hashCode()
    override fun toString() = texte
}

class ErreurJson(message: String) : Exception(message)

object Json {
    /** Python 3.11+ refuse les entiers de plus de 4300 chiffres (int_max_str_digits). */
    private const val CHIFFRES_MAX = 4300

    /**
     * `strict` = la porte : clé en double et NaN/Infinity refusés (object_pairs_hook, parse_constant).
     * Sinon = `json.loads` tout court : la dernière valeur d'une clé l'emporte, NaN/Infinity acceptés.
     */
    fun lire(texte: String, strict: Boolean, profondeurMax: Int): Any? =
        Lecteur(texte, strict, profondeurMax).tout()

    /** `bytes.decode("utf-8")` strict (rien n'est remplacé en silence). */
    fun utf8(octets: ByteArray): String {
        val d = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try { d.decode(ByteBuffer.wrap(octets)).toString() } catch (e: CharacterCodingException) {
            throw ErreurJson("utf8_invalide")
        }
    }

    /** `str.encode("utf-8")` : lève si un substitut (surrogate) est seul. */
    fun versUtf8(s: String): ByteArray {
        if (!encodable(s)) throw ErreurJson("substitut_seul")
        return s.toByteArray(Charsets.UTF_8)
    }

    /** Vrai si `s.encode("utf-8")` réussirait en Python (aucun substitut isolé). */
    fun encodable(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length || !Character.isLowSurrogate(s[i + 1])) return false
                i += 2; continue
            }
            if (Character.isLowSurrogate(c)) return false
            i++
        }
        return true
    }

    // ------------------------------------------------------------------ écriture
    /** `json.dumps(v, sort_keys=True, separators=(",", ":"), ensure_ascii=False)`. */
    fun canonique(v: Any?): String = StringBuilder().also { ecrire(it, v, true, ",", ":") }.toString()

    fun canoniqueOctets(v: Any?): ByteArray = versUtf8(canonique(v))

    /** `json.dumps(v, ensure_ascii=False)` : séparateurs « , » et « : », ordre d'arrivée. */
    fun parDefaut(v: Any?): String = StringBuilder().also { ecrire(it, v, false, ", ", ": ") }.toString()

    private fun ecrire(sb: StringBuilder, v: Any?, trier: Boolean, sepI: String, sepC: String) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (v) "true" else "false")
            is Long -> sb.append(v.toString())
            is Int -> sb.append(v.toString())
            is BigInteger -> sb.append(v.toString())
            is Flottant -> throw ErreurJson("flottant_non_encodable")
            is String -> chaine(sb, v)
            is Map<*, *> -> {
                sb.append('{')
                val cles = v.keys.map { it as? String ?: throw ErreurJson("cle_non_texte") }
                val ordre = if (trier) cles.sortedWith(ParPointDeCode) else cles
                ordre.forEachIndexed { i, k ->
                    if (i > 0) sb.append(sepI)
                    chaine(sb, k); sb.append(sepC); ecrire(sb, v[k], trier, sepI, sepC)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                v.forEachIndexed { i, x -> if (i > 0) sb.append(sepI); ecrire(sb, x, trier, sepI, sepC) }
                sb.append(']')
            }
            else -> throw ErreurJson("type_inconnu")
        }
    }

    private fun chaine(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000c' -> sb.append("\\f")
                else -> if (c < ' ') {
                    sb.append("\\u")
                    val h = Integer.toHexString(c.code)
                    repeat(4 - h.length) { sb.append('0') }
                    sb.append(h)
                } else sb.append(c)
            }
        }
        sb.append('"')
    }

    // ------------------------------------------------------------------ lecture
    private class Lecteur(val s: String, val strict: Boolean, val profondeurMax: Int) {
        var i = 0

        fun tout(): Any? {
            if (s.startsWith("﻿")) throw ErreurJson("bom")
            blancs()
            val v = valeur(0)
            blancs()
            if (i != s.length) throw ErreurJson("donnees_en_trop")
            return v
        }

        fun blancs() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        fun valeur(prof: Int): Any? {
            if (i >= s.length) throw ErreurJson("fin_inattendue")
            return when (val c = s[i]) {
                '{' -> objet(prof + 1)
                '[' -> liste(prof + 1)
                '"' -> { i++; chaine() }
                'n' -> mot("null", null)
                't' -> mot("true", true)
                'f' -> mot("false", false)
                'N' -> constante("NaN")
                'I' -> constante("Infinity")
                '-' -> if (s.startsWith("-Infinity", i)) constante("-Infinity") else nombre()
                else -> if (c in '0'..'9') nombre() else throw ErreurJson("valeur_attendue")
            }
        }

        fun mot(m: String, v: Any?): Any? {
            if (!s.startsWith(m, i)) throw ErreurJson("valeur_attendue")
            i += m.length
            return v
        }

        fun constante(m: String): Any? {
            if (!s.startsWith(m, i)) throw ErreurJson("valeur_attendue")
            if (strict) throw ErreurJson("constante_interdite")
            i += m.length
            return Flottant(m)
        }

        fun nombre(): Any? {
            val debut = i
            if (s[i] == '-') i++
            if (i >= s.length || s[i] !in '0'..'9') throw ErreurJson("nombre")
            if (s[i] == '0') i++ else while (i < s.length && s[i] in '0'..'9') i++
            var entier = true
            if (i + 1 < s.length && s[i] == '.' && s[i + 1] in '0'..'9') {
                entier = false; i++
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                var j = i + 1
                if (j < s.length && (s[j] == '+' || s[j] == '-')) j++
                if (j < s.length && s[j] in '0'..'9') {
                    entier = false
                    i = j
                    while (i < s.length && s[i] in '0'..'9') i++
                }
            }
            val t = s.substring(debut, i)
            if (!entier) return Flottant(t)
            val chiffres = if (t.startsWith("-")) t.length - 1 else t.length
            if (chiffres > CHIFFRES_MAX) throw ErreurJson("entier_trop_long")
            return t.toLongOrNull() ?: BigInteger(t)
        }

        fun chaine(): String {
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw ErreurJson("chaine_non_fermee")
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (i >= s.length) throw ErreurJson("echappement")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000c'); 'n' -> sb.append('\n')
                            'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw ErreurJson("echappement")
                                var v = 0
                                for (k in 0 until 4) {
                                    val d = Character.digit(s[i + k], 16)
                                    if (d < 0 || s[i + k].code > 0x7F) throw ErreurJson("echappement")
                                    v = v * 16 + d
                                }
                                i += 4
                                sb.append(v.toChar())
                            }
                            else -> throw ErreurJson("echappement:$e")
                        }
                    }
                    c < ' ' -> throw ErreurJson("caractere_de_controle")
                    else -> sb.append(c)
                }
            }
        }

        fun objet(prof: Int): Any? {
            if (prof > profondeurMax) throw ErreurJson("trop_profond")
            i++ // {
            val m = LinkedHashMap<String, Any?>()
            blancs()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                blancs()
                if (i >= s.length || s[i] != '"') throw ErreurJson("cle_attendue")
                i++
                val k = chaine()
                blancs()
                if (i >= s.length || s[i] != ':') throw ErreurJson("deux_points")
                i++
                blancs()
                val v = valeur(prof)
                if (m.containsKey(k) && strict) throw ErreurJson("cle_en_double")
                m[k] = v
                blancs()
                if (i >= s.length) throw ErreurJson("objet_non_ferme")
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return m }
                throw ErreurJson("virgule_attendue")
            }
        }

        fun liste(prof: Int): Any? {
            if (prof > profondeurMax) throw ErreurJson("trop_profond")
            i++ // [
            val l = ArrayList<Any?>()
            blancs()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                blancs()
                l.add(valeur(prof))
                blancs()
                if (i >= s.length) throw ErreurJson("liste_non_fermee")
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return l }
                throw ErreurJson("virgule_attendue")
            }
        }
    }
}

/** L'ordre de `sorted()` en Python : par point de code, pas par unité UTF-16. */
object ParPointDeCode : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            val ca = a.codePointAt(i); val cb = b.codePointAt(j)
            if (ca != cb) return ca.compareTo(cb)
            i += Character.charCount(ca); j += Character.charCount(cb)
        }
        return (a.length - i).compareTo(b.length - j)
    }
}

/** Les petits outils de texte de Python, à l'identique. */
object Py {
    /** `len(s)` : en points de code. */
    fun len(s: String): Int = s.codePointCount(0, s.length)

    fun estEspace(cp: Int): Boolean = java.util.Arrays.binarySearch(UnicodePython.ESPACES, cp) >= 0

    /** `s.strip()`. */
    fun strip(s: String): String {
        var debut = 0; var fin = s.length
        while (debut < fin) { val c = s.codePointAt(debut); if (!estEspace(c)) break; debut += Character.charCount(c) }
        while (fin > debut) { val c = s.codePointBefore(fin); if (!estEspace(c)) break; fin -= Character.charCount(c) }
        return s.substring(debut, fin)
    }

    private fun imprimable(cp: Int): Boolean {
        val t = UnicodePython.NON_IMPRIMABLES
        var bas = 0; var haut = t.size / 2 - 1
        while (bas <= haut) {
            val m = (bas + haut) ushr 1
            when {
                cp < t[2 * m] -> haut = m - 1
                cp > t[2 * m + 1] -> bas = m + 1
                else -> return false
            }
        }
        return true
    }

    /** `s.isprintable()` (vrai pour la chaîne vide, comme Python). */
    fun isprintable(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s.codePointAt(i)
            if (!imprimable(c)) return false
            i += Character.charCount(c)
        }
        return true
    }

    private val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /** `base64.b64decode(s, validate=True)` ; null là où Python lève binascii.Error. */
    fun b64decode(s: String): ByteArray? {
        var d = 0
        while (d < s.length && ALPHABET.indexOf(s[d]) >= 0) d++
        var p = 0
        while (d + p < s.length && s[d + p] == '=') p++
        if (d + p != s.length || p > 2) return null
        if (d % 4 == 1) return null
        if (p == 0 && d % 4 != 0) return null
        if (p > 0 && (d == 0 || (d + p) % 4 != 0)) return null
        val sortie = java.io.ByteArrayOutputStream(d * 3 / 4)
        var acc = 0; var bits = 0
        for (k in 0 until d) {
            acc = (acc shl 6) or ALPHABET.indexOf(s[k]); bits += 6
            if (bits >= 8) { bits -= 8; sortie.write((acc shr bits) and 0xFF) }
        }
        return sortie.toByteArray()
    }

    fun b64encode(b: ByteArray): String = java.util.Base64.getEncoder().encodeToString(b)

    fun sha256hex(b: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(b))

    fun hex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) { val v = x.toInt() and 0xFF; sb.append("0123456789abcdef"[v shr 4]); sb.append("0123456789abcdef"[v and 15]) }
        return sb.toString()
    }

    /** `type(x) is int` : un entier JSON, pas un booléen, pas un flottant. */
    fun estEntier(x: Any?): Boolean = x is Long || x is BigInteger

    /** L'entier s'il tient dans [min, max), sinon null (BigInteger : toujours hors borne ici). */
    fun entierDans(x: Any?, min: Long, maxExclu: Long): Long? =
        if (x is Long && x >= min && x < maxExclu) x else null
}
