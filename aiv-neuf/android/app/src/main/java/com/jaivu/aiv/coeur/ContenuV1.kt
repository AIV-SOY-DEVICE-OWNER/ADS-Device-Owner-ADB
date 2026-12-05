// ContenuV1.kt — le format `contenu/1` du moteur de corrélation (lot 2, 26 nov. 2026).
//
// CE QUE FAIT CE FICHIER
// Un événement = un objet `contenu/1`, écrit UNE fois, sur UNE ligne canonique. Ce fichier
// porte : le catalogue fermé des champs (par type d'événement), le validateur, la forme
// canonique, l'empreinte `contenu_sha256` et le tirage de `alea`.
// Plan : rapports/plan-moteur/MOTEUR-CORRELATION-v1, parties 2, 3 et 4.
//
// RÈGLES TENUES ICI
//   * Catalogue FERMÉ : un champ inconnu, un type faux ou une valeur hors forme refuse TOUT
//     l'événement. Un refus porte un CODE et un NOM de champ, jamais une valeur.
//   * `null` = non observé. `0` = mesuré zéro. Entiers 64 bits seulement, pas de virgule.
//   * Aucun texte d'écran : seuls passent des noms de paquet, hôtes, IP, classes Android,
//     libellés d'ensembles fermés et identifiants hexadécimaux.
//   * Octets hachés = la ligne canonique telle qu'elle est stockée (même règle que
//     jaivu-acte) : JSON, UTF-8, clés triées par point de code, `,` et `:` sans espace, pas
//     d'échappement des lettres accentuées, une ligne, sans `\n` final. Une ligne n'est
//     acceptée que si `canonique(analyser(ligne)) == ligne`.
//   * `alea` (128 bits) est DANS les octets hachés.
//   * Q1 (Erick, 26 nov.) = sceau PAR BLOC : aucun champ de signature dans le contenu.
//
// VALEUR_ID
// Le code porte les NOMS (champs, libellés fermés), les FORMES et les plafonds absolus.
// Les bornes réglables (longueurs, tailles de liste, taille de ligne, cibles mesurées)
// vivent dans `assets/config.json`, objet `contenu_v1`. Bloc absent ou invalide :
// [LecteurBornesContenu] rend null, et sans bornes rien ne peut être validé.
//
// JUMEAU
// `aiv-neuf/verif/contenu/contenu_v1.py` refait les mêmes contrôles dans le même ordre, et
// `vecteurs.json` fige les lignes acceptées, les lignes refusées et leur code.
// Toute modification du catalogue ici se fait AUSSI dans le jumeau (l'épreuve Python compare
// les deux tables en lisant ce fichier).
//
// CE FICHIER EST PUR : aucun import Android.
package com.jaivu.aiv.coeur

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom

/** Codes de refus d'un `contenu/1`. Catalogue FERMÉ : jamais un message libre. */
enum class RefusContenu {
    /** Pas de l'UTF-8, pas du JSON strict, entier hors 64 bits, nombre à virgule, trop profond. */
    ILLISIBLE,

    /** Ligne plus longue que `contenu_max_octets`. */
    TROP_GROS,

    /** La ligne n'est pas sa propre forme canonique. */
    NON_CANONIQUE,

    /** Un champ qui n'est pas au catalogue (pour ce type d'événement). */
    CHAMP_INCONNU,

    /** Un champ du catalogue manque. */
    CHAMP_ABSENT,

    /** La valeur n'a pas le type JSON attendu. */
    TYPE_FAUX,

    /** `null` là où le catalogue l'interdit. */
    NUL_INTERDIT,

    /** La valeur n'a pas la forme attendue (motif, ensemble fermé, intervalle). */
    HORS_FORME,

    /** Une liste dépasse sa borne de config. */
    LISTE_TROP_LONGUE,

    /** Deux champs se contredisent (règles des parties 2 et 3). */
    INCOHERENT
}

/** Arrêt interne du validateur : un code et un nom de champ, jamais une valeur. */
class ArretContenu(val code: RefusContenu, val champ: String) : Exception(code.name + "@" + champ)

/** Résultat : soit un contenu accepté, soit un refus. Jamais les deux. */
sealed class ResultatContenu {

    /** Contenu accepté. */
    class Ok(val contenu: ContenuV1) : ResultatContenu()

    /** Refus : `CODE@champ`, sans aucune valeur. */
    data class Refus(val code: RefusContenu, val champ: String) : ResultatContenu() {
        fun resume(): String = code.name + "@" + champ
    }
}

/**
 * Plafonds ABSOLUS et contrats de format. Ce ne sont pas des réglages : le fichier de config
 * choisit ENTRE ces limites (même principe que [BornesAiv]).
 */
object PlafondsContenu {
    /** Version du format : contrat, exigé à l'identique dans chaque ligne et dans la config. */
    const val SCHEMA = "contenu/1"

    /** Nom de l'objet des bornes dans `config.json`. */
    const val CONFIG_CLE = "contenu_v1"

    /** Taille d'une ligne : jamais au-delà de 65 535 octets (tuiles C2SP, partie 4). */
    const val OCTETS_PLANCHER = 1_024L
    const val OCTETS_PLAFOND = 65_535L

    /** Profondeur JSON : objet > liste > objet (traqueurs) = 3 au moins. */
    const val PROFONDEUR_MIN = 3L
    const val PROFONDEUR_PLAFOND = 8L

    /** Longueur d'un texte et taille d'une liste : plafonds des bornes de config. */
    const val TEXTE_PLAFOND = 1_024L
    const val LISTE_PLAFOND = 64L
    const val SANS_POINT_PLAFOND = 8

    /** Formes numériques. */
    const val PORT_MAX = 65_535L
    const val POURCENT_MAX = 100L
    const val IPV6_MAX_CAR = 39

    /** `alea` : 128 bits. */
    const val ALEA_OCTETS = 16

    /** Noms de champ rendus quand le refus porte sur la ligne ou sur l'objet entier. */
    const val CHAMP_LIGNE = "ligne"
    const val CHAMP_RACINE = "contenu"
}

/** Bornes réglables, lues dans `config.json` (objet `contenu_v1`). */
data class BornesContenu(
    /** Taille maximale d'une ligne, en octets. */
    val contenuMaxOctets: Int,
    /** Taille médiane MESURÉE (cible indicative, pas une limite). */
    val contenuCibleOctets: Int,
    /** 99e centile MESURÉ (cible indicative, pas une limite). */
    val contenuCibleCentile99Octets: Int,
    /** Profondeur JSON maximale. */
    val profondeurMax: Int,
    val paquetMaxCar: Int,
    val hoteMaxCar: Int,
    val classeMaxCar: Int,
    val opMaxCar: Int,
    val permissionMaxCar: Int,
    val traqueursMax: Int,
    val causeSeqMax: Int,
    val transportsMax: Int,
    /** Nombre maximal d'adresses de résolveurs DNS dans `etat_reseau` (lot 4). */
    val resolveursMax: Int,
    /** Longueur maximale d'un code court (`etat_app`) (lot 4). */
    val codeMaxCar: Int,
    /** Noms de paquet réels sans point (ex. le paquet système d'Android). */
    val paquetsSansPoint: Set<String>
)

/** Lecteur des bornes. Rend null au moindre écart : repli fermé, rien n'est validé sans bornes. */
object LecteurBornesContenu {

