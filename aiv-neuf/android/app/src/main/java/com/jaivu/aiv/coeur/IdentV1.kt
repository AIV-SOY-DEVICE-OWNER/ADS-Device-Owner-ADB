// IdentV1.kt — identifiants et clés des 24 mots (lot 3 du moteur, 26 nov. 2026).
//
// CE QUE FAIT CE FICHIER
//   * BIP39 : 256 bits ↔ 24 mots (listes officielles anglaise et française), graine de 64 octets.
//   * HKDF-SHA256 (RFC 5869) : de la graine, une clé par usage (K_contenu, K_ident, K_table).
//   * Identifiants HMAC des domaines `copie_app` et `libelle`.
//   * Table `ident/1` : ajout seul, lien `copie_suit` entre deux versions d'une même app.
// Plan : rapports/plan-moteur/MOTEUR-CORRELATION-v1, partie 5 ; lot 3 dans la partie 8.
//
// FORMATS FIGÉS ICI (contrats, pas des réglages)
//   graine  = PBKDF2-HMAC-SHA512(mots NFKD joints par une espace, "mnemonic" + passe, 2 048 tours,
//             64 octets). La passe du produit est vide.
//   clé     = HKDF-SHA256(sel vide, graine, info = étiquette UTF-8, 32 octets).
//   id      = HMAC-SHA256(K_ident, LP(domaine) ‖ LP(c1) ‖ …) tronqué à 16 octets = 32 hexa.
//             LP(x) = longueur sur 4 octets gros-boutiste + octets UTF-8 ; absent = composant vide.
//             C'est le calcul du banc du lot 1. [IdCryptoCore] (domaine + "\n" + valeur) n'est PAS
//             touché : ses identifiants existants restent tels quels.
//   table   = une ligne canonique par entrée (même forme canonique que `contenu/1`).
//             table_sha256 : h0 = 32 octets nuls ; h(n) = SHA-256(h(n-1) ‖ SHA-256(ligne n)).
//
// DÉCISIONS D'ERICK TENUES ICI
//   * Q5 : le texte d'un libellé n'est JAMAIS gardé. Une entrée `libelle` a `valeur` = null, et une
//     ligne relue qui porterait une valeur est refusée (VALEUR_INTERDITE).
//   * Un identifiant par COPIE : il contient l'appareil et la version. Le nom du paquet reste en
//     clair à côté ; il n'existe aucun identifiant commun à tous les téléphones.
//   * La phrase, la graine et les clés ne sont jamais écrites, jamais journalisées : aucune classe
//     d'ici ne les met dans une String, un message d'erreur ou un `toString`. Un refus dit
//     `CODE@champ`, jamais une valeur.
//
// VALEUR_ID
// Le code porte les NOMS, les FORMES, les contrats de format (étiquettes HKDF, tours PBKDF2,
// empreintes des listes officielles) et les plafonds absolus. Les bornes réglables vivent dans
// `assets/config.json`, objet `ident_v1`. Bloc absent ou invalide : [LecteurBornesIdent] rend null.
//
// JUMEAU
// `aiv-neuf/verif/ident/ident_v1.py` refait les mêmes calculs et les mêmes contrôles dans le même
// ordre ; `vecteurs.json` fige les résultats. Toute modification ici se fait AUSSI dans le jumeau
// (l'épreuve Python compare les constantes en lisant ce fichier).
//
// CE FICHIER EST PUR : aucun import Android.
package com.jaivu.aiv.coeur

import java.io.IOException
import java.security.MessageDigest
import java.text.Normalizer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Codes de refus du lot 3. Catalogue FERMÉ : jamais un message libre, jamais une valeur. */
enum class RefusIdent {
    LISTE_INVALIDE,
    MOT_INCONNU,
    NOMBRE_DE_MOTS,
    SOMME_FAUSSE,
    ENTROPIE_INVALIDE,
    CLE_INVALIDE,
    DOMAINE_INCONNU,
    HORS_FORME,
    TROP_LONG,
    VIDE,
    ILLISIBLE,
    TROP_GROS,
    NON_CANONIQUE,
    CHAMP_INCONNU,
    CHAMP_ABSENT,
    TYPE_FAUX,
    VALEUR_INTERDITE,
    DOUBLON,
    LIEN_INCONNU,
    INCOHERENT,
    TABLE_PLEINE,
    ECRITURE
}

/** Arrêt : un code et un nom de champ, jamais une valeur. */
class ArretIdent(val code: RefusIdent, val champ: String) : Exception(code.name + "@" + champ) {
    fun resume(): String = code.name + "@" + champ
}

/** Contrats de format et plafonds absolus. Ce ne sont pas des réglages. */
object ContratIdent {
    const val SCHEMA = "ident/1"
    const val CONFIG_CLE = "ident_v1"

    /** BIP39. */
    const val MOTS_LISTE = 2048
    const val BITS_PAR_MOT = 11
    const val MOTS_PHRASE = 24
    const val ENTROPIE_OCTETS = 32
    const val PBKDF2_TOURS = 2048
    const val GRAINE_OCTETS = 64
    const val SEL_GRAINE = "mnemonic"

    /** Clés et identifiants. */
    const val CLE_OCTETS = 32
    const val ID_OCTETS = 16

    /** Étiquettes HKDF (partie 5 §1) : une clé par usage. */
    const val ETIQUETTE_CONTENU = "jaivu/contenu/1"
    const val ETIQUETTE_IDENT = "jaivu/identifiants/1"
    const val ETIQUETTE_TABLE = "jaivu/table/1"

    /** Empreintes SHA-256 des listes officielles (bitcoin/bips, bip-0039) : l'identité de la liste. */
    const val LANGUE_EN = "en"
    const val LANGUE_FR = "fr"
    const val EMPREINTE_LISTE_EN = "2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda"
    const val EMPREINTE_LISTE_FR = "ebc3959ab7801a1df6bac4fa7d970652f1df76b683cd2f4003c941c63d517e59"

    /** Domaines du lot 3. `personne` est réservé : refusé tant qu'aucune source n'en voit. */
    const val DOMAINE_COPIE = "copie_app"
    const val DOMAINE_LIBELLE = "libelle"
    val DOMAINES: List<String> = listOf("copie_app", "libelle")

    /** Q5 : domaines dont la valeur en clair n'est jamais gardée. */
    val DOMAINES_SANS_VALEUR: List<String> = listOf("libelle")

