package com.jaivu.ads.core

/**
 * Garde-fou d'identifiants — sans Android, sans dépendance. SOURCE UNIQUE de la reconnaissance
 * des formes, utilisée par `CloudContracts` (contrôle avant envoi) et par `SelfCheck`.
 *
 * Trois besoins distincts, souvent confondus :
 *
 *  1. [looksLikeDigest] : la valeur est-elle un DIGEST produit par ADS (32 hexadécimaux
 *     minuscules) ? C'est le format UNIQUE du projet, celui que `CloudContracts.requireDigest`
 *     accepte. Vocabulaire figé (DECISION-IDCRYPTO) : ce que le téléphone produit est un
 *     **digest** (étape 1) ; l'**idcrypto** naît dans le KMS (étape 2) et ne transite jamais par
 *     ce module.
 *
 *  2. [looksLikeTechnicalId] : la valeur est-elle un identifiant TECHNIQUE inoffensif (nom de
 *     paquet, permission, horodatage, version, hôte) ? Sert à distinguer un littéral légitime
 *     d'une valeur personnelle.
 *
 *  3. [looksLikeIso8601] : la valeur est-elle un horodatage indicatif acceptable ?
 *
 * Pourquoi ici et pas dans `CloudContracts` : la même règle écrite deux fois finit toujours par
 * diverger (un motif élargi d'un côté, un cas oublié de l'autre). Une seule implémentation,
 * vérifiée par `SelfCheck`.
 */
object IdFormat {

    /** Un digest ADS : exactement 32 hexadécimaux MINUSCULES. */
    private val DIGEST = Regex("^[0-9a-f]{32}$")

    private val ISO8601 =
        Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,6})?(Z|[+-]\\d{2}:\\d{2})$")

    private val PACKAGE_LIKE = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+){2,}$")

    private val UUID_LIKE =
        Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    /** Vrai si la valeur est un digest bien formé (32 hexadécimaux minuscules). */
    fun looksLikeDigest(value: String): Boolean = DIGEST.matches(value)

    /** Vrai si la valeur est un horodatage ISO-8601 UTC plausible (champ `ts` indicatif). */
    fun looksLikeIso8601(value: String): Boolean = ISO8601.matches(value)

    /**
     * Vrai si la valeur est un identifiant technique légitime. Volontairement LARGE sur ce qui
     * est technique (version, modèle, empreinte) et STRICT sur ce qui ressemble à une donnée
     * personnelle : un espace ou une arobase ne passe jamais, une suite de chiffres séparés non
     * plus (voir `PiiGuard`).
     */
    fun looksLikeTechnicalId(value: String): Boolean {
        if (value.isEmpty()) return false
        if (DIGEST.matches(value)) return true
        if (UUID_LIKE.matches(value)) return true
        if (value.startsWith("android.permission.")) return true
        if (value.startsWith("android.app.")) return true
        if (ISO8601.matches(value)) return true
        if (value.startsWith("https://")) return true
        if (PACKAGE_LIKE.matches(value)) return true
        if (Sources.isValid(value) || Kinds.isValid(value)) return true
        // Le reste : pas d'espace, pas d'arobase. Au-delà, c'est un texte libre et donc suspect
        // (il pourrait nommer quelqu'un).
        return !value.contains(' ') && !value.contains('@')
    }
}