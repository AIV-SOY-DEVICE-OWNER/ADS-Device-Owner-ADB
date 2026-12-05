package com.jaivu.ads.data

/**
 * CETTE PASSERELLE NE DÉCLARE RIEN — et c'est vérifiable (`verif/verifier-coherence.py`,
 * règle `cicatrice-vide`) : aucun `class`, `object`, `enum`, `interface` ni `typealias` ici.
 *
 * Le vocabulaire unique vit dans `:core` : `com.jaivu.ads.core.Sources` et
 * `com.jaivu.ads.core.Kinds` (`core/src/main/kotlin/com/jaivu/ads/core/Taxonomy.kt`).
 *
 * FAIT VÉRIFIÉ dans l'API (`api/app.py`) : `source` est un `Literal`
 *   "aiv" | "logcat" | "dumpsys" | "ads" | "security_log" | "network_log"
 * Une source à points (« ads.inventory ») serait refusée en **422** et l'événement perdu.
 * Donc : source « ads » pour tout ce qu'ADS observe lui-même, et le DÉTAIL dans `kind`.
 *
 * Les appelants de `:app` importent indifféremment `com.jaivu.ads.core.Sources` ou la
 * passerelle typée `com.jaivu.ads.data.Sources` **du fichier `Taxonomy.kt`** (deux
 * `typealias` qui pointent sur `:core`). Ce fichier-ci n'en porte aucun.
 */