    /** Profondeur JSON d'une ligne de table : objet > objet (horloge, valeur). */
    const val PROFONDEUR = 3

    /** Champs d'une ligne, dans l'ordre des clés canoniques. */
    val CHAMPS_LIGNE: List<String> = listOf("domaine", "horloge", "id", "schema", "suit", "valeur", "vu_seq")
    val CHAMPS_HORLOGE: List<String> = listOf("boot_id", "elapsed_ms")
    val CHAMPS_COPIE: List<String> = listOf("appareil_id", "paquet", "premiere_install_ms", "signataire_sha256", "uid", "version_code")

    /** Blancs d'un libellé : exactement ceux de `str.split()` en Python (jumeau, banc du lot 1). */
    val BLANCS: IntArray = intArrayOf(
        0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20, 0x85, 0xA0, 0x1680,
        0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A,
        0x2028, 0x2029, 0x202F, 0x205F, 0x3000
    )

    /** Formes. Toujours appliquées à la chaîne ENTIÈRE (`matches`). */
    val M_HEXA32 = Regex("[0-9a-f]{32}")
    val M_HEXA64 = Regex("[0-9a-f]{64}")
    val M_UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    val M_APPAREIL = Regex("[A-Za-z0-9_-]{16,128}")
    val M_PAQUET = Regex("[A-Za-z0-9_\$-]+(\\.[A-Za-z0-9_\$-]+)*")
    val M_FICHIER = Regex("[a-z0-9_]+(/[a-z0-9_]+)*\\.txt")

    /** Plafonds des bornes de config : la config choisit ENTRE ces limites. */
    const val LIBELLE_MAX_CAR_MIN = 1L
    const val LIBELLE_MAX_CAR_PLAFOND = 4096L
    const val PAQUET_MAX_CAR_MIN = 1L
    const val PAQUET_MAX_CAR_PLAFOND = 1024L
    const val LIGNE_MAX_OCTETS_MIN = 512L
    const val LIGNE_MAX_OCTETS_PLAFOND = 65535L
    const val TABLE_ENTREES_MAX_MIN = 1L
    const val TABLE_ENTREES_MAX_PLAFOND = 4000000L
    const val MOTS_REDEMANDES_MIN = 1L
    const val MOTS_REDEMANDES_PLAFOND = 24L
    const val CHOIX_PAR_MOT_MIN = 2L
    const val CHOIX_PAR_MOT_PLAFOND = 12L

    /** Noms de champ rendus quand le refus porte sur un ensemble. */
    const val CHAMP_LIGNE = "ligne"
    const val CHAMP_VALEUR = "valeur"
    const val CHAMP_TABLE = "table"
    const val CHAMP_MOTS = "mots"
    const val CHAMP_LIBELLE = "libelle"
}

/** Bornes réglables, lues dans `config.json` (objet `ident_v1`). */
class BornesIdent(
    /** Langue de la liste de mots montrée à la création du compte. */
    val langueDefaut: String,
    /** Chemins des listes dans les ressources de l'app. */
    val listeEn: String,
    val listeFr: String,
    /** Longueur maximale d'un libellé normalisé, en points de code. */
    val libelleMaxCar: Int,
    val paquetMaxCar: Int,
    /** Taille maximale d'une ligne de table, en octets. */
    val ligneMaxOctets: Int,
    /** Nombre maximal d'entrées de la table (mémoire bornée). */
    val tableEntreesMax: Int,
    /** Écran : nombre de mots redemandés, et nombre de choix offerts par mot. */
    val motsRedemandes: Int,
    val choixParMot: Int
) {
    /** Chemin de la liste d'une langue, ou null si la langue n'est pas au contrat. */
    fun liste(langue: String): String? = when (langue) {
        ContratIdent.LANGUE_EN -> listeEn
        ContratIdent.LANGUE_FR -> listeFr
        else -> null
    }
}

/** Lecteur des bornes. Rend null au moindre écart : repli fermé. */
object LecteurBornesIdent {

    private const val CLE_SCHEMA = "schema"
    private const val CLE_LANGUE = "langue_defaut"
    private const val CLE_LISTE_EN = "liste_en"
    private const val CLE_LISTE_FR = "liste_fr"
    private const val CLE_LIBELLE = "libelle_max_car"
    private const val CLE_PAQUET = "paquet_max_car"
    private const val CLE_LIGNE = "ligne_max_octets"
    private const val CLE_TABLE = "table_entrees_max"
    private const val CLE_REDEMANDES = "mots_redemandes"
    private const val CLE_CHOIX = "choix_par_mot"

    private val CLES_TEXTES: List<String> = listOf(CLE_SCHEMA, CLE_LANGUE, CLE_LISTE_EN, CLE_LISTE_FR)

    /** Clé entière → (minimum absolu, maximum absolu). */
    private val CLES_ENTIERES: List<Triple<String, Long, Long>> = listOf(
        Triple(CLE_LIBELLE, ContratIdent.LIBELLE_MAX_CAR_MIN, ContratIdent.LIBELLE_MAX_CAR_PLAFOND),
        Triple(CLE_PAQUET, ContratIdent.PAQUET_MAX_CAR_MIN, ContratIdent.PAQUET_MAX_CAR_PLAFOND),
        Triple(CLE_LIGNE, ContratIdent.LIGNE_MAX_OCTETS_MIN, ContratIdent.LIGNE_MAX_OCTETS_PLAFOND),
        Triple(CLE_TABLE, ContratIdent.TABLE_ENTREES_MAX_MIN, ContratIdent.TABLE_ENTREES_MAX_PLAFOND),
        Triple(CLE_REDEMANDES, ContratIdent.MOTS_REDEMANDES_MIN, ContratIdent.MOTS_REDEMANDES_PLAFOND),
        Triple(CLE_CHOIX, ContratIdent.CHOIX_PAR_MOT_MIN, ContratIdent.CHOIX_PAR_MOT_PLAFOND)
    )

    /** Lit l'objet `ident_v1` du texte de `config.json`. */
    fun lire(texteConfig: String?): BornesIdent? {
        val racine = Json.analyserObjet(texteConfig) ?: return null
        val bloc = racine.objet(ContratIdent.CONFIG_CLE) ?: return null
        return construire(bloc.champs.keys, { cle -> bloc.texte(cle) }, { cle -> bloc.entier(cle) })
    }