    private const val CLE_SCHEMA = "schema"
    private const val CLE_SANS_POINT = "paquets_sans_point"
    private const val CLE_MAX = "contenu_max_octets"
    private const val CLE_CIBLE = "contenu_cible_octets"
    private const val CLE_CIBLE_99 = "contenu_cible_centile99_octets"
    private const val CLE_PROFONDEUR = "profondeur_max"
    private const val CLE_PAQUET = "paquet_max_car"
    private const val CLE_HOTE = "hote_max_car"
    private const val CLE_CLASSE = "classe_max_car"
    private const val CLE_OP = "op_max_car"
    private const val CLE_PERMISSION = "permission_max_car"
    private const val CLE_TRAQUEURS = "traqueurs_max"
    private const val CLE_CAUSE_SEQ = "cause_seq_max"
    private const val CLE_TRANSPORTS = "transports_max"
    private const val CLE_RESOLVEURS = "resolveurs_max"
    private const val CLE_CODE = "code_max_car"

    private val MOTIF_SANS_POINT = Regex("[a-z][a-z0-9_]*")

    /** Clé entière → (minimum absolu, maximum absolu). */
    private val CLES_ENTIERES: List<Triple<String, Long, Long>> = listOf(
        Triple(CLE_MAX, PlafondsContenu.OCTETS_PLANCHER, PlafondsContenu.OCTETS_PLAFOND),
        Triple(CLE_CIBLE, 1L, PlafondsContenu.OCTETS_PLAFOND),
        Triple(CLE_CIBLE_99, 1L, PlafondsContenu.OCTETS_PLAFOND),
        Triple(CLE_PROFONDEUR, PlafondsContenu.PROFONDEUR_MIN, PlafondsContenu.PROFONDEUR_PLAFOND),
        Triple(CLE_PAQUET, 1L, PlafondsContenu.TEXTE_PLAFOND),
        Triple(CLE_HOTE, 1L, PlafondsContenu.TEXTE_PLAFOND),
        Triple(CLE_CLASSE, 1L, PlafondsContenu.TEXTE_PLAFOND),
        Triple(CLE_OP, 1L, PlafondsContenu.TEXTE_PLAFOND),
        Triple(CLE_PERMISSION, 1L, PlafondsContenu.TEXTE_PLAFOND),
        Triple(CLE_TRAQUEURS, 1L, PlafondsContenu.LISTE_PLAFOND),
        Triple(CLE_CAUSE_SEQ, 1L, PlafondsContenu.LISTE_PLAFOND),
        Triple(CLE_TRANSPORTS, 1L, PlafondsContenu.LISTE_PLAFOND),
        Triple(CLE_RESOLVEURS, 1L, PlafondsContenu.LISTE_PLAFOND),
        Triple(CLE_CODE, 1L, PlafondsContenu.TEXTE_PLAFOND)
    )

    /** Lit l'objet `contenu_v1` du texte de `config.json`. */
    fun lire(texteConfig: String?): BornesContenu? {
        val racine = Json.analyserObjet(texteConfig) ?: return null
        val bloc = racine.objet(PlafondsContenu.CONFIG_CLE) ?: return null
        return construire(
            bloc.champs.keys,
            { cle -> bloc.texte(cle) },
            { cle -> bloc.entier(cle) },
            { cle -> bloc.listeTextes(cle) }
        )
    }

    /** Même lecture depuis un objet déjà analysé (les vecteurs portent leurs bornes). */
    fun depuisCarte(carte: Map<*, *>?): BornesContenu? {
        if (carte == null) return null
        val valeurs = HashMap<String, Any?>()
        for ((cle, valeur) in carte) {
            if (cle !is String) return null
            valeurs[cle] = valeur
        }
        return construire(
            valeurs.keys,
            { cle -> valeurs[cle] as? String },
            { cle -> entierDe(valeurs[cle]) },
            { cle -> textesDe(valeurs[cle]) }
        )
    }

    private fun entierDe(v: Any?): Long? = when (v) {
        is Long -> v
        is Int -> v.toLong()
        else -> null
    }

    private fun textesDe(v: Any?): List<String>? {
        val liste = v as? List<*> ?: return null
        val sortie = ArrayList<String>(liste.size)
        for (x in liste) {
            val s = x as? String ?: return null
            sortie.add(s)
        }
        return sortie
    }

    private fun construire(
        cles: Set<String>,
        texte: (String) -> String?,
        entier: (String) -> Long?,
        textes: (String) -> List<String>?
    ): BornesContenu? {
        // Liste fermée de clés : une clé en trop ou en moins refuse tout le bloc.
        // Une clé qui commence par « _ » est un commentaire.
        val attendues = HashSet<String>()
        attendues.add(CLE_SCHEMA)
        attendues.add(CLE_SANS_POINT)
        for (c in CLES_ENTIERES) attendues.add(c.first)
        val presentes = HashSet<String>()
        for (cle in cles) {
            if (!cle.startsWith("_")) presentes.add(cle)
        }
        if (presentes != attendues) return null
        if (texte(CLE_SCHEMA) != PlafondsContenu.SCHEMA) return null

        val lus = HashMap<String, Int>()
        for (c in CLES_ENTIERES) {
            val v = entier(c.first) ?: return null
            if (v < c.second || v > c.third) return null
            lus[c.first] = v.toInt()
        }
        val max = lus.getValue(CLE_MAX)
        val cible = lus.getValue(CLE_CIBLE)
        val cible99 = lus.getValue(CLE_CIBLE_99)
        if (cible > cible99 || cible99 > max) return null
        val paquetMax = lus.getValue(CLE_PAQUET)

        val sansPoint = textes(CLE_SANS_POINT) ?: return null
        if (sansPoint.size > PlafondsContenu.SANS_POINT_PLAFOND) return null
        val ensemble = LinkedHashSet<String>()
        for (p in sansPoint) {
            if (p.length > paquetMax || !MOTIF_SANS_POINT.matches(p)) return null
            if (!ensemble.add(p)) return null
        }
        return BornesContenu(
            contenuMaxOctets = max,
            contenuCibleOctets = cible,
            contenuCibleCentile99Octets = cible99,
            profondeurMax = lus.getValue(CLE_PROFONDEUR),
            paquetMaxCar = paquetMax,
            hoteMaxCar = lus.getValue(CLE_HOTE),
            classeMaxCar = lus.getValue(CLE_CLASSE),
            opMaxCar = lus.getValue(CLE_OP),
            permissionMaxCar = lus.getValue(CLE_PERMISSION),
            traqueursMax = lus.getValue(CLE_TRAQUEURS),
            causeSeqMax = lus.getValue(CLE_CAUSE_SEQ),
            transportsMax = lus.getValue(CLE_TRANSPORTS),
            resolveursMax = lus.getValue(CLE_RESOLVEURS),
            codeMaxCar = lus.getValue(CLE_CODE),
            paquetsSansPoint = ensemble
        )
    }
}

/**
 * JSON canonique, identique à Python `json.dumps(v, sort_keys=True, separators=(",", ":"),
 * ensure_ascii=False)` encodé en UTF-8 :
 * - clés triées par POINT DE CODE, pas par unité UTF-16 ;
 * - entiers 64 bits seulement (Long/Int), aucun nombre à virgule ;
 * - substitut UTF-16 isolé refusé.
 *
 * Valeurs : null, Boolean, Int/Long, String, Map<String, *>, List<*>.
 * Le lecteur [analyser] rend des LinkedHashMap / ArrayList / String / Long / Boolean / null.
 * Tout écart lève [ArretContenu] (ILLISIBLE ou TROP_GROS, champ « ligne »).
 */
object CanoniqueContenu {

    private const val HEXA = "0123456789abcdef"

    private fun illisible(): Nothing =
        throw ArretContenu(RefusContenu.ILLISIBLE, PlafondsContenu.CHAMP_LIGNE)

    /** Écrit la forme canonique. */
    fun ecrire(v: Any?, profondeurMax: Int): String {
        val sortie = StringBuilder(1536)
        ecrireDans(sortie, v, 0, profondeurMax)
        return sortie.toString()
    }

