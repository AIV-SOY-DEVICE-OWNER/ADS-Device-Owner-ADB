import java.util.Properties
// ADS — module application (com.jaivu.ads)
// DPC Device Owner : observe, protège le trio, rapporte au cloud. Aucune donnée perso.
// Règle de licences : Apache-2.0 / MIT / BSD uniquement, y compris pour les outils de test
// (pas de JUnit : EPL-1.0). Les vérifications vivent dans :core (SelfCheck, sans framework).
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Série et noms d'apps : lus dans ../serie.properties (UN seul endroit ; voir ce fichier).
val serieProps = Properties().apply { rootProject.file("../serie.properties").inputStream().use { load(it) } }
fun lien(cle: String, serie: String): String =
    (serieProps.getProperty(cle) ?: error("serie.properties : $cle absent")).trim().replace("{SERIE}", serie)

android {
    namespace = "com.jaivu.ads"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.jaivu.ads"

        // minSdk 26 = Android 8.0. Justification précise :
        //   * NetworkEvent / DnsEvent / ConnectEvent (journaux réseau) : API 26 <-- plancher
        //   * canaux de notification obligatoires                       : API 26
        //   * setSecurityLoggingEnabled (journaux de sécurité)           : API 24
        //   * verrouillage de déverminage Device Owner                   : API 21
        //   * KeyGenParameterSpec.setAttestationChallenge (badge mTLS)    : API 24
        // Android 16 (API 36) est la cible ; tout usage plus récent est gardé par
        // Build.VERSION.SDK_INT et documenté sur place.
        minSdk = 26
        targetSdk = 36
        // 27 nov. 2026 : le numéro interne monte à CHAQUE compilation GitHub (numéro d'exécution), pour savoir quelle version tourne.
        // En local, sans GitHub, il reste au plancher 12.
        versionCode = ((System.getenv("NUMERO_VERSION") ?: System.getenv("GITHUB_RUN_NUMBER"))?.toIntOrNull() ?: 0).coerceAtLeast(12) // NUMERO_VERSION : un seul compteur pour la série, jamais réutilisé
        versionName = "3.9.1"

        // Aucun secret ici. Toutes ces valeurs sont PUBLIQUES et remplaçables au build :
        //   ./gradlew :app:assembleRelease -PadsCloudUrl=https://... -PadsApkUrl=https://...
        //                                   -PadsSignatureChecksum=xxxx -PadsTlsPin=sha256/...
        // 2026-11-25 : défauts lus dans ../hebergement.properties (plus aucun domaine en dur).
        val hebergement = Properties().apply {
            rootProject.file("hebergement.properties").inputStream().use { load(it) }
        }
        val cloudUrl = (project.findProperty("adsCloudUrl") as String?)
            ?: hebergement.getProperty("point_nuage", "").trim()
        buildConfigField("String", "CLOUD_BASE_URL", "\"$cloudUrl\"")

        // Épinglage TLS facultatif : empreinte SHA-256 base64 de la clé publique du serveur.
        val pin = (project.findProperty("adsTlsPin") as String?) ?: ""
        buildConfigField("String", "TLS_SPKI_PIN", "\"$pin\"")

        // QR de provisioning : ces deux valeurs sont INJECTÉES, jamais calculées par l'app.
        //  * l'URL doit être joignable en HTTPS par un téléphone neuf ;
        //  * l'empreinte est le SHA-256 du CERTIFICAT de signature, en base64 URL-safe sans
        //    padding (extra Android EXTRA_PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM).
        // "UNSET" => QrProvisioningPayload refuse de produire un QR faux (voir plus bas).
        val apkUrl = (project.findProperty("adsApkUrl") as String?)
            ?: hebergement.getProperty("point_apk", "").trim().ifEmpty { "UNSET" }
        buildConfigField("String", "PROVISIONING_APK_URL", "\"$apkUrl\"")

        val signatureChecksum = (project.findProperty("adsSignatureChecksum") as String?) ?: "UNSET"
        buildConfigField(
            "String",
            "PROVISIONING_SIGNATURE_CHECKSUM",
            "\"$signatureChecksum\""
        )

        resourceConfigurations += listOf("fr", "en")
    }

    // Deux séries (décision d'Erick) : com.jaivu.* commerciale, com.jarvis.* tests d'Erick.
    // Le namespace (classes) reste com.jaivu.ads : seul l'identifiant d'application change.
    flavorDimensions += "serie"
    productFlavors {
        create("jaivu") {
            dimension = "serie"
            applicationId = "com.jaivu.ads"
            buildConfigField("String", "PAQUET_AIV", "\"${lien("LIEN_AIV", "jaivu")}\"")
            buildConfigField("String", "PERMISSION_FAMILLE", "\"com.jaivu.permission.FAMILLE\"")
            manifestPlaceholders["permissionFamille"] = "com.jaivu.permission.FAMILLE"
            manifestPlaceholders["langueTestActif"] = "false"   // versions clients : pas de bouton langue de test
            manifestPlaceholders["lecturesTerminalActif"] = "false"   // pas de Terminal chez les clients
            buildConfigField("String", "PAQUET_JARVIS", "\"com.jaivu.jarvis\"")
            buildConfigField("String", "PAQUET_JAIVU", "\"com.jaivu.jaivu\"")
            buildConfigField("String", "LIEN_NAVIGATEUR", "\"${lien("LIEN_NAVIGATEUR", "jaivu")}\"")
            buildConfigField("String", "PAQUET_TERMINAL", "\"\"")   // lot 1 (AD6) : pas de Terminal dans la série jaivu
            buildConfigField("String", "PAQUETS_TERMINAUX_LECTURE", "\"\"")   // TM6 : aucun
            // Transfert de propriété vers la série d'Erick : cible et signataire attendus.
            buildConfigField("String", "TRANSFERT_CIBLE", "\"com.jarvis.ads\"")
            buildConfigField("String", "TRANSFERT_SIGNATAIRE_SHA256",
                "\"ef5a4b37066d235d97b24558da963e5f8fd39dc55c4a5f7605469ddc80b68bc8\"")
        }
        create("jarvis") {
            dimension = "serie"
            applicationId = "com.jarvis.ads"
            buildConfigField("String", "PAQUET_AIV", "\"${lien("LIEN_AIV", "jarvis")}\"")
            buildConfigField("String", "PERMISSION_FAMILLE", "\"com.jarvis.permission.FAMILLE\"")
            manifestPlaceholders["permissionFamille"] = "com.jarvis.permission.FAMILLE"
            manifestPlaceholders["langueTestActif"] = "true"
            manifestPlaceholders["lecturesTerminalActif"] = "true"
            buildConfigField("String", "PAQUET_JARVIS", "\"com.jarvis.jaiview\"")
            buildConfigField("String", "PAQUET_JAIVU", "\"com.jarvis.jaiview\"")
            buildConfigField("String", "LIEN_NAVIGATEUR", "\"${lien("LIEN_NAVIGATEUR", "jarvis")}\"")   // JaiView, 4e app
            buildConfigField("String", "PAQUET_TERMINAL", "\"com.jarvis.terminal.jaiview\"")   // lot 1 (AD6) : Terminal Jarvis
            // TM6 (3 déc. 2026, plan n° 11346) : Backend et Frontend lisent le téléphone par ADS, LECTURE SEULEMENT.
            buildConfigField("String", "PAQUETS_TERMINAUX_LECTURE", "\"com.jarvis.terminal.backend,com.jarvis.terminal.frontend\"")
            buildConfigField("String", "TRANSFERT_CIBLE", "\"\"")
            buildConfigField("String", "TRANSFERT_SIGNATAIRE_SHA256", "\"\"")
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            versionNameSuffix = "-debug"
            signingConfig = null // non signée : Erick signe lui-même (comme AIV, Jarvis et le navigateur)
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Signature fournie par l'environnement de build, jamais versionnée.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }

    lint {
        // Lint dans la compilation (Erick, 3 déc.) : les erreurs déjà là sont notées dans lint-baseline.xml ;
        // toute NOUVELLE erreur arrête la compilation avant qu'un APK parte vers le téléphone.
        baseline = file("lint-baseline.xml")
        abortOnError = true
        checkReleaseBuilds = true
        disable += setOf("MissingApplicationIcon")
    }
}

dependencies {
    implementation(project(":jaivu-design")) // design JAIVU, généré
    // Logique pure partagée (JSON déterministe, domaines idcrypto, taxonomie, QR, DER).
    implementation(project(":core"))

    // ---- AndroidX : Apache-2.0 ------------------------------------------------
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-service:2.9.4")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")

    // WorkManager — Apache-2.0. Réveils fiables, reprogrammés au redémarrage.
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // Coroutines — Apache-2.0.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // OkHttp — Apache-2.0. Client HTTP, mTLS, épinglage.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // ZXing core — Apache-2.0. Génération du QR de provisioning (aucun scanner, aucune caméra).
    implementation("com.google.zxing:core:3.5.4")

    // Processus shell : client ADB local. libadb-android — Apache-2.0 (double licence GPL-3.0+).
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    // Création du certificat ADB auto-signé (classes sun.security portées sur Android).
    implementation("com.github.MuntashirAkon:sun-security-android:1.1")
    // TLS 1.3 pour le lien ADB sans contourner les API cachées — Apache-2.0.
    implementation("org.conscrypt:conscrypt-android:2.10.0")

    // Aucune dépendance de test : JUnit est sous EPL-1.0, hors plan commercial.
    // Les vérifications s'exécutent via `:core` → `./gradlew :core:run`.
}