    /** Même lecture depuis un objet déjà analysé (les vecteurs portent leurs bornes). */
    fun depuisCarte(carte: Map<*, *>?): BornesIdent? {
        if (carte == null) return null
        val valeurs = HashMap<String, Any?>()
        for ((cle, valeur) in carte) {
            if (cle !is String) return null
            valeurs[cle] = valeur
        }
        return construire(
            valeurs.keys,
            { cle -> valeurs[cle] as? String },
            { cle ->
                when (val v = valeurs[cle]) {
                    is Long -> v
                    is Int -> v.toLong()
                    else -> null
                }
            }
        )
    }

    private fun construire(cles: Set<String>, texte: (String) -> String?, entier: (String) -> Long?): BornesIdent? {
        // Liste fermée de clés. Une clé qui commence par « _ » est un commentaire.
        val attendues = HashSet<String>(CLES_TEXTES)
        for (c in CLES_ENTIERES) attendues.add(c.first)
        val presentes = HashSet<String>()
        for (cle in cles) {
            if (!cle.startsWith("_")) presentes.add(cle)
        }
        if (presentes != attendues) return null
        val lus = HashMap<String, Int>()
        for (c in CLES_ENTIERES) {
            val v = entier(c.first) ?: return null
            if (v < c.second || v > c.third) return null
            lus[c.first] = v.toInt()
        }
        if (texte(CLE_SCHEMA) != ContratIdent.SCHEMA) return null
        val langue = texte(CLE_LANGUE) ?: return null
        if (langue != ContratIdent.LANGUE_EN && langue != ContratIdent.LANGUE_FR) return null
        val listeEn = texte(CLE_LISTE_EN) ?: return null
        val listeFr = texte(CLE_LISTE_FR) ?: return null
        if (!ContratIdent.M_FICHIER.matches(listeEn) || !ContratIdent.M_FICHIER.matches(listeFr)) return null
        return BornesIdent(
            langueDefaut = langue,
            listeEn = listeEn,
            listeFr = listeFr,
            libelleMaxCar = lus.getValue(CLE_LIBELLE),
            paquetMaxCar = lus.getValue(CLE_PAQUET),
            ligneMaxOctets = lus.getValue(CLE_LIGNE),
            tableEntreesMax = lus.getValue(CLE_TABLE),
            motsRedemandes = lus.getValue(CLE_REDEMANDES),
            choixParMot = lus.getValue(CLE_CHOIX)
        )
    }
}

/** Petits outils communs. Aucun ne garde ni n'affiche ce qu'il reçoit. */
internal object OutilsIdent {

    fun refuser(code: RefusIdent, champ: String): Nothing = throw ArretIdent(code, champ)

    fun sha256(octets: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(octets)

    fun hmac(algorithme: String, cle: ByteArray, message: ByteArray): ByteArray {
        val mac = Mac.getInstance(algorithme)
        mac.init(SecretKeySpec(cle, algorithme))
        return mac.doFinal(message)
    }

    fun points(s: String): Int = s.codePointCount(0, s.length)

    /** Entier positif 64 bits, ou null si permis. Même ordre de refus que le jumeau. */
    fun entier(nom: String, v: Any?, nul: Boolean): Long? {
        if (v == null) {
            if (!nul) refuser(RefusIdent.CHAMP_ABSENT, nom)
            return null
        }
        val n: Long = when (v) {
            is Long -> v
            is Int -> v.toLong()
            else -> refuser(RefusIdent.TYPE_FAUX, nom)
        }
        if (n < 0L) refuser(RefusIdent.HORS_FORME, nom)
        return n
    }

    /** Texte d'une forme donnée, ou null si permis. `longueurMax` < 0 : pas de borne. */
    fun motif(nom: String, v: Any?, regle: Regex, nul: Boolean, longueurMax: Int): String? {
        if (v == null) {
            if (!nul) refuser(RefusIdent.CHAMP_ABSENT, nom)
            return null
        }
        val s = v as? String ?: refuser(RefusIdent.TYPE_FAUX, nom)
        if (longueurMax >= 0 && points(s) > longueurMax) refuser(RefusIdent.TROP_LONG, nom)
        if (!regle.matches(s)) refuser(RefusIdent.HORS_FORME, nom)
        return s
    }

    /** Carte à clés texte, ou null si ce n'en est pas une. */
    fun carte(v: Any?): Map<String, Any?>? {
        val m = v as? Map<*, *> ?: return null
        val sortie = LinkedHashMap<String, Any?>()
        for ((cle, valeur) in m) {
            if (cle !is String) return null
            sortie[cle] = valeur
        }
        return sortie
    }
}

/**
 * Une liste officielle de 2 048 mots. Elle n'est acceptée que si son empreinte SHA-256 est celle
 * du contrat : un fichier modifié donnerait d'autres mots pour les mêmes 256 bits.
 */
class ListeBip39 private constructor(
    val langue: String,
    private val mots: Array<String>,
    private val index: HashMap<String, Int>
) {
    /** Le mot d'un indice (0 à 2 047). */
    fun mot(indice: Int): String {
        if (indice < 0 || indice >= mots.size) OutilsIdent.refuser(RefusIdent.MOT_INCONNU, ContratIdent.CHAMP_MOTS)
        return mots[indice]
    }

    /** Mot tapé → indice, ou null. Normalisé en NFKD (règle BIP39), puis égalité exacte. */
    fun indice(mot: String): Int? {
        if (!CanoniqueContenu.substitutsOk(mot)) return null
        return index[Normalizer.normalize(mot, Normalizer.Form.NFKD)]
    }

    companion object {
        /** Octets du fichier de la liste → liste, ou [ArretIdent] `LISTE_INVALIDE`. */
        fun charger(langue: String, octets: ByteArray): ListeBip39 {
            val attendue = when (langue) {
                ContratIdent.LANGUE_EN -> ContratIdent.EMPREINTE_LISTE_EN
                ContratIdent.LANGUE_FR -> ContratIdent.EMPREINTE_LISTE_FR
                else -> OutilsIdent.refuser(RefusIdent.LISTE_INVALIDE, "langue")
            }
            if (CanoniqueContenu.sha256Hex(octets) != attendue) OutilsIdent.refuser(RefusIdent.LISTE_INVALIDE, "empreinte")
            val texte = String(octets, Charsets.UTF_8)
            if (!texte.endsWith("\n")) OutilsIdent.refuser(RefusIdent.LISTE_INVALIDE, "liste")
            val lignes = texte.substring(0, texte.length - 1).split('\n')
            val index = HashMap<String, Int>(ContratIdent.MOTS_LISTE * 2)
            for ((i, m) in lignes.withIndex()) {
                val n = Normalizer.normalize(m, Normalizer.Form.NFKD)
                if (m.isEmpty() || index.containsKey(n)) OutilsIdent.refuser(RefusIdent.LISTE_INVALIDE, "liste")
                index[n] = i
            }
            if (lignes.size != ContratIdent.MOTS_LISTE) OutilsIdent.refuser(RefusIdent.LISTE_INVALIDE, "liste")
            return ListeBip39(langue, lignes.toTypedArray(), index)
        }
    }
}

/**
 * BIP39. La phrase n'est jamais une String ici : ce sont des INDICES (un tableau d'entiers que
 * l'appelant efface avec `fill(0)`), et les mots sont relus dans la liste au moment d'afficher.
 */
object Bip39 {

