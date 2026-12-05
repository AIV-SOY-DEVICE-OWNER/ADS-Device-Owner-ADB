package com.jaivu.ads.core.crypto

/**
 * Domaines de séparation des DIGESTS (étape 1 : HMAC de la clé Keystore du téléphone).
 *
 * Vocabulaire figé (DECISION-IDCRYPTO.md) :
 *  - **digest**   : sortie HMAC-SHA-256 de la clé Keystore du téléphone, 32 hex, étape 1.
 *                   Peut monter au cloud : ce n'est plus une valeur claire.
 *  - **idcrypto** : sortie de l'étape 2 (HMAC KMS appliqué AU DIGEST). Naît dans le KMS,
 *                   côté cloud. Ce module ne le calcule JAMAIS.
 *
 * Le message haché est TOUJOURS `wire + "\n" + valeur normalisée` (DECISION-IDCRYPTO
 * décision 3). Le séparateur est un SAUT DE LIGNE, pas un NUL : un NUL ne survit pas dans
 * une chaîne shell, et les deux couches (Kotlin ici, shell pour le navigateur) doivent
 * produire le même message. Le saut de ligne est non ambigu pour les deux parce que :
 *  - `wire` est une constante sans saut de ligne (vérifié par [wireIsValid]) ;
 *  - la valeur est normalisée sur UNE ligne (voir [Normalize] : aucun `\n` possible, et
 *    `freeText` compacte tous les blancs).
 *
 * Conséquences :
 *  - la même valeur dans deux domaines donne deux digests NON corrélables entre eux ;
 *  - pas de collision concaténatoire écrire(« ab », « c ») vs écrire(« a », « bc ») ;
 *  - ajouter un domaine ne change AUCUN digest existant (pas de migration).
 *
 * Ajouter un domaine est sans risque ; en RETIRER un casse la stabilité. On ne renomme
 * jamais un `wire` : les digests déjà envoyés resteraient orphelins côté cloud.
 */
enum class IdDomain(val wire: String) {

    /** Le téléphone lui-même (identité de l'appareil, CN du badge mTLS). */
    DEVICE("device"),

    /**
     * Un démarrage précis du téléphone. Le message est `boot_count|boot_wall_second` :
     * deux démarrages ne peuvent pas produire le même couple, et aucun des deux
     * composants n'est réversible. Voir `BootClock`.
     */
    BOOT("boot"),

    /**
     * Une personne, quelle que soit la façon dont on la connaît (téléphone, courriel).
     * Téléphone et courriel partagent CE domaine : c'est ce qui permet de reconnaître
     * « la même personne » entre deux sources.
     */
    CONTACT("contact"),

    /** Une application installée (par son nom de paquet). */
    APP("app"),

    /** Un certificat de signature (par son empreinte). */
    SIGNER("signer"),

    /** Un hôte réseau (pour les journaux réseau, sans jamais garder l'URL complète). */
    HOST("host"),

    /** Une valeur du carnet (nom d'un champ, jamais son contenu). */
    VALUE("value"),

    /** Un compte système (compte Google, compte de travail). */
    ACCOUNT("account"),

    /** Un administrateur d'appareil (composant). */
    ADMIN("admin"),

    /** Une permission dont l'état change. */
    PERMISSION("perm"),

    /**
     * Une commande ADB observée (journal de sécurité). Hachée : le cloud peut compter et
     * corréler les répétitions sans jamais lire la commande.
     */
    ADB_COMMAND("adb_cmd");

    /** Message canonique passé au HMAC : jamais construit ailleurs. */
    fun message(normalizedValue: String): String {
        require(wireIsValid(wire)) { "wire de domaine invalide : $wire" }
        require(!normalizedValue.contains(SEPARATOR)) {
            "la valeur normalisée ne peut pas contenir le séparateur"
        }
        return wire + SEPARATOR + normalizedValue
    }

    companion object {
        /**
         * Séparateur canonique : saut de ligne.
         * Écrit sous cette forme littérale pour que le contrôle de cohérence puisse le
         * vérifier par lecture de fichier (« SEPARATOR = "\n" »).
         */
        const val SEPARATOR: String = "\n"

        /** Un `wire` utilisable : minuscules, chiffres, souligné, sans séparateur. */
        fun wireIsValid(wire: String): Boolean =
            wire.isNotEmpty() &&
                !wire.contains(SEPARATOR) &&
                wire.all { it in 'a'..'z' || it in '0'..'9' || it == '_' }

        /** Tous les domaines, dans l'ordre de déclaration (utile aux tests). */
        val ALL: List<IdDomain> = entries.toList()

        fun fromWire(wire: String): IdDomain? = entries.firstOrNull { it.wire == wire }
    }
}