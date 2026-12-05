package com.jaivu.ads.core.crypto

/**
 * Contrat sur les OUTILS DU PROPRIÉTAIRE — et c'est un contrat de SÉCURITÉ, pas un réglage.
 *
 * Décision d'Erick : Shizuku, Termux, aShell, AIV, Jarvis sont des outils installés exprès.
 * ADS ne les bride jamais, ne les désactive jamais, et doit les voir à l'écran comme au
 * cloud : leur disparition est un signal grave (« protéger le surveillant »).
 *
 * Pourquoi une liste ici alors que `config.json` porte déjà `owner_tools` ?
 *  - `config.json` porte les VALEURS (la liste effective, celle que le build publie) ;
 *  - ce fichier porte l'EXIGENCE (les quatre paquets qui doivent y figurer, sans exception).
 * Un `config.json` qui oublierait un des deux noms de paquet aShell — rappel du chantier :
 * `in.sunilpaulmathew.ashell` ET `in.ac.tanish2k09.ashell` coexistent, le nom exact reste à
 * confirmer sur l'appareil — serait accepté par un simple lecteur de forme. Ici, il est
 * REFUSÉ : ADS ne démarre pas en mode normal avec une liste d'outils incomplète.
 *
 * Conséquence pratique : `AdsConfigProvider` (module `:app`) appelle [missing] après
 * [ConfigReader.read] et traite un résultat non vide comme une configuration invalide
 * (`kind=config_invalid`, repli prudent : rien n'est programmé, rien n'est purgé).
 */
object OwnerToolContract {

    /**
     * Les quatre outils à protéger. Deux paquets aShell distincts sont exigés parce que le
     * nom réel n'est pas confirmé sur l'appareil : mieux vaut observer un paquet absent que
     * de ne pas surveiller le bon.
     */
    val MANDATORY: List<String> = listOf(
        "com.termux",
        "moe.shizuku.privileged.api",
        "in.sunilpaulmathew.ashell",
        "in.ac.tanish2k09.ashell"
    )

    /** Les paquets aShell connus. Servent au diagnostic (jamais à une action destructive). */
    val ASHELL_PACKAGES: List<String> = listOf(
        "in.sunilpaulmathew.ashell",
        "in.ac.tanish2k09.ashell"
    )

    /**
     * Les outils obligatoires qui MANQUENT dans la liste configurée.
     * @return liste vide si la configuration est complète.
     */
    fun missing(configured: List<String>): List<String> =
        MANDATORY.filterNot { configured.contains(it) }

    /** Vrai si la liste configurée couvre tous les outils obligatoires. */
    fun isComplete(configured: List<String>): Boolean = missing(configured).isEmpty()
}