    private const val MASQUE_MOT = ContratIdent.MOTS_LISTE - 1

    /** Entropie (16 à 32 octets, multiple de 4) → indices (12 à 24 mots). Le produit donne 32 octets. */
    fun indicesDepuisEntropie(entropie: ByteArray): IntArray {
        val n = entropie.size
        if (n % 4 != 0 || n < 16 || n > 32) OutilsIdent.refuser(RefusIdent.ENTROPIE_INVALIDE, "entropie")
        val bitsSomme = n / 4
        val somme = (OutilsIdent.sha256(entropie)[0].toInt() and 0xff) ushr (8 - bitsSomme)
        val total = (n * 8 + bitsSomme) / ContratIdent.BITS_PAR_MOT
        val sortie = IntArray(total)
        var reserve = 0
        var bits = 0
        var k = 0
        for (octet in entropie) {
            reserve = (reserve shl 8) or (octet.toInt() and 0xff)
            bits += 8
            if (bits >= ContratIdent.BITS_PAR_MOT) {
                bits -= ContratIdent.BITS_PAR_MOT
                sortie[k] = (reserve ushr bits) and MASQUE_MOT
                k += 1
                reserve = reserve and ((1 shl bits) - 1)
            }
        }
        // Il reste (11 − bitsSomme) bits : le dernier mot se termine par la somme.
        sortie[k] = ((reserve shl bitsSomme) or somme) and MASQUE_MOT
        return sortie
    }

    /** Indices → entropie. Refuse un nombre de mots faux, un indice hors liste, une somme fausse. */
    fun entropieDepuisIndices(indices: IntArray): ByteArray {
        val m = indices.size
        if (m != 12 && m != 15 && m != 18 && m != 21 && m != 24) {
            OutilsIdent.refuser(RefusIdent.NOMBRE_DE_MOTS, ContratIdent.CHAMP_MOTS)
        }
        for (i in indices) {
            if (i < 0 || i > MASQUE_MOT) OutilsIdent.refuser(RefusIdent.MOT_INCONNU, ContratIdent.CHAMP_MOTS)
        }
        val bitsSomme = m / 3
        val octets = (m * ContratIdent.BITS_PAR_MOT - bitsSomme) / 8
        val entropie = ByteArray(octets)
        var reserve = 0
        var bits = 0
        var k = 0
        for (i in indices) {
            reserve = (reserve shl ContratIdent.BITS_PAR_MOT) or i
            bits += ContratIdent.BITS_PAR_MOT
            while (bits >= 8 && k < octets) {
                bits -= 8
                entropie[k] = ((reserve ushr bits) and 0xff).toByte()
                k += 1
                reserve = reserve and ((1 shl bits) - 1)
            }
        }
        // Il reste exactement `bitsSomme` bits : la somme lue dans les mots.
        val attendue = (OutilsIdent.sha256(entropie)[0].toInt() and 0xff) ushr (8 - bitsSomme)
        if (bits != bitsSomme || reserve != attendue) {
            entropie.fill(0)
            OutilsIdent.refuser(RefusIdent.SOMME_FAUSSE, ContratIdent.CHAMP_MOTS)
        }
        return entropie
    }

    /**
     * Mots tapés → indices. Le produit exige 24 mots ; `nombre` = null ne sert qu'aux vecteurs
     * officiels (12 et 18 mots).
     */
    fun indicesDepuisMots(mots: List<String>, liste: ListeBip39, nombre: Int? = ContratIdent.MOTS_PHRASE): IntArray {
        if (nombre != null && mots.size != nombre) OutilsIdent.refuser(RefusIdent.NOMBRE_DE_MOTS, ContratIdent.CHAMP_MOTS)
        val indices = IntArray(mots.size)
        for ((k, mot) in mots.withIndex()) {
            indices[k] = liste.indice(mot) ?: run {
                indices.fill(0)
                OutilsIdent.refuser(RefusIdent.MOT_INCONNU, ContratIdent.CHAMP_MOTS)
            }
        }
        try {
            entropieDepuisIndices(indices).fill(0)
        } catch (arret: ArretIdent) {
            indices.fill(0)
            throw arret
        }
        return indices
    }

    /** PBKDF2-HMAC-SHA512, un seul bloc (64 octets), écrit sur HMAC (RFC 8018 §5.2). */
    fun pbkdf2Sha512Bloc1(secret: ByteArray, sel: ByteArray, tours: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(secret, "HmacSHA512"))
        mac.update(sel)
        mac.update(byteArrayOf(0, 0, 0, 1))
        var u = mac.doFinal()
        val t = u.copyOf()
        for (tour in 1 until tours) {
            val suivant = mac.doFinal(u)
            u.fill(0)
            u = suivant
            for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
        }
        u.fill(0)
        return t
    }