    /** Forme canonique en octets UTF-8 : ce sont les octets hachés. */
    fun octets(v: Any?, profondeurMax: Int): ByteArray =
        ecrire(v, profondeurMax).toByteArray(Charsets.UTF_8)

    /** Ordre des clés : par point de code (comme Python), pas par unité UTF-16. */
    val parPointDeCode = Comparator<String> { a, b ->
        var i = 0
        var j = 0
        var ecart = 0
        while (ecart == 0 && i < a.length && j < b.length) {
            val ca = a.codePointAt(i)
            val cb = b.codePointAt(j)
            if (ca != cb) {
                ecart = if (ca < cb) -1 else 1
            } else {
                i += Character.charCount(ca)
                j += Character.charCount(cb)
            }
        }
        if (ecart != 0) {
            ecart
        } else if (i < a.length) {
            1
        } else if (j < b.length) {
            -1
        } else {
            0
        }
    }

    private fun ecrireDans(sb: StringBuilder, v: Any?, profondeur: Int, max: Int) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (v) "true" else "false")
            is Long -> sb.append(v.toString())
            is Int -> sb.append(v.toString())
            is String -> ecrireChaine(sb, v)
            is Map<*, *> -> {
                if (profondeur + 1 > max) illisible()
                val cles = ArrayList<String>(v.size)
                val valeurs = HashMap<String, Any?>()
                for ((cle, valeur) in v) {
                    if (cle !is String) illisible()
                    cles.add(cle)
                    valeurs[cle] = valeur
                }
                cles.sortWith(parPointDeCode)
                sb.append('{')
                var premier = true
                for (cle in cles) {
                    if (!premier) sb.append(',')
                    premier = false
                    ecrireChaine(sb, cle)
                    sb.append(':')
                    ecrireDans(sb, valeurs[cle], profondeur + 1, max)
                }
                sb.append('}')
            }
            is List<*> -> {
                if (profondeur + 1 > max) illisible()
                sb.append('[')
                var premier = true
                for (x in v) {
                    if (!premier) sb.append(',')
                    premier = false
                    ecrireDans(sb, x, profondeur + 1, max)
                }
                sb.append(']')
            }
            else -> illisible() // nombre à virgule et tout le reste
        }
    }

    /** Vrai si la chaîne n'a aucun substitut UTF-16 isolé (donc encodable en UTF-8). */
    fun substitutsOk(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length || !Character.isLowSurrogate(s[i + 1])) return false
                i += 2
            } else if (Character.isLowSurrogate(c)) {
                return false
            } else {
                i += 1
            }
        }
        return true
    }

    private fun ecrireChaine(sb: StringBuilder, s: String) {
        if (!substitutsOk(s)) illisible()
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
                else -> {
                    if (c.code < 0x20) {
                        sb.append("\\u00").append(HEXA[c.code shr 4]).append(HEXA[c.code and 15])
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        sb.append('"')
    }

    /**
     * Octets reçus → valeur. Strict : UTF-8 valide, aucune clé en double, pas de NaN ni
     * d'infini, pas de nombre à virgule, entiers dans Long, profondeur bornée.
     */
    fun analyser(brut: ByteArray, tailleMax: Int, profondeurMax: Int): Any? {
        if (brut.size > tailleMax) throw ArretContenu(RefusContenu.TROP_GROS, PlafondsContenu.CHAMP_LIGNE)
        val texte = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(brut)).toString()
        } catch (_: CharacterCodingException) {
            illisible()
        }
        return Lecteur(texte, profondeurMax).tout()
    }

    private class Lecteur(val s: String, val max: Int) {
        var i = 0

        fun faute(): Nothing = throw ArretContenu(RefusContenu.ILLISIBLE, PlafondsContenu.CHAMP_LIGNE)

        fun blancs() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        fun tout(): Any? {
            blancs()
            val v = valeur(0)
            blancs()
            if (i != s.length) faute()
            return v
        }

        fun valeur(profondeur: Int): Any? {
            if (i >= s.length) faute()
            val c = s[i]
            return when {
                c == '{' -> objet(profondeur + 1)
                c == '[' -> tableau(profondeur + 1)
                c == '"' -> chaine()
                c == 't' -> mot("true", true)
                c == 'f' -> mot("false", false)
                c == 'n' -> mot("null", null)
                c == '-' || (c >= '0' && c <= '9') -> nombre()
                else -> faute()
            }
        }

        fun mot(m: String, v: Any?): Any? {
            if (!s.startsWith(m, i)) faute()
            i += m.length
            return v
        }

        fun chiffre(c: Char): Boolean = c >= '0' && c <= '9'

        fun nombre(): Long {
            val debut = i
            if (s[i] == '-') i++
            if (i >= s.length) faute()
            if (s[i] == '0') {
                i++
            } else if (s[i] >= '1' && s[i] <= '9') {
                while (i < s.length && chiffre(s[i])) i++
            } else {
                faute()
            }
            if (i < s.length && (s[i] == '.' || s[i] == 'e' || s[i] == 'E')) faute()
            return s.substring(debut, i).toLongOrNull() ?: faute()
        }

        fun chaine(): String {
            i++ // guillemet ouvrant
            val sb = StringBuilder()
            var fini = false
            while (!fini) {
                if (i >= s.length) faute()
                val c = s[i]
                i++
                if (c == '"') {
                    fini = true
                } else if (c.code < 0x20) {
                    faute()
                } else if (c == '\\') {
                    if (i >= s.length) faute()
                    val e = s[i]
                    i++
                    when (e) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000c')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 > s.length) faute()
                            var n = 0
                            for (k in 0 until 4) {
                                val x = s[i + k]
                                val d = Character.digit(x, 16)
                                if (d < 0 || x.code > 0x7f) faute()
                                n = n * 16 + d
                            }
                            i += 4
                            sb.append(n.toChar())
                        }
                        else -> faute()
                    }
                } else {
                    sb.append(c)
                }
            }
            val r = sb.toString()
            if (!substitutsOk(r)) faute()
            return r
        }

        fun objet(profondeur: Int): Map<String, Any?> {
            if (profondeur > max) faute()
            i++
            val m = LinkedHashMap<String, Any?>()
            blancs()
            if (i < s.length && s[i] == '}') {
                i++
                return m
            }
            while (true) {
                blancs()
                if (i >= s.length || s[i] != '"') faute()
                val k = chaine()
                blancs()
                if (i >= s.length || s[i] != ':') faute()
                i++
                blancs()
                if (m.containsKey(k)) faute()
                m[k] = valeur(profondeur)
                blancs()
                if (i >= s.length) faute()
                val c = s[i]
                i++
                if (c == '}') return m
                if (c != ',') faute()
            }
        }

        fun tableau(profondeur: Int): List<Any?> {
            if (profondeur > max) faute()
            i++
            val l = ArrayList<Any?>()
            blancs()
            if (i < s.length && s[i] == ']') {
                i++
                return l
            }
            while (true) {
                blancs()
                l.add(valeur(profondeur))
                blancs()
                if (i >= s.length) faute()
                val c = s[i]
                i++
                if (c == ']') return l
                if (c != ',') faute()
            }
        }
    }

    /** SHA-256 en 64 hexa minuscules. */
    fun sha256Hex(octets: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(octets))

    /** Octets → hexa minuscules. */
    fun hex(octets: ByteArray): String {
        val sb = StringBuilder(octets.size * 2)
        for (x in octets) {
            val n = x.toInt() and 0xff
            sb.append(HEXA[n shr 4]).append(HEXA[n and 15])
        }
        return sb.toString()
    }
}

