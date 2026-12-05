// JAIVIEW (com.jarvis.jaiview) — reglages Gradle du socle.
// Code neuf. Licences du produit : Apache-2.0 / MIT / BSD uniquement.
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
    }
}

rootProject.name = "JAIVIEW"

// Socle : une seule application Android, aucun module de logique pour l'instant.
include(":app")

// Design JAIVU : module GÉNÉRÉ depuis design-system/tokens.json (une seule source).
include(":jaivu-design")
project(":jaivu-design").projectDir = file("../../jaivu-design/jaivu-design/android/jaivu-design")