    /**
     * Indices → graine BIP39 (64 octets). Les mots sont pris DANS la liste (déjà en NFKD).
     * La passe du produit est vide ; le paramètre ne sert qu'aux vecteurs officiels.
     * L'appelant efface la graine rendue (`fill(0)`) dès que les clés sont tirées.
     */
    fun graine(indices: IntArray, liste: ListeBip39, passe: String = ""): ByteArray {
        entropieDepuisIndices(indices).fill(0)
        val morceaux = Array(indices.size) { k ->
            Normalizer.normalize(liste.mot(indices[k]), Normalizer.Form.NFKD).toByteArray(Charsets.UTF_8)
        }
        var taille = indices.size - 1
        for (m in morceaux) taille += m.size
        val phrase = ByteArray(taille)
        var pos = 0
        for ((k, m) in morceaux.withIndex()) {
            if (k > 0) {
                phrase[pos] = 0x20
                pos += 1
            }
            System.arraycopy(m, 0, phrase, pos, m.size)
            pos += m.size
        }
        val sel = (ContratIdent.SEL_GRAINE + Normalizer.normalize(passe, Normalizer.Form.NFKD)).toByteArray(Charsets.UTF_8)
        try {
            return pbkdf2Sha512Bloc1(phrase, sel, ContratIdent.PBKDF2_TOURS)
        } finally {
            phrase.fill(0)
            for (m in morceaux) m.fill(0)
        }
    }
}

/** HKDF-SHA256 (RFC 5869). */
object Hkdf {

    private const val ALGO = "HmacSHA256"
    private const val BLOC = 32

    /** Extraction. Sel vide = 32 octets nuls (RFC 5869 §2.2). */
    fun extraire(sel: ByteArray, ikm: ByteArray): ByteArray =
        OutilsIdent.hmac(ALGO, if (sel.isEmpty()) ByteArray(BLOC) else sel, ikm)

    /** Extension : `longueur` octets tirés de `prk` pour l'usage `info`. */
    fun etendre(prk: ByteArray, info: ByteArray, longueur: Int): ByteArray {
        if (longueur < 1 || longueur > 255 * BLOC || prk.size < BLOC) OutilsIdent.refuser(RefusIdent.CLE_INVALIDE, "hkdf")
        val mac = Mac.getInstance(ALGO)
        mac.init(SecretKeySpec(prk, ALGO))
        val sortie = ByteArray(longueur)
        var bloc = ByteArray(0)
        var pos = 0
        var n = 1
        while (pos < longueur) {
            mac.update(bloc)
            mac.update(info)
            mac.update(n.toByte())
            val suivant = mac.doFinal()
            bloc.fill(0)
            bloc = suivant
            val pris = if (longueur - pos < bloc.size) longueur - pos else bloc.size
            System.arraycopy(bloc, 0, sortie, pos, pris)
            pos += pris
            n += 1
        }
        bloc.fill(0)
        return sortie
    }
}

/**
 * Les trois clés tirées de la graine. Ce n'est PAS une `data class` : aucun `toString`, `equals`
 * ni `copy` généré ne doit pouvoir recopier une clé. L'appelant importe les clés dans le Keystore
 * puis appelle [effacer].
 */
class ClesPhrase private constructor(
    val contenu: ByteArray,
    val ident: ByteArray,
    val table: ByteArray
) {
    /** Remet les trois clés à zéro en mémoire. */
    fun effacer() {
        contenu.fill(0)
        ident.fill(0)
        table.fill(0)
    }

    override fun toString(): String = "ClesPhrase"

    companion object {
        /** Graine (64 octets) → trois clés de 32 octets. La graine n'est pas modifiée ici. */
        fun depuisGraine(graine: ByteArray): ClesPhrase {
            if (graine.size != ContratIdent.GRAINE_OCTETS) OutilsIdent.refuser(RefusIdent.CLE_INVALIDE, "graine")
            val prk = Hkdf.extraire(ByteArray(0), graine)
            try {
                return ClesPhrase(
                    Hkdf.etendre(prk, ContratIdent.ETIQUETTE_CONTENU.toByteArray(Charsets.UTF_8), ContratIdent.CLE_OCTETS),
                    Hkdf.etendre(prk, ContratIdent.ETIQUETTE_IDENT.toByteArray(Charsets.UTF_8), ContratIdent.CLE_OCTETS),
                    Hkdf.etendre(prk, ContratIdent.ETIQUETTE_TABLE.toByteArray(Charsets.UTF_8), ContratIdent.CLE_OCTETS)
                )
            } finally {
                prk.fill(0)
            }
        }
    }
}

/**
 * Composants d'une copie d'app (partie 5 §2). Ils restent DANS le téléphone (table) ; seul
 * l'identifiant sort. Pas une `data class` : rien ne les imprime par accident.
 */
class ComposantsCopie(
    val appareilId: String?,
    val paquet: String?,
    val signataireSha256: String?,
    val versionCode: Long?,
    val uid: Long?,
    val premiereInstallMs: Long?
) {
    /** Les six champs, sous leurs noms de table. */
    fun carte(): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["appareil_id"] = appareilId
        m["paquet"] = paquet
        m["premiere_install_ms"] = premiereInstallMs
        m["signataire_sha256"] = signataireSha256
        m["uid"] = uid
        m["version_code"] = versionCode
        return m
    }

    private fun dec(v: Long?): String = v?.toString() ?: ""

    /** Ordre de la partie 5 : appareil ‖ paquet ‖ signataire ‖ version ‖ uid ‖ première installation. */
    fun composants(): List<String> = listOf(
        appareilId ?: "", paquet ?: "", signataireSha256 ?: "", dec(versionCode), dec(uid), dec(premiereInstallMs)
    )

    /**
     * Tout sauf la version. Deux copies de même lignée et de version différente sont reliées par
     * `copie_suit`. Signataire, UID ou première installation différents : pas de lien.
     */
    fun lignee(): String =
        (appareilId ?: "") + "\n" + (paquet ?: "") + "\n" + (signataireSha256 ?: "") + "\n" + dec(uid) + "\n" + dec(premiereInstallMs)

    /** Égalité champ par champ. */
    fun egal(autre: ComposantsCopie): Boolean =
        appareilId == autre.appareilId && paquet == autre.paquet && signataireSha256 == autre.signataireSha256 &&
            versionCode == autre.versionCode && uid == autre.uid && premiereInstallMs == autre.premiereInstallMs

    companion object {
        /** Valeur analysée → composants validés. Formes strictes, même ordre que le jumeau. */
        fun depuisCarte(v: Any?, bornes: BornesIdent): ComposantsCopie {
            val c = OutilsIdent.carte(v) ?: OutilsIdent.refuser(RefusIdent.TYPE_FAUX, ContratIdent.CHAMP_VALEUR)
            for (cle in c.keys) {
                if (!ContratIdent.CHAMPS_COPIE.contains(cle)) OutilsIdent.refuser(RefusIdent.CHAMP_INCONNU, ContratIdent.CHAMP_VALEUR)
            }
            for (cle in ContratIdent.CHAMPS_COPIE) {
                if (!c.containsKey(cle)) OutilsIdent.refuser(RefusIdent.CHAMP_ABSENT, cle)
            }
            val appareil = OutilsIdent.motif("appareil_id", c["appareil_id"], ContratIdent.M_APPAREIL, false, -1)
            val paquet = OutilsIdent.motif("paquet", c["paquet"], ContratIdent.M_PAQUET, false, bornes.paquetMaxCar)
            val signataire = OutilsIdent.motif("signataire_sha256", c["signataire_sha256"], ContratIdent.M_HEXA64, true, -1)
            val version = OutilsIdent.entier("version_code", c["version_code"], true)
            val uid = OutilsIdent.entier("uid", c["uid"], false)
            val premiere = OutilsIdent.entier("premiere_install_ms", c["premiere_install_ms"], true)
            return ComposantsCopie(appareil, paquet, signataire, version, uid, premiere)
        }
    }
}