/** Forme d'une valeur du catalogue. */
enum class FormeContenu {
    SCHEMA,
    ENTIER,
    ENTIER_POSITIF,
    BOOLEEN,
    HEXA32,
    HEXA64,
    UUID,
    PAQUET,
    HOTE,
    CLASSE,
    IP,
    IP_VERSION,
    PORT,
    POURCENT,
    OP,
    PERMISSION,
    ENSEMBLE,
    HORLOGE,
    CONFIANCE,
    TRAQUEURS,
    TRANSPORTS,
    CAUSE_SEQ,
    CODE,
    RESOLVEURS
}

/** Un champ du catalogue : son nom, sa forme, si `null` est permis, son ensemble fermé. */
class ChampContenu(
    val nom: String,
    val forme: FormeContenu,
    val nulPermis: Boolean,
    val ensemble: Set<String>? = null
)

/** Un type d'événement : sa catégorie et ses blocs en plus du bloc commun. */
class TypeContenu(val categorie: String, val blocs: List<String>)

/** Ensembles fermés de `contenu/1` : les seules valeurs permises pour un libellé. */
object EnsemblesContenu {
    val TYPES = setOf("flux_ouvert", "flux_cumul", "flux_ferme", "premier_paquet", "identite_trouvee", "dns_question", "nom_tls", "acces_appops", "geste", "fenetre", "etat_reseau", "batterie", "compteurs_android", "ecran", "trou", "collecte_etat", "aiv_demarre", "aiv_arrete", "maintien_permission", "controle_permission")
    val CATEGORIES = setOf("reseau", "dns", "acces", "frontal", "systeme", "collecte")
    val ACTEURS = setOf("app", "systeme", "aiv", "vpn", "inconnu")
    val IDENTITE_TYPES = setOf("paquet_signataire", "groupe_uid", "uid_partage", "non_resolu")
    val IDENTITE_STATUTS = setOf("observe", "attribue_plus_tard", "inconnu")
    val NIVEAUX = setOf("OBSERVE", "ATTRIBUE", "INCONNU")
    val PROTOCOLES = setOf("TCP", "UDP", "ICMP")
    val TLS_SOURCES = setOf("TCP", "QUIC")
    val DNS_TYPES = setOf("A", "AAAA", "HTTPS", "CNAME", "PTR", "TXT", "SRV", "SVCB")
    val RESULTATS = setOf("ouvert", "ferme", "erreur", "reinitialise", "injoignable")
    val TRAQUEUR_STATUTS = setOf("SIGNATURE_MATCH", "PARTIAL_SIGNATURE_CANDIDATE")
    val ORIGINES_PAQUETS = setOf("distant", "vpn", "mixte", "aucun")
    val ECHANGES = setOf("deux_sens", "envoi_seul", "reception_seule", "aucun")
    val SENS = setOf("envoi", "reception")
    val ACCES_RESULTATS = setOf("ACCES", "REFUS")
    val MODES_APPOP = setOf("allow", "default", "foreground", "ignore", "deny", "errored")
    val ACTIVITES = setOf("EN_COURS", "RECENT", "REFUSE")
    val GENRES = setOf("CLIC", "FENETRE", "PAQUET", "CONTENU", "TEXTE", "DEFILEMENT", "FOCUS", "SELECTION")
    val LIBELLE_CLASSES = setOf("telechargement", "aucune")
    val ORIGINES_GESTE = setOf("doigt", "app", "inconnu")
    val PREUVES_GESTE = setOf("toucher_materiel", "aucun_toucher", "source_absente")
    val ALIMENTATIONS = setOf("aucune", "secteur", "usb", "sans_fil", "dock")
    val TRANSPORTS = setOf("WIFI", "CELLULAR", "ETHERNET", "VPN", "BLUETOOTH")
    val SOUS_TYPES_COLLECTE = setOf("signal_vie", "flux_pertes", "non_relayes", "bilan_file", "collecte", "capture", "sans_signal", "reprise", "releve_acces", "etat_aiv")
    val RELEVE_ETATS = setOf("DISPONIBLE", "PARTIEL", "INDISPONIBLE")
    val SOUS_TYPES_MAINTIEN = setOf("permission_reapply", "permission_user_exception")
    val SOUS_TYPES_CONTROLE = setOf("permission", "appop")
    val GENERATIONS = setOf("2G", "3G", "4G", "5G", "inconnue")
    val PORTEES_COMPTEURS = setOf("total", "mobile", "uid")
    val GRAVITES = setOf("info", "warn", "high", "critical")
    val EVENEMENTS_AIV = setOf("appareil_demarre", "aiv_demarre", "aiv_arrete", "aiv_reveille", "config_chargee", "config_refusee", "collecte_passe", "collecte_retardee", "journal_rotation", "journal_chiffrement_indisponible", "journal_troncon_efface", "source_indisponible", "file_saturee", "file_reprise", "file_debordement", "file_remontee", "espace_faible", "envoi_passe", "envoi_echec", "envoi_refus_definitif", "envoi_accuse_different", "envoi_quarantaine", "vpn_etabli", "vpn_etablissement_refuse", "vpn_revoque", "capture_trou", "vpn_perdu", "premier_plan_type", "premier_plan_expire", "premier_plan_refuse", "flux_ouvert", "dns_question", "tls_nom", "flux_cumul", "flux_ferme", "flux_pertes", "vpn_sonde_ok", "vpn_sonde_echec", "vpn_socket_protege", "vpn_trafic", "trio_accuse_envoye", "trio_accuse_recu", "trio_bloque", "ecran_change", "ecran_verrouille", "application_installee", "application_desinstallee", "app_neuve", "app_changee", "app_disparue", "acces_appops", "appops_releve_etat", "appops_pertes", "debogage_sans_fil_actif", "device_owner_change", "permission_retiree", "horloge_derive", "journal_garde")
    val ETATS_AIV = setOf("actif", "inactif", "present", "absent", "ok", "echec", "autorise", "refuse", "accuse", "muet", "bloque", "reveille", "etabli", "revoque", "protege", "non_protege", "saturee", "reprise", "vide", "pleine", "allume", "eteint", "verrouille", "deverrouille", "installee", "desinstallee", "reseau", "accuse_illisible", "accuse_different", "auth_refusee", "non_configure", "file_vide", "logcat", "dumpsys", "security_log", "network_log", "ads", "autre", "aucun", "perdu", "sqlite", "bas", "critique", "normal", "systeme_exempte", "synchro_donnees", "sans_type")
}

/**
 * Catalogue FERMÉ de `contenu/1`. Les libellés sont des VALEUR_ID : leur traduction vit dans
 * les textes de l'app. Table tenue à l'identique dans `verif/contenu/contenu_v1.py`.
 */
object CatalogueContenu {

    private const val NUL = true
    private const val NON_NUL = false

