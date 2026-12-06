import java.util.Base64
import java.io.File
import java.util.Properties
// Module app : AIV lui-même.
//
// Ce que ce fichier DÉCLARE, et pourquoi :
//   compileSdk 35 / targetSdk 35 : les exigences de publication actuelles ;
//   minSdk 26 : `VpnService.isAlwaysOn` (API 29) a un repli, `java.util.Base64` non
//               utilisé, `Settings.Global.BOOT_COUNT` (API 24) disponible. 26 est le
//               plancher qui garde tous les chemins modernes sans dette.
//   JVM 17 : la version du JDK de build.
//
// Ce qu'il NE DÉCLARE PAS, volontairement :
//   aucune dépendance AndroidX (pas besoin : un Activity, un Service, un VpnService) ;
//   aucune dépendance de test (JUnit est EPL, hors périmètre : les épreuves sont des
//   fonctions `main()` exécutées par `kotlinc` + `java`, voir verif/) ;
//   aucune clé, aucun secret. Un seul `manifestPlaceholders` : le NOM de la permission de signature
//   de la famille (pas un secret), exigé par le module design pour l'apparence commune (2026-11-23).

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---- Table des deux séries (serie.properties, à la racine du dépôt : LE seul endroit, 3 déc. 2026) ----
// « CLE = série maître | série jaivu ». Chaque ligne PAQUET_/PAQUETS_/PERMISSION_/NOM_/OPTION_ devient
// BuildConfig.<CLE> (OPTION_ : boolean) et ${<CLE>} dans le manifeste (OPTION_ : true/false).
val tableSeries: Properties = Properties().apply {
    var d: File? = rootProject.projectDir
    while (d != null && !File(d, "serie.properties").exists()) d = d.parentFile
    File(d ?: error("serie.properties introuvable"), "serie.properties").inputStream().use { load(it) }
}
fun valeurSerie(cle: String, serie: String): String {
    val brut = tableSeries.getProperty(cle) ?: error("serie.properties : $cle absent")
    val parts = brut.split('|').map { it.trim() }
    val v = when (parts.size) { 1 -> parts[0]; 2 -> parts[if (serie == "jaivu") 1 else 0]; else -> error("serie.properties : $cle") }
    require(!v.contains('"') && !v.contains('\\')) { "serie.properties : $cle" }
    return v.replace("{SERIE}", serie)
}
fun com.android.build.api.dsl.ApplicationProductFlavor.appliquerSerie(serie: String) {
    for (cle in tableSeries.stringPropertyNames().sorted()) {
        if (!Regex("^(PAQUET|PAQUETS|PERMISSION|NOM|OPTION)_[A-Z0-9_]+$").matches(cle)) continue
        val v = valeurSerie(cle, serie)
        if (cle.startsWith("OPTION_")) {
            require(v == "oui" || v == "non") { "serie.properties : $cle = oui ou non" }
            buildConfigField("boolean", cle, (v == "oui").toString())
            manifestPlaceholders[cle] = (v == "oui").toString()
        } else {
            buildConfigField("String", cle, "\"" + v + "\"")
            manifestPlaceholders[cle] = v
        }
    }
}