/** Calcul des identifiants. La clé ne passe jamais ici : seulement une fonction HMAC. */
object IdentV1 {

    private const val HEXA = "0123456789abcdef"

    /** Message exact signé : LP(domaine) ‖ LP(composant 1) ‖ … */
    fun message(domaine: String, composants: List<String>): ByteArray {
        if (!ContratIdent.DOMAINES.contains(domaine)) OutilsIdent.refuser(RefusIdent.DOMAINE_INCONNU, "domaine")
        val morceaux = ArrayList<ByteArray>(composants.size + 1)
        morceaux.add(domaine.toByteArray(Charsets.UTF_8))
        var taille = 4 + morceaux[0].size
        for (c in composants) {
            if (!CanoniqueContenu.substitutsOk(c)) OutilsIdent.refuser(RefusIdent.HORS_FORME, "composant")
            val b = c.toByteArray(Charsets.UTF_8)
            morceaux.add(b)
            taille += 4 + b.size
        }
        val msg = ByteArray(taille)
        var pos = 0
        for (b in morceaux) {
            val n = b.size
            msg[pos] = (n ushr 24).toByte()
            msg[pos + 1] = (n ushr 16).toByte()
            msg[pos + 2] = (n ushr 8).toByte()
            msg[pos + 3] = n.toByte()
            System.arraycopy(b, 0, msg, pos + 4, n)
            pos += 4 + n
        }
        return msg
    }

    /**
     * Identifiant : 32 hexa.
     *
     * @param signataire rend le HMAC-SHA256 complet des octets fournis, avec K_ident. Sur le
     *        téléphone, c'est le Keystore qui le fournit (clé non exportable). S'il lève,
     *        l'exception remonte : aucun repli.
     */
    fun id(domaine: String, composants: List<String>, signataire: (ByteArray) -> ByteArray): String {
        val complet = signataire(message(domaine, composants))
        if (complet.size < ContratIdent.ID_OCTETS) OutilsIdent.refuser(RefusIdent.CLE_INVALIDE, "cle")
        val sb = StringBuilder(ContratIdent.ID_OCTETS * 2)
        for (k in 0 until ContratIdent.ID_OCTETS) {
            val n = complet[k].toInt() and 0xff
            sb.append(HEXA[n ushr 4]).append(HEXA[n and 15])
        }
        return sb.toString()
    }

    /** Signataire à partir d'une clé en mémoire (reprise sur Debian, épreuves). Exige 32 octets. */
    fun signataireDe(kIdent: ByteArray): (ByteArray) -> ByteArray {
        if (kIdent.size != ContratIdent.CLE_OCTETS) OutilsIdent.refuser(RefusIdent.CLE_INVALIDE, "cle")
        return { message -> OutilsIdent.hmac("HmacSHA256", kIdent, message) }
    }

    /** Identifiant d'une copie d'app, composants validés d'abord. */
    fun copieId(c: ComposantsCopie, bornes: BornesIdent, signataire: (ByteArray) -> ByteArray): String =
        id(ContratIdent.DOMAINE_COPIE, ComposantsCopie.depuisCarte(c.carte(), bornes).composants(), signataire)

    private fun estBlanc(pointDeCode: Int): Boolean {
        for (b in ContratIdent.BLANCS) {
            if (b == pointDeCode) return true
        }
        return false
    }

    /**
     * Normalise un libellé : NFC, blancs ramenés à UNE espace (aucun au bord), puis pli de casse.
     *
     * @param plier le pli de casse Unicode complet. Sur le téléphone :
     *        `android.icu.lang.UCharacter.foldCase(s, true)` (API 24+), égal au `casefold()` de
     *        Python. Le JDK n'en a pas : l'épreuve Debian passe `lowercase(Locale.ROOT)` et ne
     *        juge que les vecteurs où les deux donnent le même résultat.
     */
    fun normaliserLibelle(texte: String, bornes: BornesIdent, plier: (String) -> String): String {
        if (!CanoniqueContenu.substitutsOk(texte)) OutilsIdent.refuser(RefusIdent.HORS_FORME, ContratIdent.CHAMP_LIBELLE)
        val nfc = Normalizer.normalize(texte, Normalizer.Form.NFC)
        val sb = StringBuilder(nfc.length)
        var attente = false
        var i = 0
        while (i < nfc.length) {
            val p = nfc.codePointAt(i)
            i += Character.charCount(p)
            if (estBlanc(p)) {
                if (sb.isNotEmpty()) attente = true
            } else {
                if (attente) {
                    sb.append(' ')
                    attente = false
                }
                sb.appendCodePoint(p)
            }
        }
        val n = plier(sb.toString())
        if (n.isEmpty()) OutilsIdent.refuser(RefusIdent.VIDE, ContratIdent.CHAMP_LIBELLE)
        if (OutilsIdent.points(n) > bornes.libelleMaxCar) OutilsIdent.refuser(RefusIdent.TROP_LONG, ContratIdent.CHAMP_LIBELLE)
        return n
    }

    /** Identifiant d'un libellé. Le texte n'est gardé nulle part (Q5). */
    fun libelleId(texte: String, bornes: BornesIdent, plier: (String) -> String, signataire: (ByteArray) -> ByteArray): String =
        id(ContratIdent.DOMAINE_LIBELLE, listOf(normaliserLibelle(texte, bornes, plier)), signataire)
}