    /** Blocs de champs (parties 2 et 3 du plan, plus les blocs système et collecte du lot 1). */
    val BLOCS: Map<String, List<ChampContenu>> = mapOf(
        "TETE" to listOf(
            ChampContenu("schema", FormeContenu.SCHEMA, NON_NUL),
            ChampContenu("seq", FormeContenu.ENTIER_POSITIF, NON_NUL),
            ChampContenu("type", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.TYPES),
            ChampContenu("categorie", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.CATEGORIES),
            ChampContenu("horloge", FormeContenu.HORLOGE, NON_NUL),
            ChampContenu("utc_ms", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("alea", FormeContenu.HEXA32, NON_NUL),
            ChampContenu("regles_version", FormeContenu.ENTIER_POSITIF, NON_NUL),
            ChampContenu("journal_seq", FormeContenu.ENTIER_POSITIF, NUL)
        ),
        "ACTEUR" to listOf(
            ChampContenu("acteur_type", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.ACTEURS),
            ChampContenu("package_name", FormeContenu.PAQUET, NUL),
            ChampContenu("uid", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("profile_id", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("uid_paquets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("signataire_sha256", FormeContenu.HEXA64, NUL),
            ChampContenu("version_code", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("premiere_install_ms", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("copie_id", FormeContenu.HEXA32, NUL),
            ChampContenu("identite_type", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.IDENTITE_TYPES),
            ChampContenu("identite_statut", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.IDENTITE_STATUTS),
            ChampContenu("systeme", FormeContenu.BOOLEEN, NUL)
        ),
        "LIEN" to listOf(
            ChampContenu("flux_id", FormeContenu.HEXA32, NUL),
            ChampContenu("parent_seq", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("enrichit_seq", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("dns_seq", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("geste_seq", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("cause_seq", FormeContenu.CAUSE_SEQ, NON_NUL),
            ChampContenu("ecart_ms", FormeContenu.ENTIER, NUL)
        ),
        "CONFIANCE" to listOf(
            ChampContenu("confiance", FormeContenu.CONFIANCE, NON_NUL)
        ),
        "RESEAU" to listOf(
            ChampContenu("protocole", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.PROTOCOLES),
            ChampContenu("ip_version", FormeContenu.IP_VERSION, NUL),
            ChampContenu("ip_distante", FormeContenu.IP, NUL),
            ChampContenu("port", FormeContenu.PORT, NUL),
            ChampContenu("tls_sni", FormeContenu.HOTE, NUL),
            ChampContenu("tls_source", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.TLS_SOURCES),
            ChampContenu("ech", FormeContenu.BOOLEEN, NUL),
            ChampContenu("dns_question", FormeContenu.HOTE, NUL),
            ChampContenu("dns_type", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.DNS_TYPES),
            ChampContenu("resultat", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.RESULTATS),
            ChampContenu("code_erreur", FormeContenu.ENTIER, NUL),
            ChampContenu("traqueurs", FormeContenu.TRAQUEURS, NON_NUL),
            ChampContenu("premier_envoi_ms", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("premiere_reception_ms", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("dernier_paquet_ms", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("port_local", FormeContenu.PORT, NUL),
            ChampContenu("essais_uid", FormeContenu.ENTIER_POSITIF, NUL)
        ),
        "OCTETS" to listOf(
            ChampContenu("tx_octets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("rx_octets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("tx_paquets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("rx_paquets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("rx_vpn_octets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("rx_vpn_paquets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("rx_distant_octets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("tx_charge_octets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("rx_charge_octets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("origine_paquets", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.ORIGINES_PAQUETS),
            ChampContenu("echange", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.ECHANGES)
        ),
        "SENS" to listOf(
            ChampContenu("sens", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.SENS)
        ),
        "ACCES" to listOf(
            ChampContenu("op", FormeContenu.OP, NON_NUL),
            ChampContenu("acces_resultat", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.ACCES_RESULTATS),
            ChampContenu("mode_appop", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.MODES_APPOP),
            ChampContenu("activite", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.ACTIVITES),
            ChampContenu("etat_app", FormeContenu.CODE, NUL),
            ChampContenu("acces_elapsed_ms", FormeContenu.ENTIER_POSITIF, NON_NUL),
            ChampContenu("incertitude_ms", FormeContenu.ENTIER_POSITIF, NON_NUL),
            ChampContenu("duree_ms", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("releve_seq", FormeContenu.ENTIER_POSITIF, NUL)
        ),
        "GESTE" to listOf(
            ChampContenu("genre", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.GENRES),
            ChampContenu("type_android", FormeContenu.ENTIER_POSITIF, NON_NUL),
            ChampContenu("classe_fenetre", FormeContenu.CLASSE, NUL),
            ChampContenu("classe_element", FormeContenu.CLASSE, NUL),
            ChampContenu("element_visible", FormeContenu.BOOLEEN, NON_NUL),
            ChampContenu("libelle_id", FormeContenu.HEXA32, NUL),
            ChampContenu("libelle_classe", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.LIBELLE_CLASSES),
            ChampContenu("origine_geste", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.ORIGINES_GESTE),
            ChampContenu("preuve_geste", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.PREUVES_GESTE),
            ChampContenu("toucher_ecart_ms", FormeContenu.ENTIER, NUL),
            ChampContenu("capture_id", FormeContenu.HEXA32, NUL)
        ),
        "BATTERIE" to listOf(
            ChampContenu("niveau_pct", FormeContenu.POURCENT, NUL),
            ChampContenu("en_charge", FormeContenu.BOOLEEN, NUL),
            ChampContenu("alimentation", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.ALIMENTATIONS)
        ),
        "ECRAN" to listOf(
            ChampContenu("allume", FormeContenu.BOOLEEN, NUL)
        ),
        "COMPTEURS" to listOf(
            ChampContenu("tx_octets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("rx_octets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("tx_paquets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("rx_paquets", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("portee", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.PORTEES_COMPTEURS)
        ),
        "ETAT_RESEAU" to listOf(
            ChampContenu("valide", FormeContenu.BOOLEEN, NUL),
            ChampContenu("non_mesure", FormeContenu.BOOLEEN, NUL),
            ChampContenu("internet", FormeContenu.BOOLEEN, NUL),
            ChampContenu("vpn_par_defaut", FormeContenu.BOOLEEN, NUL),
            ChampContenu("nb_resolveurs", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("resolveurs_ensemble_id", FormeContenu.HEXA32, NUL),
            ChampContenu("nb_reseaux_physiques", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("transports", FormeContenu.TRANSPORTS, NON_NUL),
            ChampContenu("generation_cellulaire", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.GENERATIONS),
            ChampContenu("resolveurs", FormeContenu.RESOLVEURS, NON_NUL)
        ),
        "COLLECTE" to listOf(
            ChampContenu("sous_type", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.SOUS_TYPES_COLLECTE),
            ChampContenu("compte", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("trou_couverture", FormeContenu.BOOLEEN, NUL),
            ChampContenu("duree_ms", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("vpn_actif", FormeContenu.BOOLEEN, NUL),
            ChampContenu("file_acceptee", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("file_rejetee", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("file_terminee", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("file_max", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("releve_etat", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.RELEVE_ETATS),
            ChampContenu("ops_observees", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("paquets_reussis", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("paquets_echoues", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("intervalle_ms", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("protocole_ip", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("flux_vpn", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("flux_vpn_app_connue", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("debordement", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("contenu_refuses", FormeContenu.ENTIER_POSITIF, NUL),
            ChampContenu("evenement", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.EVENEMENTS_AIV),
            ChampContenu("etat", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.ETATS_AIV),
            ChampContenu("gravite", FormeContenu.ENSEMBLE, NUL, EnsemblesContenu.GRAVITES)
        ),
        "MAINTIEN" to listOf(
            ChampContenu("sous_type", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.SOUS_TYPES_MAINTIEN),
            ChampContenu("cible_paquet", FormeContenu.PAQUET, NUL),
            ChampContenu("permission", FormeContenu.PERMISSION, NUL),
            ChampContenu("code_sortie", FormeContenu.ENTIER, NUL),
            ChampContenu("complet", FormeContenu.BOOLEEN, NUL)
        ),
        "CONTROLE" to listOf(
            ChampContenu("sous_type", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.SOUS_TYPES_CONTROLE),
            ChampContenu("cible_paquet", FormeContenu.PAQUET, NUL),
            ChampContenu("permission", FormeContenu.PERMISSION, NUL),
            ChampContenu("code_sortie", FormeContenu.ENTIER, NUL),
            ChampContenu("complet", FormeContenu.BOOLEEN, NUL)
        ),
        "SOUS_HORLOGE" to listOf(
            ChampContenu("boot_id", FormeContenu.UUID, NON_NUL),
            ChampContenu("elapsed_ms", FormeContenu.ENTIER_POSITIF, NON_NUL)
        ),
        "SOUS_CONFIANCE" to listOf(
            ChampContenu("connexion", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.NIVEAUX),
            ChampContenu("uid", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.NIVEAUX),
            ChampContenu("paquet", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.NIVEAUX),
            ChampContenu("volume", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.NIVEAUX),
            ChampContenu("dns", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.NIVEAUX),
            ChampContenu("nom_tls", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.NIVEAUX),
            ChampContenu("origine_app", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.NIVEAUX),
            ChampContenu("origine_geste", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.NIVEAUX)
        ),
        "SOUS_TRAQUEUR" to listOf(
            ChampContenu("id", FormeContenu.ENTIER_POSITIF, NON_NUL),
            ChampContenu("statut", FormeContenu.ENSEMBLE, NON_NUL, EnsemblesContenu.TRAQUEUR_STATUTS)
        )
    )

    /** Blocs présents dans TOUS les événements. */
    val COMMUN: List<String> = listOf("TETE", "ACTEUR", "LIEN", "CONFIANCE")

    /** Type d'événement → catégorie et blocs propres. */
    val TYPES: Map<String, TypeContenu> = mapOf(
        "flux_ouvert" to TypeContenu("reseau", listOf("RESEAU")),
        "flux_cumul" to TypeContenu("reseau", listOf("RESEAU", "OCTETS")),
        "flux_ferme" to TypeContenu("reseau", listOf("RESEAU", "OCTETS")),
        "premier_paquet" to TypeContenu("reseau", listOf("RESEAU", "OCTETS", "SENS")),
        "identite_trouvee" to TypeContenu("reseau", listOf("RESEAU")),
        "nom_tls" to TypeContenu("reseau", listOf("RESEAU")),
        "dns_question" to TypeContenu("dns", listOf("RESEAU")),
        "acces_appops" to TypeContenu("acces", listOf("ACCES")),
        "geste" to TypeContenu("frontal", listOf("GESTE")),
        "fenetre" to TypeContenu("frontal", listOf("GESTE")),
        "etat_reseau" to TypeContenu("systeme", listOf("ETAT_RESEAU")),
        "batterie" to TypeContenu("systeme", listOf("BATTERIE")),
        "compteurs_android" to TypeContenu("systeme", listOf("COMPTEURS")),
        "ecran" to TypeContenu("systeme", listOf("ECRAN")),
        "trou" to TypeContenu("collecte", listOf("COLLECTE")),
        "collecte_etat" to TypeContenu("collecte", listOf("COLLECTE")),
        "aiv_demarre" to TypeContenu("collecte", listOf("COLLECTE")),
        "aiv_arrete" to TypeContenu("collecte", listOf("COLLECTE")),
        "maintien_permission" to TypeContenu("collecte", listOf("MAINTIEN")),
        "controle_permission" to TypeContenu("collecte", listOf("CONTROLE"))
    )

    /** Types qui portent toujours un `flux_id` (partie 2, bloc lien). */
    val TYPES_FLUX = setOf("flux_ouvert", "flux_cumul", "flux_ferme", "premier_paquet", "identite_trouvee", "nom_tls")

    /** Types où `tx_octets` et `rx_octets` sont obligatoires (partie 3, octets, règle 1). */
    val TYPES_OCTETS_OBLIGATOIRES = setOf("flux_cumul", "flux_ferme")

    /** Liens vers un événement précédent : toujours un `seq` plus petit. */
    val LIENS_SEQ: List<String> = listOf("parent_seq", "enrichit_seq", "dns_seq", "geste_seq")

    private fun tries(champs: List<ChampContenu>): List<ChampContenu> = champs.sortedBy { it.nom }

    private val PAR_TYPE: Map<String, List<ChampContenu>> = TYPES.mapValues { entree ->
        val liste = ArrayList<ChampContenu>()
        for (bloc in COMMUN) liste.addAll(BLOCS.getValue(bloc))
        for (bloc in entree.value.blocs) liste.addAll(BLOCS.getValue(bloc))
        tries(liste)
    }

    /** Sous-objets, champs triés par nom. */
    val SOUS_HORLOGE: List<ChampContenu> = tries(BLOCS.getValue("SOUS_HORLOGE"))
    val SOUS_CONFIANCE: List<ChampContenu> = tries(BLOCS.getValue("SOUS_CONFIANCE"))
    val SOUS_TRAQUEUR: List<ChampContenu> = tries(BLOCS.getValue("SOUS_TRAQUEUR"))

    /** Champs attendus pour ce type, triés par nom ; null si le type n'est pas au catalogue. */
    fun champsDuType(type: String): List<ChampContenu>? = PAR_TYPE[type]
}

/** Validateur fermé. Ordre de contrôle FIXE, identique au jumeau Python. */
object ValidateurContenu {

    private val MOTIF_HEXA32 = Regex("[0-9a-f]{32}")
    private val MOTIF_HEXA64 = Regex("[0-9a-f]{64}")
    private val MOTIF_UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val MOTIF_NOM_POINT = Regex("[A-Za-z0-9_\$-]+(\\.[A-Za-z0-9_\$-]+)+")
    private val MOTIF_HOTE = Regex("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)*\\.?")
    private val MOTIF_OP = Regex("[A-Z][A-Z0-9_]*")
    private val MOTIF_PERMISSION = Regex("[A-Za-z0-9_.]+")
    private val MOTIF_CODE = Regex("[a-z0-9][a-z0-9_.-]*")
    private val MOTIF_IPV4_PARTIE = Regex("0|[1-9][0-9]{0,2}")
    private val MOTIF_IPV6_CAR = Regex("[0-9a-f:]+")

    private const val LONGUEUR_HEXA32 = 32
    private const val LONGUEUR_HEXA64 = 64
    private const val LONGUEUR_UUID = 36
    private const val IPV4_PARTIE_MAX = 255

    private fun refuser(code: RefusContenu, champ: String): Nothing = throw ArretContenu(code, champ)

    private fun entierDe(v: Any?): Long? = when (v) {
        is Long -> v
        is Int -> v.toLong()
        else -> null
    }

    private fun texte(nom: String, v: Any): String = v as? String ?: refuser(RefusContenu.TYPE_FAUX, nom)

    private fun entierPositif(nom: String, v: Any, max: Long): Long {
        val n = entierDe(v) ?: refuser(RefusContenu.TYPE_FAUX, nom)
        if (n < 0L || n > max) refuser(RefusContenu.HORS_FORME, nom)
        return n
    }

    private fun motif(nom: String, v: Any, regle: Regex, longueurMax: Int): String {
        val s = texte(nom, v)
        if (s.length > longueurMax || !regle.matches(s)) refuser(RefusContenu.HORS_FORME, nom)
        return s
    }

    private fun liste(nom: String, v: Any, longueurMax: Int): List<*> {
        val l = v as? List<*> ?: refuser(RefusContenu.TYPE_FAUX, nom)
        if (l.size > longueurMax) refuser(RefusContenu.LISTE_TROP_LONGUE, nom)
        return l
    }

    /** Objet JSON dont toutes les clés sont des textes, ou null. */
    private fun carte(v: Any?): Map<String, Any?>? {
        val m = v as? Map<*, *> ?: return null
        val sortie = LinkedHashMap<String, Any?>()
        for ((cle, valeur) in m) {
            if (cle !is String) return null
            sortie[cle] = valeur
        }
        return sortie
    }

    /** IPv4 en notation pointée : quatre nombres de 0 à 255, sans zéro devant. */
    fun ipv4Ok(s: String): Boolean {
        val parties = s.split(".")
        if (parties.size != 4) return false
        for (p in parties) {
            if (!MOTIF_IPV4_PARTIE.matches(p)) return false
            if (p.toInt() > IPV4_PARTIE_MAX) return false
        }
        return true
    }

    /** IPv6 en minuscules : huit groupes de 1 à 4 hexa, ou moins avec un seul « :: ». */
    fun ipv6Ok(s: String): Boolean {
        if (s.length < 2 || s.length > PlafondsContenu.IPV6_MAX_CAR) return false
        if (!MOTIF_IPV6_CAR.matches(s) || s.contains(":::")) return false
        val moities = s.split("::")
        if (moities.size > 2) return false
        val groupes = ArrayList<String>()
        if (moities.size == 2) {
            if (moities[0].isNotEmpty()) groupes.addAll(moities[0].split(":"))
            if (moities[1].isNotEmpty()) groupes.addAll(moities[1].split(":"))
            if (groupes.size > 7) return false
        } else {
            groupes.addAll(s.split(":"))
            if (groupes.size != 8) return false
        }
        for (g in groupes) {
            if (g.length < 1 || g.length > 4) return false
        }
        return true
    }

    private fun sousObjet(nom: String, v: Any, sous: List<ChampContenu>, b: BornesContenu) {
        val o = carte(v) ?: refuser(RefusContenu.TYPE_FAUX, nom)
        for (cle in o.keys) {
            var connu = false
            for (c in sous) {
                if (c.nom == cle) connu = true
            }
            if (!connu) refuser(RefusContenu.CHAMP_INCONNU, nom)
        }
        for (c in sous) {
            val nomComplet = nom + "." + c.nom
            if (!o.containsKey(c.nom)) refuser(RefusContenu.CHAMP_ABSENT, nomComplet)
            valeur(nomComplet, c, o[c.nom], b)
        }
    }

    private fun valeur(nom: String, c: ChampContenu, v: Any?, b: BornesContenu) {
        if (v == null) {
            if (!c.nulPermis) refuser(RefusContenu.NUL_INTERDIT, nom)
            return
        }
        when (c.forme) {
            FormeContenu.SCHEMA -> {
                if (texte(nom, v) != PlafondsContenu.SCHEMA) refuser(RefusContenu.HORS_FORME, nom)
            }
            FormeContenu.ENTIER -> {
                if (entierDe(v) == null) refuser(RefusContenu.TYPE_FAUX, nom)
            }
            FormeContenu.ENTIER_POSITIF -> {
                entierPositif(nom, v, Long.MAX_VALUE)
            }
            FormeContenu.BOOLEEN -> {
                if (v !is Boolean) refuser(RefusContenu.TYPE_FAUX, nom)
            }
            FormeContenu.HEXA32 -> {
                motif(nom, v, MOTIF_HEXA32, LONGUEUR_HEXA32)
            }
            FormeContenu.HEXA64 -> {
                motif(nom, v, MOTIF_HEXA64, LONGUEUR_HEXA64)
            }
            FormeContenu.UUID -> {
                motif(nom, v, MOTIF_UUID, LONGUEUR_UUID)
            }
            FormeContenu.PAQUET -> {
                val s = texte(nom, v)
                if (!b.paquetsSansPoint.contains(s)) motif(nom, s, MOTIF_NOM_POINT, b.paquetMaxCar)
            }
            FormeContenu.HOTE -> {
                motif(nom, v, MOTIF_HOTE, b.hoteMaxCar)
            }
            FormeContenu.CLASSE -> {
                motif(nom, v, MOTIF_NOM_POINT, b.classeMaxCar)
            }
            FormeContenu.IP -> {
                val s = texte(nom, v)
                if (!(ipv4Ok(s) || ipv6Ok(s))) refuser(RefusContenu.HORS_FORME, nom)
            }
            FormeContenu.IP_VERSION -> {
                val n = entierDe(v) ?: refuser(RefusContenu.TYPE_FAUX, nom)
                if (n != 4L && n != 6L) refuser(RefusContenu.HORS_FORME, nom)
            }
            FormeContenu.PORT -> {
                entierPositif(nom, v, PlafondsContenu.PORT_MAX)
            }
            FormeContenu.POURCENT -> {
                entierPositif(nom, v, PlafondsContenu.POURCENT_MAX)
            }
            FormeContenu.OP -> {
                motif(nom, v, MOTIF_OP, b.opMaxCar)
            }
            FormeContenu.PERMISSION -> {
                motif(nom, v, MOTIF_PERMISSION, b.permissionMaxCar)
            }
            FormeContenu.ENSEMBLE -> {
                val s = texte(nom, v)
                val ensemble = c.ensemble ?: refuser(RefusContenu.HORS_FORME, nom)
                if (!ensemble.contains(s)) refuser(RefusContenu.HORS_FORME, nom)
            }
            FormeContenu.HORLOGE -> {
                sousObjet(nom, v, CatalogueContenu.SOUS_HORLOGE, b)
            }
            FormeContenu.CONFIANCE -> {
                sousObjet(nom, v, CatalogueContenu.SOUS_CONFIANCE, b)
            }
            FormeContenu.TRAQUEURS -> {
                for (x in liste(nom, v, b.traqueursMax)) {
                    if (x == null) refuser(RefusContenu.TYPE_FAUX, nom)
                    sousObjet(nom, x, CatalogueContenu.SOUS_TRAQUEUR, b)
                }
            }
            FormeContenu.TRANSPORTS -> {
                // Ensemble fermé, trié, sans doublon : une seule écriture possible.
                var avant: String? = null
                for (x in liste(nom, v, b.transportsMax)) {
                    val s = x as? String ?: refuser(RefusContenu.TYPE_FAUX, nom)
                    val precedent = avant
                    if (!EnsemblesContenu.TRANSPORTS.contains(s) || (precedent != null && precedent >= s)) {
                        refuser(RefusContenu.HORS_FORME, nom)
                    }
                    avant = s
                }
            }
            FormeContenu.CODE -> {
                motif(nom, v, MOTIF_CODE, b.codeMaxCar)
            }
            FormeContenu.RESOLVEURS -> {
                // Adresses IP, triées, sans doublon : une seule écriture possible.
                var avant: String? = null
                for (x in liste(nom, v, b.resolveursMax)) {
                    val s = x as? String ?: refuser(RefusContenu.TYPE_FAUX, nom)
                    val precedent = avant
                    if (!(ipv4Ok(s) || ipv6Ok(s)) || (precedent != null && precedent >= s)) {
                        refuser(RefusContenu.HORS_FORME, nom)
                    }
                    avant = s
                }
            }
            FormeContenu.CAUSE_SEQ -> {
                // Croissant strict : une seule écriture possible.
                var avant: Long? = null
                for (x in liste(nom, v, b.causeSeqMax)) {
                    val n = entierDe(x) ?: refuser(RefusContenu.TYPE_FAUX, nom)
                    val precedent = avant
                    if (n < 0L || (precedent != null && precedent >= n)) {
                        refuser(RefusContenu.HORS_FORME, nom)
                    }
                    avant = n
                }
            }
        }
    }

    /**
     * Valide un objet déjà analysé. Rend ses champs, ou lève [ArretContenu] au premier écart.
     * Ordre : objet, `type`, champs inconnus, chaque champ attendu (par nom), puis les règles
     * entre champs.
     */
    fun valider(racine: Any?, b: BornesContenu): Map<String, Any?> {
        val o = carte(racine) ?: refuser(RefusContenu.TYPE_FAUX, PlafondsContenu.CHAMP_RACINE)
        if (!o.containsKey("type")) refuser(RefusContenu.CHAMP_ABSENT, "type")
        val typeBrut = o["type"] ?: refuser(RefusContenu.NUL_INTERDIT, "type")
        val type = typeBrut as? String ?: refuser(RefusContenu.TYPE_FAUX, "type")
        val champs = CatalogueContenu.champsDuType(type) ?: refuser(RefusContenu.HORS_FORME, "type")
        val definition = CatalogueContenu.TYPES.getValue(type)
        val noms = HashSet<String>()
        for (c in champs) noms.add(c.nom)
        for (cle in o.keys) {
            if (!noms.contains(cle)) refuser(RefusContenu.CHAMP_INCONNU, PlafondsContenu.CHAMP_RACINE)
        }
        for (c in champs) {
            if (!o.containsKey(c.nom)) refuser(RefusContenu.CHAMP_ABSENT, c.nom)
            valeur(c.nom, c, o[c.nom], b)
        }
        coherence(o, type, definition)
        return o
    }

    /** Règles entre champs (parties 2 et 3). Ordre fixe. */
    private fun coherence(o: Map<String, Any?>, type: String, definition: TypeContenu) {
        val categorie = definition.categorie
        val seq = entierDe(o["seq"]) ?: refuser(RefusContenu.TYPE_FAUX, "seq")
        // 1. la catégorie est celle du type
        if (o["categorie"] != categorie) refuser(RefusContenu.INCOHERENT, "categorie")
        // 2. un lien pointe toujours vers un seq plus petit
        for (lien in CatalogueContenu.LIENS_SEQ) {
            val cible = entierDe(o[lien])
            if (cible != null && cible >= seq) refuser(RefusContenu.INCOHERENT, lien)
        }
        val causes = o["cause_seq"] as? List<*> ?: refuser(RefusContenu.TYPE_FAUX, "cause_seq")
        for (x in causes) {
            val n = entierDe(x) ?: refuser(RefusContenu.TYPE_FAUX, "cause_seq")
            if (n >= seq) refuser(RefusContenu.INCOHERENT, "cause_seq")
        }
        // 3. flux_id : toujours sur un événement de flux, jamais hors réseau
        val reseau = definition.blocs.contains("RESEAU")
        if (reseau) {
            if (CatalogueContenu.TYPES_FLUX.contains(type) && o["flux_id"] == null) {
                refuser(RefusContenu.INCOHERENT, "flux_id")
            }
        } else {
            if (o["flux_id"] != null) refuser(RefusContenu.INCOHERENT, "flux_id")
            if (o["parent_seq"] != null) refuser(RefusContenu.INCOHERENT, "parent_seq")
        }
        // 4. enrichit_seq : seulement identite_trouvee
        if (o["enrichit_seq"] != null && type != "identite_trouvee") {
            refuser(RefusContenu.INCOHERENT, "enrichit_seq")
        }
        // 5. dns_seq : flux ; geste_seq : fenêtre, accès
        if (o["dns_seq"] != null && categorie != "reseau") refuser(RefusContenu.INCOHERENT, "dns_seq")
        if (o["geste_seq"] != null && categorie != "frontal" && categorie != "acces") {
            refuser(RefusContenu.INCOHERENT, "geste_seq")
        }
        // 6. ecart_ms va avec dns_seq ou geste_seq, et seulement avec eux
        val avecEcart = o["ecart_ms"] != null
        val avecLien = o["dns_seq"] != null || o["geste_seq"] != null
        if (avecEcart != avecLien) refuser(RefusContenu.INCOHERENT, "ecart_ms")
        if (definition.blocs.contains("OCTETS")) {
            // 7. tx_octets et rx_octets obligatoires sur chaque cumul et à la fermeture
            if (CatalogueContenu.TYPES_OCTETS_OBLIGATOIRES.contains(type)) {
                if (o["tx_octets"] == null) refuser(RefusContenu.INCOHERENT, "tx_octets")
                if (o["rx_octets"] == null) refuser(RefusContenu.INCOHERENT, "rx_octets")
            }
            // 8. rx_distant_octets = rx_octets − rx_vpn_octets
            val rx = entierDe(o["rx_octets"])
            val rxVpn = entierDe(o["rx_vpn_octets"])
            val rxDistant = entierDe(o["rx_distant_octets"])
            if (rx != null && rxVpn != null && rxDistant != null && rxDistant != rx - rxVpn) {
                refuser(RefusContenu.INCOHERENT, "rx_distant_octets")
            }
        }
        // 9. origine et preuve obligatoires pour un CLIC
        if (definition.blocs.contains("GESTE") && o["genre"] == "CLIC") {
            if (o["origine_geste"] == null) refuser(RefusContenu.INCOHERENT, "origine_geste")
            if (o["preuve_geste"] == null) refuser(RefusContenu.INCOHERENT, "preuve_geste")
        }
        // 10. l'adresse a la forme de sa version
        if (reseau) {
            val ip = o["ip_distante"] as? String
            val version = entierDe(o["ip_version"])
            if (ip != null && version != null && (version == 4L) != ipv4Ok(ip)) {
                refuser(RefusContenu.INCOHERENT, "ip_distante")
            }
        }
    }
}

/**
 * Un événement `contenu/1` ACCEPTÉ : sa ligne canonique (les octets hachés) et ses champs.
 * On n'en obtient un que par [analyser] ou [composer] : il est donc toujours valide.
 */
class ContenuV1 private constructor(
    /** La ligne canonique, sans `\n` final. C'est elle qui est stockée et hachée. */
    val ligne: String,
    /** Les champs analysés (entiers en Long). */
    val champs: Map<String, Any?>
) {
    /** Les octets hachés. */
    fun octets(): ByteArray = ligne.toByteArray(Charsets.UTF_8)

    /** `contenu_sha256` = SHA-256 des octets de la ligne, 64 hexa minuscules. */
    fun contenuSha256(): String = CanoniqueContenu.sha256Hex(octets())

    companion object {

        /** Octets d'une ligne → contenu accepté, ou refus (code + nom de champ). */
        fun analyser(brut: ByteArray, bornes: BornesContenu): ResultatContenu {
            return try {
                val valeur = CanoniqueContenu.analyser(brut, bornes.contenuMaxOctets, bornes.profondeurMax)
                val ligne = CanoniqueContenu.ecrire(valeur, bornes.profondeurMax)
                if (!ligne.toByteArray(Charsets.UTF_8).contentEquals(brut)) {
                    throw ArretContenu(RefusContenu.NON_CANONIQUE, PlafondsContenu.CHAMP_LIGNE)
                }
                val champs = ValidateurContenu.valider(valeur, bornes)
                ResultatContenu.Ok(ContenuV1(ligne, champs))
            } catch (arret: ArretContenu) {
                ResultatContenu.Refus(arret.code, arret.champ)
            }
        }

        /**
         * Champs → contenu accepté, ou refus. Même chemin que la lecture :
         * `composer(c) = analyser(canonique(c))`. L'écrivain ne peut donc rien produire que le
         * lecteur refuserait.
         */
        fun composer(champs: Map<String, Any?>, bornes: BornesContenu): ResultatContenu {
            val octets = try {
                CanoniqueContenu.octets(champs, bornes.profondeurMax)
            } catch (arret: ArretContenu) {
                return ResultatContenu.Refus(arret.code, arret.champ)
            }
            return analyser(octets, bornes)
        }

        /**
         * Tire `alea` : 128 bits du générateur sûr, en 32 hexa. Il est DANS les octets
         * hachés : l'empreinte d'un événement prévisible ne se devine pas par essais.
         */
        fun aleaNeuf(source: SecureRandom): String {
            val tirage = ByteArray(PlafondsContenu.ALEA_OCTETS)
            source.nextBytes(tirage)
            return CanoniqueContenu.hex(tirage)
        }
    }
}
