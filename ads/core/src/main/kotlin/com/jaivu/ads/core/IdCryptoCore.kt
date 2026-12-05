package com.jaivu.ads.core

/**
 * CETTE PASSERELLE NE DÉCLARE RIEN — et c'est prouvé, pas promis.
 *
 * État du disque, vérifié par `verif/verifier-coherence.py` (règle `scar-sans-declaration`) :
 *  - ce fichier ne contient AUCUNE classe, aucun objet, aucune fonction ;
 *  - l'unique implémentation du calcul de digest vit dans
 *    `core/src/main/kotlin/com/jaivu/ads/core/crypto/IdCryptoCore.kt`, paquet
 *    `com.jaivu.ads.core.crypto`.
 *
 * Pourquoi le fichier existe encore : l'outillage de cette passe ne permet pas de supprimer
 * un fichier, seulement de l'écrire. La version précédente disait « FICHIER NEUTRALISÉ » et
 * décrivait une décision — c'était vrai, mais un relecteur pouvait croire qu'un type
 * subsistait ici. Ce texte décrit l'état réel, sans ambiguïté.
 *
 * Import à utiliser partout :
 *
 *     import com.jaivu.ads.core.crypto.IdCryptoCore
 */