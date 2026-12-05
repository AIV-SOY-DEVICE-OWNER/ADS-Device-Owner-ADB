package com.jaivu.ads.data

/**
 * Raccourcis vers le vocabulaire UNIQUE (`:core`).
 *
 * Le vocabulaire vit dans le module `:core` ([com.jaivu.ads.core.Sources] et
 * [com.jaivu.ads.core.Kinds]) parce que c'est là que vit le contrat cloud, donc là qu'on
 * peut vérifier sans SDK Android qu'une source est acceptée par l'API.
 *
 * Ces alias existent pour que les appelants de `:app` puissent écrire
 * `import com.jaivu.ads.data.Sources` / `...Kinds` — forme héritée de la première passe —
 * sans jamais retomber sur un SECOND vocabulaire. Il n'y a ici AUCUNE constante propre :
 * tout pointe sur `:core`. Une source à points reste donc impossible à écrire.
 */
typealias Sources = com.jaivu.ads.core.Sources

typealias Kinds = com.jaivu.ads.core.Kinds