/** Une entrée de la table. `copie` est null pour un libellé (Q5 : aucune valeur gardée). */
class EntreeIdent internal constructor(
    val id: String,
    val domaine: String,
    val copie: ComposantsCopie?,
    val vuSeq: Long,
    val bootId: String,
    val elapsedMs: Long,
    val suit: String?
)

/**
 * Résultat d'une demande d'identifiant.
 *
 * @property ligneAjoutee la ligne écrite si l'entrée est neuve, null si l'id était déjà connu.
 * @property suit l'id de la copie précédente (lien `copie_suit`) si cette entrée neuve en a une.
 *           L'appelant écrit alors l'événement de journal correspondant.
 */
class AjoutIdent(val id: String, val ligneAjoutee: String?, val suit: String?)

/**
 * La table `ident/1` en mémoire. AJOUT SEUL : aucune méthode ne modifie ni ne retire une entrée.
 *
 * @param ecrivain reçoit les octets de la ligne neuve (avec son `\n`) et les écrit sur disque
 *        AVANT l'ajout en mémoire. S'il lève [IOException], rien n'est ajouté (`ECRITURE@table`).
 *        null : table en mémoire seule (relecture, épreuves).
 */
class TableIdent(private val bornes: BornesIdent, private val ecrivain: ((ByteArray) -> Unit)?) {

    private val parId = HashMap<String, EntreeIdent>()
    private val ordre = ArrayList<EntreeIdent>()
    private val derniere = HashMap<String, String>()
    private var empreinte = ByteArray(32)

    /** Nombre d'entrées. */
    @Synchronized
    fun taille(): Int = ordre.size

    /** Empreinte roulante de la table (elle entre dans chaque sceau). */
    @Synchronized
    fun tableSha256(): String = CanoniqueContenu.hex(empreinte)

    /** L'entrée d'un identifiant, ou null. */
    @Synchronized
    fun trouver(id: String): EntreeIdent? = parId[id]

    private fun validerHorloge(vuSeq: Any?, bootId: Any?, elapsedMs: Any?) {
        OutilsIdent.entier("vu_seq", vuSeq, false)
        OutilsIdent.motif("boot_id", bootId, ContratIdent.M_UUID, false, -1)
        OutilsIdent.entier("elapsed_ms", elapsedMs, false)
    }

    /** Relit UNE ligne déjà écrite (sans son `\n`). Lève [ArretIdent] au moindre écart. */
    @Synchronized
    fun charger(brut: ByteArray) {
        val lu: Pair<Any?, ByteArray> = try {
            val analyse = CanoniqueContenu.analyser(brut, bornes.ligneMaxOctets, ContratIdent.PROFONDEUR)
            Pair(analyse, CanoniqueContenu.octets(analyse, ContratIdent.PROFONDEUR))
        } catch (arret: ArretContenu) {
            OutilsIdent.refuser(
                if (arret.code == RefusContenu.TROP_GROS) RefusIdent.TROP_GROS else RefusIdent.ILLISIBLE,
                ContratIdent.CHAMP_LIGNE
            )
        }
        val valeur: Any? = lu.first
        if (!lu.second.contentEquals(brut)) OutilsIdent.refuser(RefusIdent.NON_CANONIQUE, ContratIdent.CHAMP_LIGNE)
        val o = OutilsIdent.carte(valeur) ?: OutilsIdent.refuser(RefusIdent.TYPE_FAUX, ContratIdent.CHAMP_LIGNE)
        for (cle in o.keys) {
            if (!ContratIdent.CHAMPS_LIGNE.contains(cle)) OutilsIdent.refuser(RefusIdent.CHAMP_INCONNU, ContratIdent.CHAMP_LIGNE)
        }
        for (cle in ContratIdent.CHAMPS_LIGNE) {
            if (!o.containsKey(cle)) OutilsIdent.refuser(RefusIdent.CHAMP_ABSENT, cle)
        }
        if (o["schema"] != ContratIdent.SCHEMA) OutilsIdent.refuser(RefusIdent.HORS_FORME, "schema")
        val id = OutilsIdent.motif("id", o["id"], ContratIdent.M_HEXA32, false, -1)
            ?: OutilsIdent.refuser(RefusIdent.CHAMP_ABSENT, "id")
        val domaine = o["domaine"] as? String ?: OutilsIdent.refuser(RefusIdent.TYPE_FAUX, "domaine")
        if (!ContratIdent.DOMAINES.contains(domaine)) OutilsIdent.refuser(RefusIdent.DOMAINE_INCONNU, "domaine")
        val horloge = OutilsIdent.carte(o["horloge"]) ?: OutilsIdent.refuser(RefusIdent.TYPE_FAUX, "horloge")
        for (cle in horloge.keys) {
            if (!ContratIdent.CHAMPS_HORLOGE.contains(cle)) OutilsIdent.refuser(RefusIdent.CHAMP_INCONNU, "horloge")
        }
        for (cle in ContratIdent.CHAMPS_HORLOGE) {
            if (!horloge.containsKey(cle)) OutilsIdent.refuser(RefusIdent.CHAMP_ABSENT, cle)
        }
        validerHorloge(o["vu_seq"], horloge["boot_id"], horloge["elapsed_ms"])
        val vuSeq = OutilsIdent.entier("vu_seq", o["vu_seq"], false) ?: 0L
        val bootId = horloge["boot_id"] as String
        val elapsedMs = OutilsIdent.entier("elapsed_ms", horloge["elapsed_ms"], false) ?: 0L
        val suit = OutilsIdent.motif("suit", o["suit"], ContratIdent.M_HEXA32, true, -1)
        var copie: ComposantsCopie? = null
        if (ContratIdent.DOMAINES_SANS_VALEUR.contains(domaine)) {
            // Q5 : une ligne de libellé qui porterait une valeur est refusée, pas « nettoyée ».
            if (o["valeur"] != null) OutilsIdent.refuser(RefusIdent.VALEUR_INTERDITE, ContratIdent.CHAMP_VALEUR)
            if (suit != null) OutilsIdent.refuser(RefusIdent.INCOHERENT, "suit")
        } else {
            if (o["valeur"] == null) OutilsIdent.refuser(RefusIdent.CHAMP_ABSENT, ContratIdent.CHAMP_VALEUR)
            copie = ComposantsCopie.depuisCarte(o["valeur"], bornes)
        }
        if (parId.containsKey(id)) OutilsIdent.refuser(RefusIdent.DOUBLON, "id")
        if (suit != null && copie != null) {
            val avant = parId[suit]
            val copieAvant = avant?.copie
            if (avant == null || avant.domaine != ContratIdent.DOMAINE_COPIE || copieAvant == null) {
                OutilsIdent.refuser(RefusIdent.LIEN_INCONNU, "suit")
            }
            if (copieAvant.lignee() != copie.lignee() || copieAvant.versionCode == copie.versionCode) {
                OutilsIdent.refuser(RefusIdent.INCOHERENT, "suit")
            }
        }
        if (ordre.size >= bornes.tableEntreesMax) OutilsIdent.refuser(RefusIdent.TABLE_PLEINE, ContratIdent.CHAMP_TABLE)
        poser(EntreeIdent(id, domaine, copie, vuSeq, bootId, elapsedMs, suit), brut)
    }