// ── Hébergement (2026-11-25) ─────────────────────────────────────────────────────────────
// Les hôtes autorisés sont lus dans ../hebergement.properties AU BUILD et écrits dans
// coeur/HebergementGenere.kt (fichier généré, à ne pas modifier à la main). Ils restent donc
// dans le code signé (REGLES-PRODUIT §2) sans être collés à un fournisseur.
run {
    val fichier = rootProject.file("hebergement.properties")
    val p = Properties().apply { fichier.inputStream().use { load(it) } }
    val hotes = (p.getProperty("hotes_autorises") ?: error("hebergement.properties : hotes_autorises absent"))
        .split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    val motif = Regex("^(?=.{1,253}$)[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*$")
    hotes.forEach { require(motif.matches(it) && !it.endsWith(".")) { "hôte invalide dans hebergement.properties : $it" } }
    require(hotes.toSet().size == hotes.size) { "hôte en double dans hebergement.properties" }
    val port = (p.getProperty("port") ?: "443").trim().toIntOrNull()
    require(port != null && port in 1..65535) { "hebergement.properties : port invalide" }
    val epingle = (p.getProperty("epingle_sha256") ?: "").trim().lowercase()
    require(epingle.isEmpty() || Regex("^[0-9a-f]{64}$").matches(epingle)) { "hebergement.properties : epingle_sha256 invalide" }
    // BF19 : la passerelle de la chaîne (hôte, journal, et clé publique ÉPINGLÉE de ses points de contrôle).
    val pHote = (p.getProperty("passerelle_hote") ?: "").trim().lowercase()
    require(pHote.isEmpty() || (motif.matches(pHote) && pHote !in hotes)) { "hebergement.properties : passerelle_hote invalide (ou confondue avec la porte)" }
    val pJournal = (p.getProperty("passerelle_journal") ?: "").trim()
    val pOrigine = (p.getProperty("passerelle_origine") ?: "").trim()
    val pNomCle = (p.getProperty("passerelle_nom_cle") ?: "").trim()
    val pCle = (p.getProperty("passerelle_cle_b64") ?: "").trim()
    if (pHote.isNotEmpty()) {
        require(Regex("^[a-z][a-z-]{0,30}$").matches(pJournal)) { "hebergement.properties : passerelle_journal invalide" }
        require(Regex("^[A-Za-z0-9._/:-]{1,200}$").matches(pOrigine) && Regex("^[A-Za-z0-9._/:-]{1,200}$").matches(pNomCle)) { "hebergement.properties : passerelle_origine ou passerelle_nom_cle invalide" }
        require(runCatching { Base64.getDecoder().decode(pCle).size == 32 }.getOrDefault(false)) { "hebergement.properties : passerelle_cle_b64 doit faire 32 octets" }
    }
    val texte = buildString {
        append("// FICHIER GÉNÉRÉ par app/build.gradle.kts depuis hebergement.properties — ne pas modifier.\n")
        append("package com.jaivu.aiv.coeur\n\n")
        append("/** Hôtes de la porte, choisis au build (voir hebergement.properties). */\n")
        append("internal object HebergementGenere {\n")
        append("    val HOTES: Set<String> = setOf(")
        append(hotes.joinToString(", ") { "\"$it\"" })
        append(")\n")
        append("    const val PORT: Int = ").append(port).append("\n")
        append("    /** SHA-256 du certificat (DER) accepté, vide = confiance système + nom d'hôte. */\n")
        append("    const val EPINGLE_SHA256: String = \"").append(epingle).append("\"\n")
        append("    /** BF19 : passerelle de la chaîne (vide = pas d'envoi). Hôte à part de la porte. */\n")
        append("    const val PASSERELLE_HOTE: String = \"").append(pHote).append("\"\n")
        append("    const val PASSERELLE_JOURNAL: String = \"").append(pJournal).append("\"\n")
        append("    const val PASSERELLE_ORIGINE: String = \"").append(pOrigine).append("\"\n")
        append("    const val PASSERELLE_NOM_CLE: String = \"").append(pNomCle).append("\"\n")
        append("    /** Clé publique Ed25519 ÉPINGLÉE des points de contrôle de la passerelle. */\n")
        append("    const val PASSERELLE_CLE_B64: String = \"").append(pCle).append("\"\n}\n")
    }
    val sortie = file("src/main/java/com/jaivu/aiv/coeur/HebergementGenere.kt")
    if (!sortie.exists() || sortie.readText() != texte) sortie.writeText(texte)
}

// ---- FT36 (3 déc.) : chez les clients, le nom de l'assistant vient de serie.properties (NOM_ASSISTANT) ----
// Chaque texte de main qui dit « Jarvis » ou « JARVIS » est recopié pour la série jaivu, avec le nom de la série,
// dans build/generated/serie-jaivu (jamais à la main). Un texte déjà écrit dans src/jaivu/res reste tel quel.
fun genererTextesSerie(serie: String): File {
    val nom = valeurSerie("NOM_ASSISTANT", serie)
    val sortie = layout.buildDirectory.dir("generated/serie-$serie/res").get().asFile
    sortie.deleteRecursively()
    val motif = Regex("<string name=\"([A-Za-z0-9_]+)\"([^>]*)>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
    val main = file("src/main/res")
    main.listFiles { f -> f.isDirectory && f.name.startsWith("values") }?.forEach { dossier ->
        val deja = file("src/$serie/res/${dossier.name}").listFiles()?.flatMap { f -> motif.findAll(f.readText()).map { it.groupValues[1] }.toList() }?.toSet() ?: emptySet()
        val lignes = StringBuilder()
        dossier.listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }?.sortedBy { it.name }?.forEach { f ->
            for (m in motif.findAll(f.readText())) {
                val (n, attrs, texte) = m.destructured
                if (n in deja || !Regex("\\bJarvis\\b|\\bJARVIS\\b").containsMatchIn(texte)) continue
                val neuf = texte.replace(Regex("\\bJARVIS\\b"), nom.uppercase()).replace(Regex("\\bJarvis\\b"), nom)
                lignes.append("    <string name=\"").append(n).append('"').append(attrs).append('>').append(neuf).append("</string>\n")
            }
        }
        if (lignes.isNotEmpty()) {
            File(sortie, dossier.name).mkdirs()
            File(sortie, "${dossier.name}/strings_serie_auto.xml").writeText("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n$lignes</resources>\n")
        }
    }
    return sortie
}

