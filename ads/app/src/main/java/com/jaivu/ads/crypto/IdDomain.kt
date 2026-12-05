package com.jaivu.ads.core

/**
 * CETTE PASSERELLE NE DÉCLARE RIEN — et c'est vérifiable, pas une promesse.
 *
 * État du disque, contrôlé par `verif/verifier-coherence.py` (règle `cicatrice-vide`) : ce
 * fichier ne contient aucune déclaration `class`, `object`, `enum`, `interface` ni
 * `typealias`.
 *
 * La source de vérité est le module `:core`, paquet `com.jaivu.ads.core.crypto` :
 * `core/src/main/kotlin/com/jaivu/ads/core/crypto/IdDomain.kt`. Il porte TOUS les domaines
 * utilisés par l'app — DEVICE, BOOT, CONTACT, APP, SIGNER, HOST, VALUE, ACCOUNT, ADMIN,
 * PERMISSION, ADB_COMMAND — avec le séparateur canonique `"\n"` (DECISION-IDCRYPTO,
 * décision 3).
 *
 * Pourquoi ce fichier existe encore : l'outillage de cette passe ne supprime pas de fichier.
 *
 * Import à utiliser partout :
 *
 *     import com.jaivu.ads.core.crypto.IdDomain
 */