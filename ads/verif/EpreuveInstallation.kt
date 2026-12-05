// Lot 2 (PA49) : épreuve JVM pure de InstallationApps.
import com.jaivu.ads.core.gardien.InstallationApps
import com.jaivu.ads.core.gardien.InstallationApps.Cible

private var ok = 0; private var ko = 0
private fun cas(nom: String, c: Boolean) { if (c) ok++ else { ko++; println("ÉCHEC  $nom") } }

fun main() {
    val d = "aiv.soy"
    for (a in listOf("https://aiv.soy/apk/AIV.apk", "https://apk.aiv.soy/x/AIV-3.4.1.apk")) cas("permise : $a", InstallationApps.adressePermise(a, d))
    for (a in listOf("http://aiv.soy/a.apk", "https://aiv.soy.evil.com/a.apk", "https://evilaiv.soy/a.apk", "https://aiv.soy:8443/a.apk",
            "https://u@aiv.soy/a.apk", "https://aiv.soy/a.apk?x=1", "https://aiv.soy/../a.apk", "https://AIV.soy/a.apk", "https://aiv.soy",
            "https://a..aiv.soy/a.apk", "https://.aiv.soy/a.apk", "https://github.com/AIV-SOY/a.apk"))
        cas("refusée : $a", !InstallationApps.adressePermise(a, d))
    val cert = "ef5a4b37066d235d97b24558da963e5f8fd39dc55c4a5f7605469ddc80b68bc8"
    val c = Cible("com.jarvis.aiv", "https://aiv.soy/apk/AIV.apk", setOf(cert), 50_000_000)
    val permis = setOf("com.jarvis.aiv")
    cas("cible bonne", InstallationApps.cibleInvalide(c, d, permis) == null)
    cas("paquet hors liste", InstallationApps.cibleInvalide(Cible("com.autre.app", c.adresse, c.certificats, c.octetsMax), d, permis) == "paquet")
    cas("certificat mal formé", InstallationApps.cibleInvalide(Cible(c.paquet, c.adresse, setOf("EF5A"), c.octetsMax), d, permis) == "certificat")
    cas("sans certificat", InstallationApps.cibleInvalide(Cible(c.paquet, c.adresse, emptySet(), c.octetsMax), d, permis) == "certificat")
    cas("installer (absente)", InstallationApps.decision(c, "com.jarvis.aiv", setOf(cert), 82, null, 7_000_000) == "installer")
    cas("installer (plus neuve)", InstallationApps.decision(c, "com.jarvis.aiv", setOf(cert), 83, 82, 7_000_000) == "installer")
    cas("même version : rien", InstallationApps.decision(c, "com.jarvis.aiv", setOf(cert), 82, 82, 7_000_000) == "deja_installee")
    cas("plus vieille : refus", InstallationApps.decision(c, "com.jarvis.aiv", setOf(cert), 81, 82, 7_000_000) == "plus_vieille")
    cas("autre signataire : refus", InstallationApps.decision(c, "com.jarvis.aiv", setOf("0".repeat(64)), 83, null, 7_000_000) == "autre_signataire")
    cas("signataire en plus : refus", InstallationApps.decision(c, "com.jarvis.aiv", setOf(cert, "1".repeat(64)), 83, null, 7_000_000) == "autre_signataire")
    cas("autre paquet : refus", InstallationApps.decision(c, "com.autre", setOf(cert), 83, null, 7_000_000) == "autre_paquet")
    cas("illisible : refus", InstallationApps.decision(c, null, emptySet(), 0, null, 7_000_000) == "apk_illisible")
    cas("trop grosse : refus", InstallationApps.decision(c, "com.jarvis.aiv", setOf(cert), 83, null, 60_000_000) == "taille")
    println("Installation (lot 2) : $ok réussies, $ko en échec")
    if (ko > 0) kotlin.system.exitProcess(1)
}