    private fun poser(e: EntreeIdent, octetsLigne: ByteArray) {
        parId[e.id] = e
        ordre.add(e)
        val copie = e.copie
        if (e.domaine == ContratIdent.DOMAINE_COPIE && copie != null) derniere[copie.lignee()] = e.id
        val suite = ByteArray(64)
        System.arraycopy(empreinte, 0, suite, 0, 32)
        System.arraycopy(OutilsIdent.sha256(octetsLigne), 0, suite, 32, 32)
        empreinte = OutilsIdent.sha256(suite)
    }

    private fun ajouter(e: EntreeIdent): String {
        if (ordre.size >= bornes.tableEntreesMax) OutilsIdent.refuser(RefusIdent.TABLE_PLEINE, ContratIdent.CHAMP_TABLE)
        val horloge = LinkedHashMap<String, Any?>()
        horloge["boot_id"] = e.bootId
        horloge["elapsed_ms"] = e.elapsedMs
        val o = LinkedHashMap<String, Any?>()
        o["schema"] = ContratIdent.SCHEMA
        o["id"] = e.id
        o["domaine"] = e.domaine
        o["valeur"] = e.copie?.carte()
        o["vu_seq"] = e.vuSeq
        o["horloge"] = horloge
        o["suit"] = e.suit
        val ligne = try {
            CanoniqueContenu.ecrire(o, ContratIdent.PROFONDEUR)
        } catch (arret: ArretContenu) {
            OutilsIdent.refuser(RefusIdent.ILLISIBLE, ContratIdent.CHAMP_LIGNE)
        }
        val octets = ligne.toByteArray(Charsets.UTF_8)
        if (octets.size > bornes.ligneMaxOctets) OutilsIdent.refuser(RefusIdent.TROP_GROS, ContratIdent.CHAMP_LIGNE)
        val ecrire = ecrivain
        if (ecrire != null) {
            val avecFin = ByteArray(octets.size + 1)
            System.arraycopy(octets, 0, avecFin, 0, octets.size)
            avecFin[octets.size] = 0x0A
            try {
                ecrire(avecFin)
            } catch (erreur: IOException) {
                OutilsIdent.refuser(RefusIdent.ECRITURE, ContratIdent.CHAMP_TABLE)
            }
        }
        poser(e, octets)
        return ligne
    }

    /**
     * Identifiant d'une copie d'app. Copie déjà connue : son id, rien d'écrit. Copie neuve : une
     * ligne ajoutée ; si une copie de la même lignée existe (autre version), `suit` la désigne.
     * Retour à une version déjà vue : l'id existe, rien n'est écrit (la table ne dit pas le retour ;
     * le journal le dit).
     */
    @Synchronized
    fun copie(
        c: ComposantsCopie,
        vuSeq: Long,
        bootId: String,
        elapsedMs: Long,
        signataire: (ByteArray) -> ByteArray
    ): AjoutIdent {
        validerHorloge(vuSeq, bootId, elapsedMs)
        val valide = ComposantsCopie.depuisCarte(c.carte(), bornes)
        val id = IdentV1.id(ContratIdent.DOMAINE_COPIE, valide.composants(), signataire)
        val connue = parId[id]
        if (connue != null) {
            val copieConnue = connue.copie
            if (connue.domaine != ContratIdent.DOMAINE_COPIE || copieConnue == null || !copieConnue.egal(valide)) {
                OutilsIdent.refuser(RefusIdent.INCOHERENT, "id")
            }
            return AjoutIdent(id, null, null)
        }
        val suit = derniere[valide.lignee()]
        val ligne = ajouter(EntreeIdent(id, ContratIdent.DOMAINE_COPIE, valide, vuSeq, bootId, elapsedMs, suit))
        return AjoutIdent(id, ligne, suit)
    }

    /** Identifiant d'un libellé. Le texte est normalisé, haché, puis oublié : la ligne n'a pas de valeur. */
    @Synchronized
    fun libelle(
        texte: String,
        plier: (String) -> String,
        vuSeq: Long,
        bootId: String,
        elapsedMs: Long,
        signataire: (ByteArray) -> ByteArray
    ): AjoutIdent {
        validerHorloge(vuSeq, bootId, elapsedMs)
        val id = IdentV1.libelleId(texte, bornes, plier, signataire)
        val connue = parId[id]
        if (connue != null) {
            if (connue.domaine != ContratIdent.DOMAINE_LIBELLE) OutilsIdent.refuser(RefusIdent.INCOHERENT, "id")
            return AjoutIdent(id, null, null)
        }
        val ligne = ajouter(EntreeIdent(id, ContratIdent.DOMAINE_LIBELLE, null, vuSeq, bootId, elapsedMs, null))
        return AjoutIdent(id, ligne, null)
    }

    /** Reprise : nombre de copies dont l'id ne se recalcule PAS avec cette clé (0 = bonne phrase). */
    @Synchronized
    fun verifierCle(signataire: (ByteArray) -> ByteArray): Int {
        var ecarts = 0
        for (e in ordre) {
            val copie = e.copie
            if (e.domaine == ContratIdent.DOMAINE_COPIE && copie != null &&
                IdentV1.id(ContratIdent.DOMAINE_COPIE, copie.composants(), signataire) != e.id
            ) {
                ecarts += 1
            }
        }
        return ecarts
    }
}
