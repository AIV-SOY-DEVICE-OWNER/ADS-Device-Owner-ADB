// IdCryptoCore.kt — le calcul du digest, séparé de la clé qui le produit.
//
// POURQUOI CETTE SÉPARATION
// Le calcul doit être vérifiable hors téléphone ; la clé, elle, ne peut vivre que
// dans le Keystore du téléphone (non exportable). On sépare donc :
//
//   * ce fichier : HMAC-SHA256 sur des octets, et la normalisation de la valeur.
//     PUR, testable par `kotlinc` ;
//   * `crypto/CleKeystore.kt` (couche Android) : produit la clé HMAC, non
//     exportable, et ne la fait sortir que sous forme d'un `Mac` initialisé.
//
// LE CONTRAT (décision amont du chantier, `jaivu/DECISION-IDCRYPTO.md`)
//   valeur      = ramenée sur une seule ligne (caractères de contrôle RETIRÉS)
//   msg         = domaine + "\n" + valeur          (UTF-8, sans NUL)
//   digest      = HMAC-SHA256(clé, msg) tronqué à 16 octets = 32 hexadécimaux
//   sortie      = ^[0-9a-f]{32}$
//
// Trois points, qui sont chacun une erreur déjà rencontrée sur ce chantier :
//
//  1. **Jamais `sha256(clé || msg)`** : ce n'est pas un MAC, c'est un condensat
//     vulnérable à l'extension de longueur. Si le Keystore refuse, on ÉCHOUE —
//     il n'y a pas de repli faible.
//  2. **Normaliser AVANT de hacher** : retirer les caractères de contrôle (et
//     non les remplacer par une espace). Sinon une valeur de deux lignes donne
//     deux digests différents selon la couche, et la corrélation échoue en
//     silence.
//  3. **Le domaine voyage DANS le message**, pas dans le nom de la clé : une
//     seule clé par appareil, donc la corrélation croisée reste possible.
package com.jaivu.aiv.coeur

/**
 * Domaines du digest. Un domaine sépare deux usages SANS multiplier les clés.
 * Ajouter un domaine est un changement de contrat : cela change la valeur des
 * digests produits, donc la corrélation côté cloud.
 */
object DomaineDigest {
    /** Le téléphone (identité d'appareil). */
    const val APPAREIL = "appareil"

    /** Un démarrage (change à chaque redémarrage). */
    const val DEMARRAGE = "demarrage"

    /** Un identifiant d'événement. */
    const val EVENEMENT = "evenement"

    /** La clé d'enveloppe du journal chiffré (nom de clé, pas un digest). */
    const val COFFRE = "coffre"

    /** Tous les domaines connus. */
    val TOUS: List<String> = listOf(APPAREIL, DEMARRAGE, EVENEMENT, COFFRE)

    /** Vrai si ce domaine est déclaré. */
    fun connu(domaine: String?): Boolean = domaine != null && TOUS.contains(domaine)
}

/** Erreur du calcul de digest. Catalogue fermé, aucun message porteur de valeur. */
sealed class ErreurDigest(message: String) : Exception(message) {
    /** La clé n'est pas disponible (Keystore refusé, clé absente). */
    class CleIndisponible : ErreurDigest("cle indisponible")

    /** Le domaine n'est pas déclaré. */
    class DomaineInconnu : ErreurDigest("domaine inconnu")

    /** La valeur est vide, ou trop longue. */
    class ValeurInvalide : ErreurDigest("valeur invalide")
}

/**
 * Calcul du digest à partir de la fonction HMAC fournie par la couche qui détient
 * la clé. Aucun import Android : `javax.crypto` est dans le JDK et dans Android.
 */
object IdCryptoCore {

    /** Nombre d'octets conservés sur le HMAC (128 bits). */
    const val OCTETS_UTILES = 16

    /** Longueur maximale d'une valeur à hacher (au-delà, c'est une erreur d'appel). */
    const val VALEUR_MAX = 4_096

    /** Séparateur domaine/valeur : un saut de ligne (jamais un NUL, qui ne survit pas en shell). */
    const val SEPARATEUR = "\n"

    /**
     * Ramène une valeur sur une seule ligne en RETIRANT les caractères de contrôle
     * (codes < 0x20 et 0x7F). On retire, on ne remplace pas : remplacer par une
     * espace changerait le digest d'une valeur contenant un saut de ligne, et deux
     * couches qui divergent ne peuvent plus corréler.
     */
    fun uneLigne(valeur: String): String {
        val sortie = StringBuilder(valeur.length)
        for (c in valeur) {
            if (c.code < 0x20 || c.code == 0x7F) continue
            sortie.append(c)
        }
        return sortie.toString()
    }

    /** Message exact à signer : `domaine` + saut de ligne + valeur normalisée, en UTF-8. */
    fun message(domaine: String, valeur: String): ByteArray =
        (domaine + SEPARATEUR + uneLigne(valeur)).toByteArray(Charsets.UTF_8)

    /**
     * Calcule le digest.
     *
     * @param domaine domaine déclaré
     * @param valeur valeur brute (sera normalisée sur une ligne)
     * @param signataire fonction qui produit le HMAC-SHA256 complet des octets
     *        fournis. C'est la couche Android qui la fournit, à partir de la clé du
     *        Keystore. Si elle lève, l'exception remonte : **aucun repli**.
     */
    fun digest(domaine: String, valeur: String, signataire: (ByteArray) -> ByteArray): String {
        if (!DomaineDigest.connu(domaine)) throw ErreurDigest.DomaineInconnu()
        val propre = uneLigne(valeur)
        if (propre.isEmpty() || propre.length > VALEUR_MAX) throw ErreurDigest.ValeurInvalide()
        val complet = signataire(message(domaine, propre))
        if (complet.size < OCTETS_UTILES) throw ErreurDigest.CleIndisponible()
        return hex(complet, OCTETS_UTILES)
    }

    /**
     * Rend les `octets` premiers octets en hexadécimal minuscule.
     *
     * @param octets nombre d'octets à rendre (16 par défaut = 32 hexadécimaux)
     */
    fun hex(brut: ByteArray, octets: Int = OCTETS_UTILES): String {
        val n = if (octets < brut.size) octets else brut.size
        val sortie = StringBuilder(n * 2)
        for (index in 0 until n) {
            val valeur = brut[index].toInt() and 0xff
            sortie.append(HEX[valeur ushr 4])
            sortie.append(HEX[valeur and 0x0f])
        }
        return sortie.toString()
    }

    /** HMAC-SHA256 sur une clé fournie (essais uniquement : la vraie clé ne sort pas du Keystore). */
    fun hmacSha256(cle: ByteArray, message: ByteArray): ByteArray {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(cle, "HmacSHA256"))
        // `doFinal` réinitialise le Mac : il n'y a aucun état à nettoyer ensuite.
        return mac.doFinal(message)
    }

    private const val HEX = "0123456789abcdef"
}