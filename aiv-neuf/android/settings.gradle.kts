// Projet Gradle d'AIV — app SÉPARÉE (com.jaivu.aiv), pièce du trio ADS / AIV / Jarvis.
//
// Rien ici ne dépend d'un poste voisin : le projet compile seul.
// Versions figées volontairement (reproductibilité > « dernières versions »).
//
// Correspondance versions ↔ THIRD_PARTY_NOTICES.md :
//   AGP 8.7.3 (Apache-2.0), Kotlin 2.0.21 (Apache-2.0), Gradle 8.10.2 (Apache-2.0),
//   compileSdk/targetSdk 35, minSdk 26.

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // Aucun dépôt déclaré dans un module : une seule liste, ici. Un dépôt ajouté ailleurs
    // serait une porte d'entrée invisible dans la chaîne de build.
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Aiv"
include(":app")

// Design JAIVU : module GÉNÉRÉ depuis design-system/tokens.json (une seule source).
include(":jaivu-design")
project(":jaivu-design").projectDir = file("../../jaivu-design/jaivu-design/android/jaivu-design")
