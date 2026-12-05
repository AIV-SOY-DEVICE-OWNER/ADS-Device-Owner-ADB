package com.jaivu.ads.core

import com.jaivu.ads.BuildConfig

/**
 * Les noms des apps de la famille sont écrits UNE fois, dans serie.properties (à la racine du
 * dépôt), et arrivent ici par la compilation (BuildConfig). Les fichiers de configuration
 * (assets) n'écrivent donc plus un nom d'app : ils écrivent un jeton {LIEN_…}, remplacé ici.
 * Un nom qui ne correspond à aucune app (par exemple celui d'une autre série) ne peut plus s'y glisser.
 */
object Liens {
    fun remplacer(texte: String): String = texte
        .replace("{LIEN_NAVIGATEUR}", BuildConfig.LIEN_NAVIGATEUR)
        .replace("{LIEN_AIV}", BuildConfig.PAQUET_AIV)
}
