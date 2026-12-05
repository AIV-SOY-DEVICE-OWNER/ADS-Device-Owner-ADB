// ADS (com.jaivu.ads) — réglages Gradle du projet.
// Code neuf (aucune ligne copiée de Termux/aShell, GPLv3). Licences du produit :
// Apache-2.0 / MIT / BSD uniquement (voir docs/licences.md).
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // libadb-android et sun-security-android ne sont publiés que sur JitPack.
        maven {
            url = uri("https://jitpack.io")
            content { includeGroupByRegex("com\\.github\\.MuntashirAkon.*") }
        }
    }
}

rootProject.name = "ADS"

// :core = logique pure Kotlin (aucune dépendance Android) : JSON déterministe,
// domaines d'idcrypto, taxonomie des événements, charge utile du QR de provisioning.
// Elle se teste sur n'importe quelle JVM, sans SDK Android.
include(":core")
include(":app")

// Design JAIVU : module GÉNÉRÉ depuis design-system/tokens.json (une seule source).
include(":jaivu-design")
project(":jaivu-design").projectDir = file("../jaivu-design/jaivu-design/android/jaivu-design")