android {
    namespace = "com.jaivu.aiv"
    compileSdk = 35

    defaultConfig {
        applicationId = valeurSerie("PAQUET_AIV", "jarvis")
        minSdk = 26
        targetSdk = 35
        // 27 nov. 2026 : le numéro interne monte à CHAQUE compilation GitHub (numéro d'exécution), pour savoir quelle version tourne.
        // En local, sans GitHub, il reste au plancher 33.
        versionCode = ((System.getenv("NUMERO_VERSION") ?: System.getenv("GITHUB_RUN_NUMBER"))?.toIntOrNull() ?: 0).coerceAtLeast(33) // NUMERO_VERSION : un seul compteur pour la série, jamais réutilisé
        versionName = "3.9"
        resourceConfigurations += listOf("fr", "en")   // cadre design : français + anglais seulement
    }

    // 3 déc. 2026 : deux séries, comme les autres apps de la famille. Tout ce qui change vient de serie.properties.
    flavorDimensions += "serie"
    productFlavors {
        create("jarvis") {   // série maître (Erick)
            dimension = "serie"
            applicationId = valeurSerie("PAQUET_AIV", "jarvis")
            appliquerSerie("jarvis")
            manifestPlaceholders["permissionFamille"] = valeurSerie("PERMISSION_FAMILLE", "jarvis")
        }
        create("jaivu") {    // série jaivu (clients)
            dimension = "serie"
            applicationId = valeurSerie("PAQUET_AIV", "jaivu")
            appliquerSerie("jaivu")
            manifestPlaceholders["permissionFamille"] = valeurSerie("PERMISSION_FAMILLE", "jaivu")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Pas de debuggable. Aucune clé de signature dans le dépôt : le go du
            // propriétaire fournit le keystore au moment du build.
        }
        debug {
            // Sans signature : Erick signe avec sa clé (script dans suivijarvis).
            signingConfig = null
            isMinifyEnabled = false
            versionNameSuffix = "-debug"
        }
    }

    // Code de la chaîne partagé avec l'épreuve GitHub (chaine/kotlin) : un seul exemplaire, aucune dépendance tierce.
    sourceSets["main"].kotlin.srcDir(rootProject.file("../../chaine/kotlin/src/main/kotlin"))

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs = freeCompilerArgs + listOf(
            // Pas de `-Werror` : le build ne doit pas échouer sur un avertissement de
            // dépréciation d'API (par exemple `startForeground(int, Notification)` sur
            // API < 34, qui est le chemin correct pour ces versions).
            "-Xjvm-default=all",
        )
    }

    sourceSets.getByName("jaivu").res.srcDir(genererTextesSerie("jaivu"))
    buildFeatures {
        buildConfig = true
    }

    lint {
        // Lint dans la compilation (Erick, 3 déc.) : les erreurs déjà là sont notées dans lint-baseline.xml ;
        // toute NOUVELLE erreur arrête la compilation avant qu'un APK parte vers le téléphone.
        baseline = file("lint-baseline.xml")
        abortOnError = true
        warningsAsErrors = false
        // `UnusedResources` est désactivé : les variantes d'icône et les chaînes de
        // réserve sont référencées par le système, pas par le code.
        disable += setOf("GoogleAppIndexingWarning", "UnusedResources")
        checkDependencies = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/*.kotlin_module",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
            )
        }
    }
}

dependencies {
    implementation(project(":jaivu-design")) // design JAIVU, généré
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.0.21") // Apache-2.0
    implementation("androidx.appcompat:appcompat:1.7.1") // Apache-2.0 (styles du design JAIVU)
    implementation("androidx.drawerlayout:drawerlayout:1.2.0") // Apache-2.0 (panneau latéral, gabarit ADS)
    // MIT. Décision d'Erick (29 nov. 2026, 22 h 33) : permise pour Argon2id (phrase de 12 mots de la chaîne).
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    // AV9 : accord Google (Identity AuthorizationClient, portée drive.file) pour la sauvegarde sur Google One.
    implementation("com.google.android.gms:play-services-auth:22.0.0")
}