// JaiView — navigateur nettoyé (com.jarvis.nav.jaiview / com.jaivu.nav.jaiview). Code neuf.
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
        // GeckoView seulement (Mozilla). Rien d'autre n'est pris de ce dépôt.
        maven("https://maven.mozilla.org/maven2/") {
            content { includeGroup("org.mozilla.geckoview") }
        }
    }
}

rootProject.name = "JaiView"
include(":app")
include(":jaivu-design")
project(":jaivu-design").projectDir = file("../../jaivu-design/jaivu-design/android/jaivu-design")
