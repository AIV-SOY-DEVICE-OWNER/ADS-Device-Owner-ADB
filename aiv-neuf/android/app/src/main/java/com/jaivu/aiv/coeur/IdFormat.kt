// IdFormat.kt — les FORMES des identifiants, écrites une fois, vérifiées partout.
//
// Trois formes seulement, et chacune vient d'un contrat extérieur, pas d'une
// préférence de style :
//
//   DIGEST   ^[0-9a-f]{32}$   le digest de 128 bits (HMAC-SHA256 tronqué) que
//                             produit le Keystore du téléphone. C'est ce que la
//                             porte accepte (son motif IDCRYPTO est plus large,
//                             mais hex 32 est le sous-ensemble que nous
//                             produisons).
//   SAFE_ID  ^[A-Za-z0-9._:-]{1,128}$   `event_id`, `kind`, `boot_id` — le
//                             contrat Pydantic de `api/app.py`.
//   DEVICE   ^[A-Za-z0-9_-]{16,128}$    le champ `device` du même contrat.
//
// Un identifiant qui ne correspond pas est REFUSÉ, jamais « corrigé » : corriger
// un identifiant, c'est en inventer un autre, et l'accusé de la porte ne
// désignerait plus le même événement.
package com.jaivu.aiv.coeur

/** Formes d'identifiants et de valeurs techniques. Aucune E/S, aucun Android. */
object IdFormat {

    /** Un digest HMAC-SHA256 tronqué à 128 bits : 32 hexadécimaux minuscules. */
    val DIGEST = Regex("^[0-9a-f]{32}$")

    /** Un identifiant de démarrage : même forme qu'un digest (opaque, non réversible). */
    val DEMARRAGE = Regex("^[0-9a-f]{32}$")

    /** `event_id`, `kind`, `boot_id` du contrat de la porte (`SAFE_ID` dans `api/app.py`). */
    val IDENTIFIANT = Regex("^[A-Za-z0-9._:-]{1,128}$")

    /** Le champ `device` du contrat de la porte (`IDCRYPTO` dans `api/app.py`). */
    val APPAREIL = Regex("^[A-Za-z0-9_-]{16,128}$")

    /** Nom de paquet Android : au moins deux segments, chacun commençant par une lettre. */
    val PAQUET = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

    /** Nom d'événement du catalogue : minuscules, chiffres, points, souligné, tiret. */
    val EVENEMENT = Regex("^[a-z][a-z0-9]*([._-][a-z0-9]+)+$")

    /** Vrai si la chaîne a la forme d'un digest (32 hexadécimaux minuscules). */
    fun digestValide(valeur: String?): Boolean = valeur != null && DIGEST.matches(valeur)

    /** Vrai si la chaîne a la forme d'un identifiant de démarrage. */
    fun identifiantDemarrageValide(valeur: String?): Boolean =
        valeur != null && DEMARRAGE.matches(valeur)

    /** Vrai si la chaîne a la forme d'un `event_id` / `kind` / `boot_id` du contrat. */
    fun identifiantValide(valeur: String?): Boolean = valeur != null && IDENTIFIANT.matches(valeur)

    /** Vrai si la chaîne a la forme du champ `device` du contrat. */
    fun appareilValide(valeur: String?): Boolean = valeur != null && APPAREIL.matches(valeur)

    /** Vrai si la chaîne a la forme d'un nom de paquet Android. */
    fun paquetValide(valeur: String?): Boolean = valeur != null && PAQUET.matches(valeur)

    /** Vrai si la chaîne a la forme d'un nom d'événement du catalogue. */
    fun evenementValide(valeur: String?): Boolean = valeur != null && EVENEMENT.matches(valeur)

    /**
     * Rend un identifiant de démarrage sous forme canonique : 32 hexadécimaux
     * minuscules, sans séparateur. `/proc/sys/kernel/random/boot_id` écrit un
     * UUID avec tirets ; on le ramène à sa forme nue pour que la forme soit
     * stable quelle que soit la source. Rend `null` si le résultat n'a pas la
     * forme attendue.
     */
    fun canoniserDemarrage(brut: String?): String? {
        if (brut == null) return null
        val propre = brut.trim().lowercase().replace("-", "")
        return if (DEMARRAGE.matches(propre)) propre else null
    }
}